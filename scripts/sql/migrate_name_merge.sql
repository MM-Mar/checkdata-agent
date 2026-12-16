-- 一次性迁移（2026-12-16）：customer/actor 的 first_name + last_name 合并为单字段 name
-- 说明：演示数据随重置脚本重建（migrate 先清空业务表再改列结构，随后跑 demo_data_reset.sql 重填）
USE checkdata_agent;
SET FOREIGN_KEY_CHECKS = 0;

DELETE FROM film_text;
DELETE FROM film_actor;
DELETE FROM film_category;
DELETE FROM inventory;
DELETE FROM payment;
DELETE FROM rental;
DELETE FROM customer;
DELETE FROM address;
DELETE FROM city;
DELETE FROM actor;
DELETE FROM film;
DELETE FROM category;

ALTER TABLE customer
  DROP INDEX idx_last_name,
  DROP COLUMN first_name,
  DROP COLUMN last_name,
  ADD COLUMN name VARCHAR(90) NOT NULL COMMENT '客户姓名' AFTER customer_id;

ALTER TABLE actor
  DROP INDEX idx_actor_last_name,
  DROP COLUMN first_name,
  DROP COLUMN last_name,
  ADD COLUMN name VARCHAR(90) NOT NULL COMMENT '演员姓名' AFTER actor_id;

SET FOREIGN_KEY_CHECKS = 1;
