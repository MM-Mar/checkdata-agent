-- =====================================================================
-- 管理台精修 · 演示账号密码标准化（2026-12-17）
-- ---------------------------------------------------------------------
-- sh_mgr/sh_sales_lead/hz_mgr 此前为 "password"（Spring 示例哈希），
-- 与其余演示账号（123456）不一致；统一为 123456（明文，应用启动时
-- PasswordMigrationRunner 自动迁移为 BCrypt）。
-- 幂等：仅在密码仍是旧哈希时更新。
-- =====================================================================
USE checkdata_agent;

UPDATE sys_user
SET password = '123456'
WHERE username IN ('sh_mgr', 'sh_sales_lead', 'hz_mgr')
  AND password LIKE '$2a$10$N9qo8uLOickgx2ZMRZoMyeI%';

SELECT id, username, IF(password = '123456', 'plain-123456', 'bcrypt') AS pwd_state
FROM sys_user WHERE username IN ('sh_mgr', 'sh_sales_lead', 'hz_mgr');
