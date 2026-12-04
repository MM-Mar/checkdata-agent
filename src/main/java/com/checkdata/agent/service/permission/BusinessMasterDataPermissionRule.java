package com.checkdata.agent.service.permission;

import com.checkdata.agent.common.datascope.DataScopeContext;
import com.checkdata.agent.common.enums.DataScope;
import com.checkdata.agent.service.DataScopeRewriter;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.schema.Table;
import org.springframework.stereotype.Component;

import java.util.Set;

@Component
public class BusinessMasterDataPermissionRule implements PermissionRule {

    private static final Set<String> TABLES = Set.of(
            "actor", "address", "category", "city", "country",
            "film", "film_actor", "film_category", "film_text",
            "inventory", "language", "store"
    );

    @Override
    public Set<String> managedTables() {
        return TABLES;
    }

    @Override
    public Expression buildCondition(Table table, DataScopeContext ctx) {
        if (ctx == null || ctx.scope() == DataScope.ALL) {
            return null;
        }
        String tableName = SqlCondSupport.pureName(table);
        if (ctx.scope() == DataScope.SELF) {
            throw new DataScopeRewriter.RewriteException(
                    "SELF 级别无权限访问业务主数据表: " + tableName, null);
        }
        return null;
    }
}