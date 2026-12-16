package com.checkdata.agent.service.permission;

import com.checkdata.agent.common.datascope.DataScopeContext;
import com.checkdata.agent.common.enums.DataScope;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.schema.Table;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.stream.Collectors;

/**
 * sys_dept 表权限规则：部门目录按数据范围收敛。
 * <p>
 * SELF：仅本人所属部门；DEPT/DEPT_AND_SUB：仅本部门（含子部门）；
 * ALL：不限制。
 */
@Component
public class SysDeptPermissionRule implements PermissionRule {

    private static final String TABLE = "sys_dept";
    private static final String PK_COLUMN = "id";

    @Override
    public Set<String> managedTables() {
        return Set.of(TABLE);
    }

    @Override
    public Expression buildCondition(Table table, DataScopeContext ctx) {
        if (ctx == null || ctx.scope() == DataScope.ALL) {
            return null;
        }
        String qualifier = SqlCondSupport.qualifierOf(table);
        String inList = (ctx.deptIdList() == null || ctx.deptIdList().isEmpty())
                ? "NULL"
                : ctx.deptIdList().stream().map(String::valueOf).collect(Collectors.joining(", "));
        return SqlCondSupport.parseCond(qualifier + "." + PK_COLUMN + " IN (" + inList + ")");
    }
}
