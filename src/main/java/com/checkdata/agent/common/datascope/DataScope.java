package com.checkdata.agent.common.datascope;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface DataScope {

    String tableAlias() default "";

    String userColumn() default "user_id";

    String deptColumn() default "dept_id";

    String roleColumn() default "role_code";
}