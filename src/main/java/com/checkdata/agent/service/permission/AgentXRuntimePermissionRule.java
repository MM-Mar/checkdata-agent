package com.checkdata.agent.service.permission;

import com.checkdata.agent.common.datascope.DataScopeContext;
import com.checkdata.agent.common.enums.DataScope;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.schema.Table;
import org.springframework.stereotype.Component;

import java.util.Set;

@Component
public class AgentXRuntimePermissionRule implements PermissionRule {

    private static final Set<String> DIRECT_USERID_TABLES = Set.of("agentx_conversation", "agentx_memory");
    private static final Set<String> BY_CONV_TABLES = Set.of("agentx_trace", "agentx_file");
    private static final Set<String> ALL_TABLES;

    static {
        ALL_TABLES = Set.of(
                "agentx_conversation", "agentx_memory",
                "agentx_trace", "agentx_file"
        );
    }

    @Override
    public Set<String> managedTables() {
        return ALL_TABLES;
    }

    @Override
    public Expression buildCondition(Table table, DataScopeContext ctx) {
        if (ctx == null || ctx.scope() == DataScope.ALL) {
            return null;
        }
        String tableName = SqlCondSupport.pureName(table).toLowerCase();
        String qualifier = SqlCondSupport.qualifierOf(table);

        String uidStr = (ctx.userId() == null) ? "NULL" : "'" + ctx.userId() + "'";

        if (DIRECT_USERID_TABLES.contains(tableName)) {
            if (ctx.scope() == DataScope.SELF) {
                return SqlCondSupport.parseCond(qualifier + ".user_id = " + uidStr);
            }
            return null;
        }

        if (BY_CONV_TABLES.contains(tableName)) {
            if (ctx.scope() == DataScope.SELF) {
                String subSql = qualifier + ".conversation_id IN ("
                        + "SELECT conversation_id FROM agentx_conversation WHERE user_id = " + uidStr + ")";
                return SqlCondSupport.parseCond(subSql);
            }
            return null;
        }

        return null;
    }
}