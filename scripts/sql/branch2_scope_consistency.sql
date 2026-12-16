-- 分支2 P1 权限一致性（2026-12-16）
-- E1: employee 对 11 张主数据表 can_query 置 0
--     （这些表无 user_id/dept_id，SELF 数据权限拦截为 1=0，点进去恒 0 行；
--       权限配置与真实能力对齐：employee 只保留 payment/rental 可查）
-- E4: payment/rental 的 dept_id 去掉悬空默认值 1（sys_dept 从 100 起），
--     写入时由服务端 validateScopeColumns() 强制校验
USE checkdata_agent;

UPDATE sys_data_table_permission SET can_query = 0
WHERE role_code = 'employee'
  AND table_name IN ('actor','address','category','city','country','film',
                     'film_actor','film_category','film_text','inventory','language');

ALTER TABLE payment MODIFY dept_id BIGINT NOT NULL COMMENT '所属部门（sys_dept.id）';
ALTER TABLE rental  MODIFY dept_id BIGINT NOT NULL COMMENT '所属部门（sys_dept.id）';
