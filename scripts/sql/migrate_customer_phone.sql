-- =====================================================================
-- 管理台精修 · 分支2：客户模型与金额策略（需求 4 数据部分）2026-12-17
-- ---------------------------------------------------------------------
-- 1. customer 去 email、加 phone（登记字段=展示字段：姓名/电话/城市）
-- 2. phone 回填 11 位中文手机号（13 号段，按 customer_id 确定性生成，可重跑）
-- 幂等：用 INFORMATION_SCHEMA 判断列是否存在，重复执行无副作用
-- =====================================================================
USE checkdata_agent;

-- ---------- 1. DROP email（存在才删） ----------
SET @has_email := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
                   WHERE TABLE_SCHEMA = 'checkdata_agent' AND TABLE_NAME = 'customer' AND COLUMN_NAME = 'email');
SET @drop_email := IF(@has_email > 0, 'ALTER TABLE customer DROP COLUMN email', 'SELECT 1');
PREPARE stmt FROM @drop_email; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- ---------- 2. ADD phone（不存在才加） ----------
SET @has_phone := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
                   WHERE TABLE_SCHEMA = 'checkdata_agent' AND TABLE_NAME = 'customer' AND COLUMN_NAME = 'phone');
SET @add_phone := IF(@has_phone = 0,
    'ALTER TABLE customer ADD COLUMN phone VARCHAR(20) NOT NULL COMMENT ''联系电话'' AFTER name',
    'SELECT 1');
PREPARE stmt FROM @add_phone; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- ---------- 3. 回填手机号（13x 号段 11 位，确定性生成） ----------
UPDATE customer
SET phone = CONCAT('13', MOD(customer_id, 10), LPAD(10000000 + customer_id * 137, 8, '0'))
WHERE phone = '' OR phone IS NULL;

-- ---------- 4. 校验 ----------
SELECT customer_id, name, phone, address_id FROM customer ORDER BY customer_id LIMIT 5;
SELECT 'email_col' AS item, COUNT(*) AS n FROM INFORMATION_SCHEMA.COLUMNS
WHERE TABLE_SCHEMA = 'checkdata_agent' AND TABLE_NAME = 'customer' AND COLUMN_NAME = 'email'
UNION ALL
SELECT 'phone_col', COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
WHERE TABLE_SCHEMA = 'checkdata_agent' AND TABLE_NAME = 'customer' AND COLUMN_NAME = 'phone';
