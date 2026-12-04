package com.checkdata.agent.service.permission;

import com.checkdata.agent.common.datascope.DataScopeContext;
import com.checkdata.agent.common.enums.DataScope;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.schema.Table;
import org.springframework.stereotype.Component;

import java.util.Set;

@Component
public class AgentxSessionPermissionRule implements PermissionRule {

    private static final Set<String> TABLES = Set.of("agentx_session");

    @Override
    public Set<String> managedTables() {
        return TABLES;
    }

    @Override
    public Expression buildCondition(Table table, DataScopeContext ctx) {
        if (ctx == null || ctx.scope() == DataScope.ALL) {
            return null;
        }
        String qualifier = SqlCondSupport.qualifierOf(table);
        String uidStr = (ctx.userId() == null) ? "NULL" : "'" + ctx.userId() + "'";

        if (ctx.scope() == DataScope.SELF) {
            String subSql = qualifier + ".conversation_id IN ("
                    + "SELECT conversation_id FROM agentx_conversation WHERE user_id = " + uidStr + ")";
            return SqlCondSupport.parseCond(subSql);
        }
        return null;
    }
}