-- =====================================================================
-- 演示数据重构（2026-12-16）：业务数据全部重建为紧凑中文演示集
-- ---------------------------------------------------------------------
-- 保留：sys_* 权限骨架（31 部门/18 用户/5 角色/权限矩阵）、6 个触发器、索引约束、
--       country(109)/language(6) 字典、user_profile/agentx_* 运行时表
-- 重建：actor/film/category/customer/address/city/rental/payment/inventory/
--       film_actor/film_category/film_text（city 仅 4 个中文城市）
-- 清理：sys_audit_log 清空、月度目标列重置、历史备份表删除
-- 规模：40 影片 / 30 演员 / 10 中文分类 / 80 客户 / 120 拷贝 / 1,172 租赁+支付 1:1
-- 时间窗口：2026-10-01 ~ 2026-12-16（今天）；单量逐月增长 12→16→20 单/天（演示环比 +25%）
-- 幂等：可重跑（先 DELETE 再显式插入；随机化用两步法 UPDATE）
-- =====================================================================
USE checkdata_agent;
SET SESSION cte_max_recursion_depth = 2000;
SET FOREIGN_KEY_CHECKS = 0;

-- ---------- 0. 摘除日期触发器（结束重建） ----------
DROP TRIGGER IF EXISTS customer_create_date;
DROP TRIGGER IF EXISTS payment_date;
DROP TRIGGER IF EXISTS rental_date;

-- ---------- 1. 清空业务表 ----------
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

-- ---------- 2. 分类 10（中文） ----------
INSERT INTO category (category_id, name) VALUES
(1, '动作'), (2, '科幻'), (3, '喜剧'), (4, '剧情'), (5, '悬疑'),
(6, '动画'), (7, '爱情'), (8, '冒险'), (9, '家庭'), (10, '历史');

-- ---------- 3. 城市 4（中文，对应 4 个销售部所在城市） ----------
INSERT INTO city (city_id, city, country_id) VALUES
(601, '上海市', 23), (602, '杭州市', 23), (603, '南京市', 23), (604, '广州市', 23);

-- ---------- 4. 地址 80（每城市 20，中文地址 + 地理坐标） ----------
INSERT INTO address (address_id, address, address2, district, city_id, postal_code, phone, location)
WITH RECURSIVE seq AS (SELECT 1 AS n UNION ALL SELECT n + 1 FROM seq WHERE n < 80)
SELECT n,
       CONCAT(ELT(MOD(n, 10) + 1, '世纪大道', '中山路', '解放路', '人民路', '建设路',
                  '长江路', '黄河路', '和平路', '文化路', '滨江路'), 1 + MOD(n * 13, 400), '号'),
       '华影社区',
       CASE MOD(n - 1, 4)
           WHEN 0 THEN ELT(MOD(n, 3) + 1, '浦东新区', '徐汇区', '静安区')
           WHEN 1 THEN ELT(MOD(n, 3) + 1, '西湖区', '滨江区', '拱墅区')
           WHEN 2 THEN ELT(MOD(n, 3) + 1, '玄武区', '秦淮区', '鼓楼区')
           ELSE ELT(MOD(n, 3) + 1, '天河区', '越秀区', '海珠区') END,
       600 + MOD(n - 1, 4) + 1,
       CONCAT('2', LPAD(10000 + MOD(n * 53, 999), 5, '0')),
       CONCAT('139', LPAD(MOD(n * 265443, 99999999), 8, '0')),
       CASE MOD(n - 1, 4)
           WHEN 0 THEN ST_GeomFromText(CONCAT('POINT(', 121.4737 + MOD(n, 100) * 0.001, ' ', 31.2304 + MOD(n * 7, 100) * 0.001, ')'))
           WHEN 1 THEN ST_GeomFromText(CONCAT('POINT(', 120.1551 + MOD(n, 100) * 0.001, ' ', 30.2741 + MOD(n * 7, 100) * 0.001, ')'))
           WHEN 2 THEN ST_GeomFromText(CONCAT('POINT(', 118.7969 + MOD(n, 100) * 0.001, ' ', 32.0603 + MOD(n * 7, 100) * 0.001, ')'))
           ELSE ST_GeomFromText(CONCAT('POINT(', 113.2644 + MOD(n, 100) * 0.001, ' ', 23.1291 + MOD(n * 7, 100) * 0.001, ')')) END
FROM seq;

-- ---------- 5. 客户 80（中文姓名：20 姓 × 4 名，每城市 20 人，约 1/20 停用） ----------
INSERT INTO customer (customer_id, first_name, last_name, email, address_id, active, create_date)
WITH RECURSIVE seq AS (SELECT 1 AS n UNION ALL SELECT n + 1 FROM seq WHERE n < 80),
surnames AS (SELECT ROW_NUMBER() OVER () AS r, s FROM (
    VALUES ROW('王'), ROW('李'), ROW('张'), ROW('刘'), ROW('陈'), ROW('杨'), ROW('黄'), ROW('赵'),
           ROW('吴'), ROW('周'), ROW('徐'), ROW('孙'), ROW('马'), ROW('朱'), ROW('胡'), ROW('郭'),
           ROW('何'), ROW('林'), ROW('罗'), ROW('郑')) AS v(s)),
given AS (SELECT ROW_NUMBER() OVER () AS r, g FROM (
    VALUES ROW('伟'), ROW('娜'), ROW('敏'), ROW('洋')) AS v(g))
SELECT n,
       g.g,
       s.s,
       CONCAT('kehu', n, '@huaying.com.cn'),
       n,
       IF(MOD(n, 20) = 0, 0, 1),
       DATE_ADD('2025-06-01', INTERVAL MOD(n * 37, 400) DAY)
FROM seq
JOIN surnames s ON s.r = MOD(n - 1, 20) + 1
JOIN given g ON g.r = MOD(FLOOR((n - 1) / 20), 4) + 1;

-- ---------- 6. 影片 40（中文片名/简介，2025-2026 发行，5 档费率各 8 部） ----------
-- 注：film_text 由 ins_film 触发器自动镜像
INSERT INTO film (film_id, title, description, release_year, language_id, original_language_id,
                  rental_duration, rental_rate, length, replacement_cost, rating, special_features)
SELECT n,
       t,
       CONCAT('《', t, '》', ELT(MOD(n, 6) + 1,
           '：一部荡气回肠的剧情片，讲述平凡人在时代洪流中的坚守与抉择。',
           '：一部紧张刺激的动作片，正义与阴谋的正面交锋，拳拳到肉。',
           '：一部温馨治愈的喜剧片，笑中带泪的都市生活小品。',
           '：一部烧脑悬疑的推理片，迷雾重重，真相扑朔迷离。',
           '：一部震撼视效的科幻片，探索人类未来的无限可能。',
           '：一部温暖人心的家庭片，亲情是永恒的港湾。')),
       IF(n > 24, 2026, 2025),
       4,
       NULL,
       3 + MOD(n, 5),
       ELT(CEIL(n / 8), 0.99, 1.99, 2.99, 3.99, 4.99),
       70 + MOD(n * 13, 110),
       9.99 + MOD(n * 11, 20),
       ELT(MOD(n, 5) + 1, 'G', 'PG', 'PG-13', 'R', 'NC-17'),
       ELT(MOD(n, 3) + 1, 'Trailers,Deleted Scenes', 'Trailers,Commentaries', 'Deleted Scenes,Behind the Scenes')
FROM (VALUES
ROW(1,'星河远征'), ROW(2,'雾都谜案'), ROW(3,'春风十里'), ROW(4,'雪域长歌'), ROW(5,'孤岛回声'),
ROW(6,'夜航星'), ROW(7,'长安旧事'), ROW(8,'山城晚风'), ROW(9,'雨巷'), ROW(10,'北国列车'),
ROW(11,'时光邮局'), ROW(12,'深海来客'), ROW(13,'稻香'), ROW(14,'昆仑哨所'), ROW(15,'天台月光'),
ROW(16,'纸鸢'), ROW(17,'风起长街'), ROW(18,'逐浪少年'), ROW(19,'萤火之夏'), ROW(20,'古城谜云'),
ROW(21,'无声告白'), ROW(22,'山海之间'), ROW(23,'破晓之前'), ROW(24,'候鸟南归'), ROW(25,'老街灯影'),
ROW(26,'云端之上'), ROW(27,'溪山行旅'), ROW(28,'烟火人间'), ROW(29,'归途列车'), ROW(30,'拾光者'),
ROW(31,'暗涌'), ROW(32,'白鹭洲'), ROW(33,'湖畔诗人'), ROW(34,'铁马冰河'), ROW(35,'小巷深处'),
ROW(36,'极昼'), ROW(37,'半城烟雨'), ROW(38,'少年游'), ROW(39,'星落平原'), ROW(40,'沙海驼铃')
) AS v(n, t);

-- ---------- 7. 演员 30（中文姓名） ----------
INSERT INTO actor (actor_id, first_name, last_name)
SELECT 200 + n, fn, ln FROM (VALUES
ROW(1,'明远','陈'), ROW(2,'婉清','苏'), ROW(3,'浩然','林'), ROW(4,'雨桐','周'), ROW(5,'凯文','郑'),
ROW(6,'雪莉','吴'), ROW(7,'志强','黄'), ROW(8,'梦洁','徐'), ROW(9,'立群','孙'), ROW(10,'晓芸','朱'),
ROW(11,'俊杰','胡'), ROW(12,'晨曦','高'), ROW(13,'紫萱','罗'), ROW(14,'永康','梁'), ROW(15,'佳音','宋'),
ROW(16,'志豪','唐'), ROW(17,'雅静','冯'), ROW(18,'建华','董'), ROW(19,'文轩','萧'), ROW(20,'思远','程'),
ROW(21,'若曦','沈'), ROW(22,'立诚','金'), ROW(23,'子萱','魏'), ROW(24,'云帆','蒋'), ROW(25,'沐晴','韩'),
ROW(26,'少华','秦'), ROW(27,'诺言','许'), ROW(28,'雨欣','田'), ROW(29,'星辰','夏'), ROW(30,'亦可','陆')
) AS v(n, fn, ln);

-- ---------- 8. film_actor 120（每片 3 名演员，片内不重复） ----------
INSERT INTO film_actor (actor_id, film_id)
WITH RECURSIVE seq AS (SELECT 1 AS n UNION ALL SELECT n + 1 FROM seq WHERE n < 120)
SELECT 200 + MOD(n - 1, 30) + 1, FLOOR((n - 1) / 3) + 1
FROM seq;

-- ---------- 9. film_category 60（每片 1-2 个分类） ----------
INSERT INTO film_category (film_id, category_id)
WITH RECURSIVE seq AS (SELECT 1 AS n UNION ALL SELECT n + 1 FROM seq WHERE n < 40)
SELECT n, 1 + MOD(n * 3, 10)
FROM seq;

INSERT INTO film_category (film_id, category_id)
WITH RECURSIVE seq AS (SELECT 1 AS n UNION ALL SELECT n + 1 FROM seq WHERE n < 20)
SELECT 1 + MOD(n * 7, 40), 1 + MOD(n * 11, 10)
FROM seq
ON DUPLICATE KEY UPDATE film_id = film_id;

-- ---------- 10. 库存 120（每片 3 份拷贝） ----------
INSERT INTO inventory (inventory_id, film_id)
WITH RECURSIVE seq AS (SELECT 1 AS n UNION ALL SELECT n + 1 FROM seq WHERE n < 120)
SELECT n, FLOOR((n - 1) / 3) + 1
FROM seq;

-- ---------- 11. 租赁 1,172（2026-10-01 ~ 2026-12-16） ----------
-- 单量逐月增长：10 月 12 单/天 → 11 月 16 → 12 月 20（环比 +25% 演示）
-- 4 个销售部均分（每部每天 3/4/5 单）；rental_date 秒级互异 → 唯一键零碰撞
-- 11-20 起约 1/7 未归还 → 在租中/超期/催还待办真实可演示
INSERT INTO rental (rental_id, rental_date, inventory_id, customer_id, return_date, user_id, dept_id)
WITH RECURSIVE days AS (SELECT 0 AS d UNION ALL SELECT d + 1 FROM days WHERE d < 76),
seq AS (SELECT 1 AS s UNION ALL SELECT s + 1 FROM seq WHERE s < 20)
SELECT d * 20 + s AS rental_id,
       DATE_ADD(DATE_ADD('2026-10-01 09:00:00', INTERVAL d DAY), INTERVAL s * 3437 SECOND),
       1 + MOD(d * 11 + s * 3, 120),
       1 + MOD(d * 7 + s * 5, 80),
       CASE WHEN d >= 50 AND MOD(d + s, 7) = 0 THEN NULL
            ELSE DATE_ADD(DATE_ADD(DATE_ADD('2026-10-01 09:00:00', INTERVAL d DAY), INTERVAL s * 3437 SECOND),
                          INTERVAL 1 + MOD(d + s, 3) DAY) END,
       ELT(MOD(s - 1, 4) + 1, 20, 21, 22, 23),
       ELT(MOD(s - 1, 4) + 1, 211, 221, 231, 311)
FROM days
JOIN seq ON seq.s <= CASE WHEN days.d < 31 THEN 12 WHEN days.d < 61 THEN 16 ELSE 20 END;

-- ---------- 12. 支付 1,172（与租赁 1:1，payment_id = rental_id，金额 = 影片费率） ----------
INSERT INTO payment (payment_id, customer_id, user_id, rental_id, amount, payment_date, dept_id)
SELECT r.rental_id,
       r.customer_id,
       r.user_id,
       r.rental_id,
       (SELECT f.rental_rate FROM inventory i JOIN film f ON i.film_id = f.film_id WHERE i.inventory_id = r.inventory_id),
       DATE_ADD(r.rental_date, INTERVAL MOD(r.rental_id * 97, 300) MINUTE),
       r.dept_id
FROM rental r;

-- ---------- 13. 两步法随机化（UPDATE 中 RAND() 逐行求值，规避 CTE 重复求值脏数据） ----------
-- 客户倾斜：40% 租赁流向 16 位常客（演示常客标签）
UPDATE rental SET customer_id = 1 + FLOOR(RAND() * 16) WHERE RAND() < 0.4;

-- 热度加权：40% 租赁流向前 8 部热片（inventory 1~24，演示热映排行分化）
UPDATE rental SET inventory_id = 1 + FLOOR(RAND() * 24) WHERE RAND() < 0.4;

-- 业务语义：同一拷贝同时只能被租一次（重复在租的旧单补归还日）
UPDATE rental r JOIN (
  SELECT inventory_id, MAX(rental_id) AS keep_id FROM rental
  WHERE return_date IS NULL GROUP BY inventory_id
) k ON r.inventory_id = k.inventory_id
SET r.return_date = DATE_ADD(r.rental_date, INTERVAL 1 + MOD(r.rental_id, 3) DAY)
WHERE r.return_date IS NULL AND r.rental_id <> k.keep_id;

-- 重定向后支付金额与新影片费率对齐
UPDATE payment p JOIN rental r ON p.rental_id = r.rental_id
JOIN inventory i ON r.inventory_id = i.inventory_id JOIN film f ON i.film_id = f.film_id
SET p.amount = f.rental_rate;

-- ---------- 14. 重建日期触发器 ----------
CREATE TRIGGER customer_create_date BEFORE INSERT ON customer FOR EACH ROW SET NEW.create_date = NOW();
CREATE TRIGGER payment_date BEFORE INSERT ON payment FOR EACH ROW SET NEW.payment_date = NOW();
CREATE TRIGGER rental_date BEFORE INSERT ON rental FOR EACH ROW SET NEW.rental_date = NOW();

-- ---------- 15. 清理 ----------
TRUNCATE TABLE sys_audit_log;
UPDATE sys_dept SET monthly_target_rentals = NULL;
DROP TABLE IF EXISTS rental_bak_20261216;
DROP TABLE IF EXISTS address_bak_20261216;

SET FOREIGN_KEY_CHECKS = 1;

-- ---------- 16. 校验 ----------
SELECT 'actor' AS t, COUNT(*) AS n FROM actor
UNION ALL SELECT 'film', COUNT(*) FROM film
UNION ALL SELECT 'category', COUNT(*) FROM category
UNION ALL SELECT 'city', COUNT(*) FROM city
UNION ALL SELECT 'address', COUNT(*) FROM address
UNION ALL SELECT 'customer', COUNT(*) FROM customer
UNION ALL SELECT 'inventory', COUNT(*) FROM inventory
UNION ALL SELECT 'film_actor', COUNT(*) FROM film_actor
UNION ALL SELECT 'film_category', COUNT(*) FROM film_category
UNION ALL SELECT 'film_text', COUNT(*) FROM film_text
UNION ALL SELECT 'rental', COUNT(*) FROM rental
UNION ALL SELECT 'payment', COUNT(*) FROM payment
UNION ALL SELECT 'active_rental', COUNT(*) FROM rental WHERE return_date IS NULL
UNION ALL SELECT 'overdue_rental', COUNT(*) FROM rental r JOIN inventory i ON r.inventory_id = i.inventory_id JOIN film f ON i.film_id = f.film_id WHERE r.return_date IS NULL AND NOW() > DATE_ADD(r.rental_date, INTERVAL f.rental_duration DAY);

SELECT DATE_FORMAT(payment_date, '%Y-%m') AS m, COUNT(*) AS cnt, ROUND(SUM(amount), 2) AS rev
FROM payment GROUP BY DATE_FORMAT(payment_date, '%Y-%m') ORDER BY m;

SELECT d.name, COUNT(r.rental_id) AS n, ROUND(COALESCE(SUM(p.amount), 0), 2) AS rev
FROM sys_dept d JOIN rental r ON r.dept_id = d.id JOIN payment p ON p.rental_id = r.rental_id
GROUP BY d.id, d.name ORDER BY rev DESC;
