package com.checkdata.agent.service.permission;

import com.checkdata.agent.common.datascope.DataScopeContext;
import com.checkdata.agent.common.enums.DataScope;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.schema.Table;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.stream.Collectors;

/**
 * sys_user_dept 表权限规则：挂人关系按数据范围收敛。
 * <p>
 * SELF：仅本人挂载行（user_id = ?）；
 * DEPT/DEPT_AND_SUB：仅本部门（含子部门）的挂载行（dept_id IN ...）；
 * ALL：不限制。
 */
@Component
public class SysUserDeptPermissionRule implements PermissionRule {

    private static final String TABLE = "sys_user_dept";
    private static final String USER_COLUMN = "user_id";
    private static final String DEPT_COLUMN = "dept_id";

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

        if (ctx.scope() == DataScope.SELF) {
            String uid = (ctx.userId() == null) ? "NULL" : String.valueOf(ctx.userId());
            return SqlCondSupport.parseCond(qualifier + "." + USER_COLUMN + " = " + uid);
        }

        // DEPT / DEPT_AND_SUB
        String inList = (ctx.deptIdList() == null || ctx.deptIdList().isEmpty())
                ? "NULL"
                : ctx.deptIdList().stream().map(String::valueOf).collect(Collectors.joining(", "));
        return SqlCondSupport.parseCond(qualifier + "." + DEPT_COLUMN + " IN (" + inList + ")");
    }
}
