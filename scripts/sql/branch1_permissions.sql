-- 分支1 P0 权限修复（2026-12-16 基于真实数据库盘点）
-- D1: market_staff 补 6 张表查询权（选品定价业务需要：影片/分类/关联/库存/支付/租赁）
-- D2: store 表不存在，清理其权限行
USE checkdata_agent;

INSERT INTO sys_data_table_permission (role_code, table_name, can_query, can_export) VALUES
('market_staff','film',1,0),
('market_staff','category',1,0),
('market_staff','film_category',1,0),
('market_staff','inventory',1,0),
('market_staff','payment',1,0),
('market_staff','rental',1,0);

DELETE FROM sys_data_table_permission WHERE table_name='store';
