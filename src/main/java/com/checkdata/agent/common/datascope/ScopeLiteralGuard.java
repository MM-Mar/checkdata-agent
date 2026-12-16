package com.checkdata.agent.common.datascope;

import com.checkdata.agent.auth.dto.DeptSimpleVO;
import com.checkdata.agent.auth.dto.LoginUserVO;
import com.checkdata.agent.auth.service.AuthService;
import com.checkdata.agent.common.enums.DataScope;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.expression.StringValue;
import net.sf.jsqlparser.expression.operators.conditional.AndExpression;
import net.sf.jsqlparser.expression.operators.conditional.OrExpression;
import net.sf.jsqlparser.expression.operators.relational.Between;
import net.sf.jsqlparser.expression.operators.relational.EqualsTo;
import net.sf.jsqlparser.expression.operators.relational.ExistsExpression;
import net.sf.jsqlparser.expression.operators.relational.ExpressionList;
import net.sf.jsqlparser.expression.operators.relational.InExpression;
import net.sf.jsqlparser.expression.operators.relational.NotEqualsTo;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.select.FromItem;
import net.sf.jsqlparser.statement.select.Join;
import net.sf.jsqlparser.statement.select.ParenthesedFromItem;
import net.sf.jsqlparser.statement.select.ParenthesedSelect;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.SetOperationList;
import net.sf.jsqlparser.statement.select.WithItem;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 越权 ID 预检（fail-closed 增强，先于 DataScopeRewriter 执行）。
 * <p>
 * 扫描 SQL 中与数据权限相关的字面量比较（如 dept_id = 221、d.id = 221、
 * user_id = 21），一旦引用了当前用户数据权限范围之外的部门/用户 ID，
 * 直接判定为越权并终止，而不是静默过滤成空结果（避免 LLM 反复改写重试）。
 * <p>
 * 只拦截确定性越权：等值/不等值/IN/BETWEEN 中的数字字面量。
 * 解析失败或无法确定的列不拦截（后续改写器与行级规则仍会兜底过滤）。
 */
@Component
public class ScopeLiteralGuard {

    private final AuthService authService;

    public ScopeLiteralGuard(AuthService authService) {
        this.authService = authService;
    }

    /**
     * 预检 SQL。返回 null 表示未发现越权引用。
     */
    public Violation check(String sql, DataScopeContext ctx) {
        if (ctx == null || ctx.scope() == DataScope.ALL) {
            return null;
        }
        try {
            Statement stmt = CCJSqlParserUtil.parse(sql);
            if (!(stmt instanceof Select select)) {
                return null;
            }
            Finder finder = new Finder(ctx);
            if (select.getWithItemsList() != null) {
                for (WithItem<?> item : select.getWithItemsList()) {
                    if (item.getSelect() != null) {
                        finder.walkSelect(item.getSelect());
                    }
                }
            }
            finder.walkSelect(select);
            return finder.violation;
        } catch (Exception e) {
            // 预检是增强防线：解析失败交给后续 rewrite/explain 处理，不误伤
            return null;
        }
    }

    /**
     * 越权引用明细。
     */
    public record Violation(String column, String value, String reason) {
    }

    private class Finder {
        final DataScopeContext ctx;
        final Set<Long> allowedDepts;
        final Map<Long, Boolean> userInScopeCache = new HashMap<>();
        Violation violation;

        Finder(DataScopeContext ctx) {
            this.ctx = ctx;
            this.allowedDepts = ctx.deptIdList() == null ? Set.of() : new HashSet<>(ctx.deptIdList());
        }

        void walkSelect(Select select) {
            if (violation != null) {
                return;
            }
            if (select instanceof PlainSelect ps) {
                walkPlainSelect(ps);
            } else if (select instanceof SetOperationList sol) {
                for (Select branch : sol.getSelects()) {
                    walkSelect(branch);
                }
            } else if (select instanceof ParenthesedSelect ps && ps.getSelect() != null) {
                walkSelect(ps.getSelect());
            }
        }

        void walkPlainSelect(PlainSelect ps) {
            if (violation != null) {
                return;
            }
            // 本层 SELECT 的别名 → 真实表名映射
            Map<String, String> aliasMap = new HashMap<>();
            collectAlias(ps.getFromItem(), aliasMap);
            if (ps.getJoins() != null) {
                for (Join j : ps.getJoins()) {
                    collectAlias(j.getRightItem(), aliasMap);
                }
            }
            if (ps.getWhere() != null) {
                scan(ps.getWhere(), aliasMap);
            }
            if (ps.getJoins() != null) {
                for (Join j : ps.getJoins()) {
                    if (j.getOnExpression() != null) {
                        scan(j.getOnExpression(), aliasMap);
                    }
                }
            }
            // FROM/JOIN 里的子查询（FROM (SELECT...) x / JOIN (SELECT...) y）
            walkFromItemSubselect(ps.getFromItem());
            if (ps.getJoins() != null) {
                for (Join j : ps.getJoins()) {
                    walkFromItemSubselect(j.getRightItem());
                }
            }
        }

        void collectAlias(FromItem item, Map<String, String> map) {
            if (item instanceof Table t) {
                String name = pure(t.getName()).toLowerCase();
                String alias = t.getAlias() != null ? t.getAlias().getName() : null;
                map.put(name, name);
                if (alias != null && !alias.isBlank()) {
                    map.put(alias.toLowerCase(), name);
                }
            } else if (item instanceof ParenthesedFromItem pf) {
                if (pf.getFromItem() != null) {
                    collectAlias(pf.getFromItem(), map);
                }
                if (pf.getJoins() != null) {
                    for (Join j : pf.getJoins()) {
                        collectAlias(j.getRightItem(), map);
                    }
                }
            }
        }

        void walkFromItemSubselect(FromItem item) {
            if (item instanceof ParenthesedSelect ps && ps.getSelect() != null) {
                walkSelect(ps.getSelect());
            } else if (item instanceof ParenthesedFromItem pf) {
                if (pf.getFromItem() != null) {
                    walkFromItemSubselect(pf.getFromItem());
                }
                if (pf.getJoins() != null) {
                    for (Join j : pf.getJoins()) {
                        walkFromItemSubselect(j.getRightItem());
                    }
                }
            }
        }

        /**
         * 递归扫描表达式树中的字面量比较。
         */
        void scan(Expression expr, Map<String, String> aliasMap) {
            if (violation != null || expr == null) {
                return;
            }
            if (expr instanceof AndExpression a) {
                scan(a.getLeftExpression(), aliasMap);
                scan(a.getRightExpression(), aliasMap);
            } else if (expr instanceof OrExpression o) {
                scan(o.getLeftExpression(), aliasMap);
                scan(o.getRightExpression(), aliasMap);
            } else if (expr instanceof net.sf.jsqlparser.expression.Parenthesis p) {
                scan(p.getExpression(), aliasMap);
            } else if (expr instanceof EqualsTo eq) {
                checkPair(eq.getLeftExpression(), eq.getRightExpression(), aliasMap);
            } else if (expr instanceof NotEqualsTo ne) {
                checkPair(ne.getLeftExpression(), ne.getRightExpression(), aliasMap);
            } else if (expr instanceof InExpression in) {
                if (in.getLeftExpression() instanceof Column c
                        && in.getRightExpression() instanceof ExpressionList<?> list) {
                    for (Object item : list) {
                        if (item instanceof LongValue lv) {
                            checkLiteral(c, String.valueOf(lv.getValue()), aliasMap);
                        } else if (item instanceof StringValue sv) {
                            checkLiteral(c, sv.getValue(), aliasMap);
                        }
                    }
                }
                // IN (SELECT ...) 子查询递归
                if (in.getRightExpression() instanceof ParenthesedSelect ps && ps.getSelect() != null) {
                    walkSelect(ps.getSelect());
                }
            } else if (expr instanceof Between bt && bt.getLeftExpression() instanceof Column c) {
                if (bt.getBetweenExpressionStart() instanceof LongValue lv) {
                    checkLiteral(c, String.valueOf(lv.getValue()), aliasMap);
                }
                if (bt.getBetweenExpressionEnd() instanceof LongValue lv2) {
                    checkLiteral(c, String.valueOf(lv2.getValue()), aliasMap);
                }
            } else if (expr instanceof ExistsExpression ex) {
                if (ex.getRightExpression() instanceof ParenthesedSelect ps && ps.getSelect() != null) {
                    walkSelect(ps.getSelect());
                }
            } else if (expr instanceof ParenthesedSelect ps && ps.getSelect() != null) {
                walkSelect(ps.getSelect());
            } else if (expr instanceof Select sub) {
                walkSelect(sub);
            }
        }

        void checkPair(Expression left, Expression right, Map<String, String> aliasMap) {
            if (!(left instanceof Column c)) {
                return;
            }
            if (right instanceof LongValue lv) {
                checkLiteral(c, String.valueOf(lv.getValue()), aliasMap);
            } else if (right instanceof StringValue sv) {
                checkLiteral(c, sv.getValue(), aliasMap);
            }
        }

        void checkLiteral(Column c, String literal, Map<String, String> aliasMap) {
            if (violation != null) {
                return;
            }
            if (!isScopeColumn(c, aliasMap)) {
                return;
            }
            long value;
            try {
                value = Long.parseLong(literal.trim());
            } catch (NumberFormatException e) {
                return; // 非数字字面量，无法确定越权，不拦截
            }
            String colName = c.getColumnName().toLowerCase();
            String resolvedTable = resolveTable(c, aliasMap);
            boolean userCol = colName.equals("user_id")
                    || (colName.equals("id") && "sys_user".equals(resolvedTable));
            boolean deptCol = colName.equals("dept_id")
                    || (colName.equals("id") && "sys_dept".equals(resolvedTable));

            if (userCol) {
                checkUserLiteral(colName, value);
            } else if (deptCol) {
                checkDeptLiteral(colName, value);
            }
        }

        void checkUserLiteral(String colName, long value) {
            if (ctx.scope() == DataScope.SELF) {
                if (value != ctx.userId()) {
                    violation = new Violation(colName, String.valueOf(value),
                            "当前为 SELF 数据范围，仅允许查询本人数据");
                }
                return;
            }
            // DEPT / DEPT_AND_SUB：被引用的用户必须属于允许部门
            Boolean inScope = userInScopeCache.computeIfAbsent(value, uid -> {
                try {
                    LoginUserVO user = authService.getUserById(uid);
                    if (user.getDepts() == null) {
                        return false;
                    }
                    for (DeptSimpleVO d : user.getDepts()) {
                        if (d.getId() != null && allowedDepts.contains(d.getId())) {
                            return true;
                        }
                    }
                    return false;
                } catch (Exception e) {
                    return false; // 用户不存在或查询失败：不允许
                }
            });
            if (!inScope) {
                violation = new Violation(colName, String.valueOf(value),
                        "被引用的用户不在当前部门数据范围内");
            }
        }

        void checkDeptLiteral(String colName, long value) {
            if (!allowedDepts.contains(value)) {
                violation = new Violation(colName, String.valueOf(value),
                        "引用的部门不在当前数据权限范围内");
            }
        }

        /**
         * 判定列是否与数据权限相关：dept_id/user_id 任意表都算；
         * 裸 id 只有在限定符能解析到 sys_dept/sys_user 时才算。
         */
        boolean isScopeColumn(Column c, Map<String, String> aliasMap) {
            String colName = c.getColumnName() == null ? "" : c.getColumnName().toLowerCase();
            if (colName.equals("dept_id") || colName.equals("user_id")) {
                return true;
            }
            if (!colName.equals("id")) {
                return false;
            }
            return "sys_dept".equals(resolveTable(c, aliasMap))
                    || "sys_user".equals(resolveTable(c, aliasMap));
        }

        String resolveTable(Column c, Map<String, String> aliasMap) {
            Table t = c.getTable();
            if (t == null || t.getName() == null || t.getName().isBlank()) {
                return null;
            }
            return aliasMap.get(pure(t.getName()).toLowerCase());
        }

        String pure(String name) {
            String s = name;
            int dot = s.lastIndexOf('.');
            if (dot >= 0) {
                s = s.substring(dot + 1);
            }
            if (s.startsWith("`") && s.endsWith("`") && s.length() >= 2) {
                s = s.substring(1, s.length() - 1);
            }
            return s;
        }
    }
}
