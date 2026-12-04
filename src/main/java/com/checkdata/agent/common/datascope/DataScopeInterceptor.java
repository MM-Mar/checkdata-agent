package com.checkdata.agent.common.datascope;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.extension.plugins.handler.DataPermissionHandler;
import lombok.extern.slf4j.Slf4j;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.expression.Parenthesis;
import net.sf.jsqlparser.expression.operators.conditional.AndExpression;
import net.sf.jsqlparser.expression.operators.relational.EqualsTo;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.schema.Table;

import java.lang.reflect.Method;

@Slf4j
public class DataScopeInterceptor implements DataPermissionHandler {

    @Override
    public Expression getSqlSegment(Expression where, String mappedStatementId) {
        try {
            Class<?> mapperClass = Class.forName(mappedStatementId.substring(0, mappedStatementId.lastIndexOf(".")));
            String methodName = mappedStatementId.substring(mappedStatementId.lastIndexOf(".") + 1);

            DataScope annotation = findDataScope(mapperClass, methodName);
            if (annotation == null) return where;

            if (StpUtil.hasRole("admin")) return where;

            Long loginId = StpUtil.getLoginIdAsLong();
            if (loginId == null) return where;

            String alias = annotation.tableAlias();
            String column = annotation.userColumn();
            Column userCol = alias.isEmpty() ? new Column(column) : new Column(new Table(alias), column);

            EqualsTo eq = new EqualsTo();
            eq.setLeftExpression(userCol);
            eq.setRightExpression(new LongValue(loginId));

            Parenthesis paren = new Parenthesis();
            paren.setExpression(eq);
            Expression newCond = paren;
            if (where == null) return newCond;
            return new AndExpression(where, newCond);

        } catch (Exception e) {
            log.warn("[DataScope] 注入失败，跳过: mappedStatementId={}, err={}", mappedStatementId, e.getMessage());
            return where;
        }
    }

    private DataScope findDataScope(Class<?> mapperClass, String methodName) {
        DataScope onClass = mapperClass.getAnnotation(DataScope.class);
        if (onClass != null) return onClass;
        for (Method m : mapperClass.getMethods()) {
            if (m.getName().equals(methodName)) {
                DataScope onMethod = m.getAnnotation(DataScope.class);
                if (onMethod != null) return onMethod;
            }
        }
        return null;
    }
}