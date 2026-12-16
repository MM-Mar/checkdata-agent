-- =====================================================================
-- 管理台精修 · 分支3：开错单作废闭环（需求 5 数据层）2026-12-17
-- ---------------------------------------------------------------------
-- rental / payment 加 cancelled TINYINT NOT NULL DEFAULT 0（软作废标记）
-- 作废=两表同事务置 1 + 审计 biz.cancel；统计口径统一排除 cancelled=1
-- 幂等：用 INFORMATION_SCHEMA 判断列是否存在，重复执行无副作用
-- =====================================================================
USE checkdata_agent;

-- ---------- 1. rental.cancelled ----------
SET @has_c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
               WHERE TABLE_SCHEMA = 'checkdata_agent' AND TABLE_NAME = 'rental' AND COLUMN_NAME = 'cancelled');
SET @add_c := IF(@has_c = 0,
    'ALTER TABLE rental ADD COLUMN cancelled TINYINT NOT NULL DEFAULT 0 COMMENT ''作废标记(1=已作废)'' AFTER return_date',
    'SELECT 1');
PREPARE stmt FROM @add_c; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- ---------- 2. payment.cancelled ----------
SET @has_p := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
               WHERE TABLE_SCHEMA = 'checkdata_agent' AND TABLE_NAME = 'payment' AND COLUMN_NAME = 'cancelled');
SET @add_p := IF(@has_p = 0,
    'ALTER TABLE payment ADD COLUMN cancelled TINYINT NOT NULL DEFAULT 0 COMMENT ''作废标记(1=已作废)'' AFTER amount',
    'SELECT 1');
PREPARE stmt FROM @add_p; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- ---------- 3. 校验 ----------
SELECT 'rental_cancelled' AS item, COUNT(*) AS n FROM INFORMATION_SCHEMA.COLUMNS
WHERE TABLE_SCHEMA = 'checkdata_agent' AND TABLE_NAME = 'rental' AND COLUMN_NAME = 'cancelled'
UNION ALL
SELECT 'payment_cancelled', COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
WHERE TABLE_SCHEMA = 'checkdata_agent' AND TABLE_NAME = 'payment' AND COLUMN_NAME = 'cancelled';
