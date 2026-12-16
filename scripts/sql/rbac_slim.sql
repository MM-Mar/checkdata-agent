-- =====================================================================
-- 管理台精修 · 分支1：角色组织瘦身（需求 1+2+3）2026-12-17
-- ---------------------------------------------------------------------
-- 执行前必须 mysqldump 备份（见 scripts/sql/backups/pre_rbac_slim_20261217.sql）
-- 1. 删 market_staff 角色 + 2 个市场用户（33/42）+ 2 个售后用户（32/41）
-- 2. 删 8 个市场/售后部门（212/213/222/223/232/233/312/313）
-- 3. 删 analyst 角色 + 5 个分析员账号（11/24/25/26/27）及权限行
-- 4. 删 market_staff 的 6 条表权限行；employee 角色改名"销售员工"
-- 5. 新增华南大区经理演示账号（huanan_mgr，manager，挂 301）
-- 幂等：可重复执行（删除条件均为存在性判断）
-- =====================================================================
USE checkdata_agent;

-- ---------- 0. 账号/挂载/角色关系清理 ----------
-- 市场/售后演示账号（33 上海市场、42 杭州市场、32 上海售后、41 杭州售后）
DELETE FROM sys_user_role WHERE user_id IN (33, 42, 32, 41);
DELETE FROM sys_user_dept WHERE user_id IN (33, 42, 32, 41);
DELETE FROM user_profile WHERE user_id IN (33, 42, 32, 41);
DELETE FROM sys_user WHERE id IN (33, 42, 32, 41);

-- 分析员账号（11 上海 / 24 杭州 / 25 南京 / 26 广州 / 27 跨区）
DELETE FROM sys_user_role WHERE user_id IN (11, 24, 25, 26, 27);
DELETE FROM sys_user_dept WHERE user_id IN (11, 24, 25, 26, 27);
DELETE FROM user_profile WHERE user_id IN (11, 24, 25, 26, 27);
DELETE FROM sys_user WHERE id IN (11, 24, 25, 26, 27);

-- ---------- 1. 表权限行清理 ----------
-- market_staff 6 条（film/category/film_category/inventory/payment/rental）
DELETE FROM sys_data_table_permission WHERE role_code = 'market_staff';
-- analyst 14 条
DELETE FROM sys_data_table_permission WHERE role_code = 'analyst';

-- ---------- 2. 角色清理 ----------
DELETE FROM sys_role WHERE code = 'market_staff';
DELETE FROM sys_role WHERE code = 'analyst';
-- employee 改名"销售员工"
UPDATE sys_role SET name = '销售员工' WHERE code = 'employee';

-- ---------- 3. 部门清理（市场/售后 8 个，先摘除残留挂载再删） ----------
DELETE FROM sys_user_dept WHERE dept_id IN (212, 213, 222, 223, 232, 233, 312, 313);
DELETE FROM sys_dept WHERE id IN (212, 213, 222, 223, 232, 233, 312, 313);

-- ---------- 4. 新增华南大区经理演示账号（挂 301 华南大区） ----------
INSERT INTO sys_user (id, username, password, nickname, status)
SELECT 43, 'huanan_mgr', '123456', '华南大区经理', 'ACTIVE'
WHERE NOT EXISTS (SELECT 1 FROM sys_user WHERE id = 43);

INSERT INTO sys_user_role (user_id, role_id)
SELECT 43, r.id FROM sys_role r WHERE r.code = 'manager'
  AND NOT EXISTS (SELECT 1 FROM sys_user_role WHERE user_id = 43 AND role_id = r.id);

INSERT INTO sys_user_dept (user_id, dept_id)
SELECT 43, 301
WHERE NOT EXISTS (SELECT 1 FROM sys_user_dept WHERE user_id = 43 AND dept_id = 301);

-- ---------- 5. 校验 ----------
SELECT 'role' AS item, COUNT(*) AS n FROM sys_role
UNION ALL SELECT 'dept', COUNT(*) FROM sys_dept
UNION ALL SELECT 'user', COUNT(*) FROM sys_user
UNION ALL SELECT 'market_perm', COUNT(*) FROM sys_data_table_permission WHERE role_code = 'market_staff'
UNION ALL SELECT 'analyst_perm', COUNT(*) FROM sys_data_table_permission WHERE role_code = 'analyst';
