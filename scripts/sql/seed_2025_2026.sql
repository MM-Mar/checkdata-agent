-- =====================================================================
-- 分支4（已确认执行）：近12个月业务数据补种（中文内容）
-- 业务期：2025-12-01 ~ 2026-12-14
-- 内容：
--   城市 4（上海市/杭州市/南京市/广州市，对应 4 个销售部所在城市）
--   地址 240（中文地址，关联新城市）
--   客户 240（中文姓名，华影影院会员）
--   影片 100（中文片名/中文简介，2025-2026 发行，Mandarin 语言）
--   演员 60（中文姓名）
--   film_actor 600（每部新片 4 新演员 + 2 老演员）
--   film_category 150
--   库存 400（每部新片 4 份拷贝；inventory 无 store_id 列，库中该列已裁剪）
--   租赁 15,600（4 销售部均匀分布；2026-11 起约 1/4 未归还 → 在租中真实）
--   支付 15,600（与租赁 1:1，金额=影片租赁费率）
-- 重要说明：
--   1) rental/payment/customer 有 BEFORE INSERT 触发器强制日期=NOW()，
--      补种期间临时摘除，脚本结束按原定义重建（DROP TRIGGER IF EXISTS 保证可重入）。
--   2) 租赁采用"确定性插入 + UPDATE 随机化"两步法：INSERT 保证唯一键零碰撞，
--      UPDATE 中 RAND() 逐行求值，避免 CTE 合并展开后 RAND() 重复求值的脏数据。
--   3) film_text 由 ins_film AFTER INSERT 触发器自动镜像，脚本不显式插入。
--   4) 幂等：显式主键 + INSERT IGNORE，可重复执行；只增不删，保留 2005-2006 历史。
-- =====================================================================
USE checkdata_agent;
SET SESSION cte_max_recursion_depth = 20000;

-- ---------- 0. 摘除日期触发器（补种结束重建） ----------
DROP TRIGGER IF EXISTS customer_create_date;
DROP TRIGGER IF EXISTS payment_date;
DROP TRIGGER IF EXISTS rental_date;

-- ---------- 1. 城市 ----------
INSERT IGNORE INTO city (city_id, city, country_id) VALUES
(601, '上海市', 23), (602, '杭州市', 23), (603, '南京市', 23), (604, '广州市', 23);

-- ---------- 2. 地址 240（中文地址，含地理坐标） ----------
INSERT IGNORE INTO address (address_id, address, address2, district, city_id, postal_code, phone, location)
WITH RECURSIVE seq AS (SELECT 1 AS n UNION ALL SELECT n + 1 FROM seq WHERE n < 240)
SELECT 605 + n,
       CONCAT(ELT(MOD(n, 12) + 1, '世纪大道', '中山路', '解放路', '人民路', '建设路', '长江路',
                  '黄河路', '和平路', '文化路', '科技路', '滨江路', '梧桐街'), 1 + MOD(n * 13, 400), '号'),
       '华影社区',
       CASE MOD(n - 1, 4)
           WHEN 0 THEN ELT(MOD(n, 3) + 1, '浦东新区', '徐汇区', '静安区')
           WHEN 1 THEN ELT(MOD(n, 3) + 1, '西湖区', '滨江区', '拱墅区')
           WHEN 2 THEN ELT(MOD(n, 3) + 1, '玄武区', '秦淮区', '鼓楼区')
           ELSE ELT(MOD(n, 3) + 1, '天河区', '越秀区', '海珠区') END,
       600 + MOD(n - 1, 4) + 1,
       CASE MOD(n - 1, 4)
           WHEN 0 THEN CONCAT('200', LPAD(MOD(n * 53, 999), 3, '0'))
           WHEN 1 THEN CONCAT('310', LPAD(MOD(n * 53, 999), 3, '0'))
           WHEN 2 THEN CONCAT('210', LPAD(MOD(n * 53, 999), 3, '0'))
           ELSE CONCAT('510', LPAD(MOD(n * 53, 999), 3, '0')) END,
       CONCAT('139', LPAD(MOD(n * 265443, 99999999), 8, '0')),
       CASE MOD(n - 1, 4)
           WHEN 0 THEN ST_GeomFromText(CONCAT('POINT(', 121.4737 + MOD(n, 100) * 0.001, ' ', 31.2304 + MOD(n * 7, 100) * 0.001, ')'))
           WHEN 1 THEN ST_GeomFromText(CONCAT('POINT(', 120.1551 + MOD(n, 100) * 0.001, ' ', 30.2741 + MOD(n * 7, 100) * 0.001, ')'))
           WHEN 2 THEN ST_GeomFromText(CONCAT('POINT(', 118.7969 + MOD(n, 100) * 0.001, ' ', 32.0603 + MOD(n * 7, 100) * 0.001, ')'))
           ELSE ST_GeomFromText(CONCAT('POINT(', 113.2644 + MOD(n, 100) * 0.001, ' ', 23.1291 + MOD(n * 7, 100) * 0.001, ')')) END
FROM seq;

-- ---------- 3. 客户 240（中文姓名，30 姓 × 8 名） ----------
INSERT IGNORE INTO customer (customer_id, first_name, last_name, email, address_id, active, create_date)
WITH RECURSIVE seq AS (SELECT 1 AS n UNION ALL SELECT n + 1 FROM seq WHERE n < 240),
surnames AS (SELECT ROW_NUMBER() OVER () AS r, s FROM (
    VALUES ROW('王'), ROW('李'), ROW('张'), ROW('刘'), ROW('陈'), ROW('杨'), ROW('黄'), ROW('赵'),
           ROW('吴'), ROW('周'), ROW('徐'), ROW('孙'), ROW('马'), ROW('朱'), ROW('胡'), ROW('郭'),
           ROW('何'), ROW('林'), ROW('罗'), ROW('郑'), ROW('梁'), ROW('谢'), ROW('宋'), ROW('唐'),
           ROW('许'), ROW('韩'), ROW('冯'), ROW('邓'), ROW('曹'), ROW('彭')) AS v(s)),
given AS (SELECT ROW_NUMBER() OVER () AS r, g FROM (
    VALUES ROW('伟'), ROW('娜'), ROW('敏'), ROW('洋'), ROW('静'), ROW('磊'), ROW('军'), ROW('丽')) AS v(g))
SELECT 599 + n,
       g.g,
       s.s,
       CONCAT('kehu', 599 + n, '@huaying.com.cn'),
       605 + n,
       1,
       DATE_ADD('2025-05-01', INTERVAL MOD(n * 37, 560) DAY)
FROM seq
JOIN surnames s ON s.r = MOD(n - 1, 30) + 1
JOIN given g ON g.r = MOD(FLOOR((n - 1) / 30), 8) + 1;

-- ---------- 4. 影片 100（中文片名/简介，Mandarin 语言，2025-2026 发行） ----------
-- 注：film_text 镜像由 ins_film 触发器自动写入
INSERT IGNORE INTO film (film_id, title, description, release_year, language_id, original_language_id,
                         rental_duration, rental_rate, length, replacement_cost, rating, special_features)
SELECT 1000 + n,
       t,
       CONCAT('《', t, '》', ELT(MOD(n, 6) + 1,
           '：一部荡气回肠的剧情片，讲述平凡人在时代洪流中的坚守与抉择。',
           '：一部紧张刺激的动作片，正义与阴谋的正面交锋，拳拳到肉。',
           '：一部温馨治愈的喜剧片，笑中带泪的都市生活小品。',
           '：一部烧脑悬疑的推理片，迷雾重重，真相扑朔迷离。',
           '：一部震撼视效的科幻片，探索人类未来的无限可能。',
           '：一部温暖人心的家庭片，亲情是永恒的港湾。')),
       IF(n > 60, 2026, 2025),
       4,
       NULL,
       3 + MOD(n, 5),
       0.99 + MOD(n * 7, 5),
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
ROW(36,'极昼'), ROW(37,'半城烟雨'), ROW(38,'少年游'), ROW(39,'星落平原'), ROW(40,'沙海驼铃'),
ROW(41,'悬桥'), ROW(42,'春和景明'), ROW(43,'夜行者'), ROW(44,'稻城来信'), ROW(45,'竹马青梅'),
ROW(46,'长夜将尽'), ROW(47,'雾锁重楼'), ROW(48,'原乡人'), ROW(49,'追风逐日'), ROW(50,'深巷酒香'),
ROW(51,'苍穹之下'), ROW(52,'慢车向北'), ROW(53,'秋日私语'), ROW(54,'绝壁之上'), ROW(55,'城南花已开'),
ROW(56,'破阵子'), ROW(57,'微光城市'), ROW(58,'山海奇谭'), ROW(59,'蓝桥遗梦'), ROW(60,'青石巷'),
ROW(61,'逐光'), ROW(62,'猎风者'), ROW(63,'春雪'), ROW(64,'隔岸观火'), ROW(65,'荒野信标'),
ROW(66,'千帆过尽'), ROW(67,'沐光之城'), ROW(68,'逆风飞翔'), ROW(69,'断桥残雪'), ROW(70,'塞上秋'),
ROW(71,'暮色四合'), ROW(72,'剑出昆仑'), ROW(73,'静水流深'), ROW(74,'白夜归途'), ROW(75,'孤舟蓑笠'),
ROW(76,'赤子之心'), ROW(77,'山野拾光'), ROW(78,'灯火阑珊'), ROW(79,'逐鹿中原'), ROW(80,'大江奔流'),
ROW(81,'一蓑烟雨'), ROW(82,'风陵渡'), ROW(83,'剑指苍穹'), ROW(84,'人间烟火气'), ROW(85,'雨落长安'),
ROW(86,'极光之下'), ROW(87,'半生守望'), ROW(88,'少年行舟'), ROW(89,'沧海遗珠'), ROW(90,'雪落无声'),
ROW(91,'长亭外'), ROW(92,'古道西风'), ROW(93,'梦回大唐'), ROW(94,'星际归航'), ROW(95,'山河入梦'),
ROW(96,'夜幕低垂'), ROW(97,'追梦赤子心'), ROW(98,'大漠孤烟'), ROW(99,'春江花月'), ROW(100,'华影之光')
) AS v(n, t);

-- ---------- 5. 演员 60（中文姓名） ----------
INSERT IGNORE INTO actor (actor_id, first_name, last_name)
SELECT 200 + n, fn, ln FROM (VALUES
ROW(1,'明远','陈'), ROW(2,'婉清','苏'), ROW(3,'浩然','林'), ROW(4,'雨桐','周'), ROW(5,'凯文','郑'),
ROW(6,'雪莉','吴'), ROW(7,'志强','黄'), ROW(8,'梦洁','徐'), ROW(9,'立群','孙'), ROW(10,'晓芸','朱'),
ROW(11,'俊杰','胡'), ROW(12,'晨曦','高'), ROW(13,'紫萱','罗'), ROW(14,'永康','梁'), ROW(15,'佳音','宋'),
ROW(16,'志豪','唐'), ROW(17,'雅静','冯'), ROW(18,'建华','董'), ROW(19,'文轩','萧'), ROW(20,'思远','程'),
ROW(21,'若曦','沈'), ROW(22,'立诚','金'), ROW(23,'子萱','魏'), ROW(24,'云帆','蒋'), ROW(25,'沐晴','韩'),
ROW(26,'少华','秦'), ROW(27,'诺言','许'), ROW(28,'雨欣','田'), ROW(29,'星辰','夏'), ROW(30,'亦可','陆'),
ROW(31,'若溪','白'), ROW(32,'长歌','顾'), ROW(33,'新月','尹'), ROW(34,'清和','阮'), ROW(35,'之桃','邵'),
ROW(36,'思齐','苗'), ROW(37,'如玉','温'), ROW(38,'连山','祁'), ROW(39,'飞鸿','于'), ROW(40,'安邦','潘'),
ROW(41,'晓峰','范'), ROW(42,'子墨','章'), ROW(43,'安安','熊'), ROW(44,'秋雨','黎'), ROW(45,'正声','严'),
ROW(46,'文博','谭'), ROW(47,'黎黎','姜'), ROW(48,'文清','薛'), ROW(49,'景天','侯'), ROW(50,'静姝','邹'),
ROW(51,'远航','崔'), ROW(52,'泽宇','邱'), ROW(53,'雪晴','龚'), ROW(54,'立群','常'), ROW(55,'思源','武'),
ROW(56,'云州','霍'), ROW(57,'若初','游'), ROW(58,'梦瑶','阮'), ROW(59,'晚舟','江'), ROW(60,'望舒','柯')
) AS v(n, fn, ln);

-- ---------- 6. film_actor 600（每部新片 4 名新演员 + 2 名老演员） ----------
INSERT IGNORE INTO film_actor (actor_id, film_id)
WITH RECURSIVE seq AS (SELECT 1 AS n UNION ALL SELECT n + 1 FROM seq WHERE n < 400)
SELECT 200 + MOD(n - 1, 60) + 1, 1000 + FLOOR((n - 1) / 4) + 1
FROM seq;

INSERT IGNORE INTO film_actor (actor_id, film_id)
WITH RECURSIVE seq AS (SELECT 1 AS n UNION ALL SELECT n + 1 FROM seq WHERE n < 200)
SELECT MOD(n - 1, 200) + 1, 1000 + FLOOR((n - 1) / 2) + 1
FROM seq;

-- ---------- 7. film_category 150（每部新片 1-2 个分类） ----------
INSERT IGNORE INTO film_category (film_id, category_id)
WITH RECURSIVE seq AS (SELECT 1 AS n UNION ALL SELECT n + 1 FROM seq WHERE n < 150)
SELECT 1000 + MOD(n - 1, 100) + 1, MOD(n - 1, 16) + 1
FROM seq;

-- ---------- 8. 库存 400（每部新片 4 份拷贝） ----------
INSERT IGNORE INTO inventory (inventory_id, film_id)
WITH RECURSIVE seq AS (SELECT 1 AS n UNION ALL SELECT n + 1 FROM seq WHERE n < 400)
SELECT 4581 + n, 1000 + FLOOR((n - 1) / 4) + 1
FROM seq;

-- ---------- 9. 租赁 15,600（2025-12-01 ~ 2026-12-14，4 销售部均匀分布） ----------
-- 两步法：
--   1) 确定性插入（日期=互素模运算+秒级偏移 → 每行日期唯一，唯一键零碰撞）
--   2) UPDATE 施加随机方差（UPDATE 中 RAND() 逐行求值且直接引用本行列，
--      规避 INSERT..CTE 被合并展开后 RAND() 表达式重复求值导致
--      "归还条件日期 ≠ 实际写入日期"的脏数据）
INSERT IGNORE INTO rental (rental_id, rental_date, inventory_id, customer_id, return_date, user_id, dept_id)
WITH RECURSIVE seq AS (SELECT 1 AS n UNION ALL SELECT n + 1 FROM seq WHERE n < 15600)
SELECT 16049 + n,
       DATE_ADD(DATE_ADD('2025-12-01 09:00:00', INTERVAL MOD(n * 265443, 379) DAY),
                INTERVAL MOD(n, 86400) SECOND),
       4582 + MOD(n * 40503, 400),
       600 + MOD(n * 29149, 240),
       NULL,
       CASE MOD(n, 4) WHEN 1 THEN 20 WHEN 2 THEN 21 WHEN 3 THEN 22 ELSE 23 END,
       CASE MOD(n, 4) WHEN 1 THEN 211 WHEN 2 THEN 221 WHEN 3 THEN 231 ELSE 311 END
FROM seq;

-- 随机化客户/库存（真实方差；rental_date 每行唯一 → 唯一键不可能碰撞）
UPDATE rental SET
  inventory_id = 4582 + FLOOR(RAND() * 400),
  customer_id  = 600 + FLOOR(RAND() * 240)
WHERE rental_id > 16049;

-- 归还日：2026-11-01 起的租赁约 1/4 未归还，其余 +1~3 天（基于本行 rental_date，归还日恒晚于租赁日）
UPDATE rental SET return_date =
  CASE WHEN rental_date >= '2026-11-01' AND RAND() < 0.25 THEN NULL
       ELSE DATE_ADD(rental_date, INTERVAL (FLOOR(RAND() * 3) + 1) DAY) END
WHERE rental_id > 16049;

-- 业务语义修正：同一拷贝同时只能被租一次，重复在租的旧单补归还日（保留每拷贝最新一条在租）
UPDATE rental r JOIN (
  SELECT inventory_id, MAX(rental_id) AS keep_id FROM rental
  WHERE return_date IS NULL AND rental_id > 16049 GROUP BY inventory_id
) k ON r.inventory_id = k.inventory_id
SET r.return_date = DATE_ADD(r.rental_date, INTERVAL (FLOOR(RAND() * 3) + 1) DAY)
WHERE r.return_date IS NULL AND r.rental_id > 16049 AND r.rental_id <> k.keep_id;

-- C4 热度加权（D3 确认）：40% 租赁重定向到前 20 部热片（inventory 4582~4661），
-- 打破均匀分布，让热映排行/分类/价格带出现真实分化；rental_date 每行唯一，唯一键不会碰撞
UPDATE rental SET inventory_id = 4582 + FLOOR(RAND() * 80)
WHERE rental_id > 16049 AND RAND() < 0.4;

-- 重定向后再次保证"同一拷贝一条在租"
UPDATE rental r JOIN (
  SELECT inventory_id, MAX(rental_id) AS keep_id FROM rental
  WHERE return_date IS NULL AND rental_id > 16049 GROUP BY inventory_id
) k ON r.inventory_id = k.inventory_id
SET r.return_date = DATE_ADD(r.rental_date, INTERVAL (FLOOR(RAND() * 3) + 1) DAY)
WHERE r.return_date IS NULL AND r.rental_id > 16049 AND r.rental_id <> k.keep_id;

-- 重定向后支付金额与新影片费率对齐
UPDATE payment p JOIN rental r ON p.rental_id = r.rental_id
JOIN inventory i ON r.inventory_id = i.inventory_id JOIN film f ON i.film_id = f.film_id
SET p.amount = f.rental_rate
WHERE r.rental_id > 16049;

-- ---------- 10. 支付 15,600（与租赁 1:1，金额=影片租赁费率，payment_id = rental_id + 32000） ----------
INSERT IGNORE INTO payment (payment_id, customer_id, user_id, rental_id, amount, payment_date, dept_id)
SELECT r.rental_id + 32000,
       r.customer_id,
       r.user_id,
       r.rental_id,
       (SELECT f.rental_rate FROM inventory i JOIN film f ON i.film_id = f.film_id WHERE i.inventory_id = r.inventory_id),
       DATE_ADD(r.rental_date, INTERVAL MOD((r.rental_id + 32000) * 97, 300) MINUTE),
       r.dept_id
FROM rental r
WHERE r.rental_id > 16049;

-- ---------- 11. 重建日期触发器（与摘除前定义完全一致） ----------
CREATE TRIGGER customer_create_date BEFORE INSERT ON customer FOR EACH ROW SET NEW.create_date = NOW();
CREATE TRIGGER payment_date BEFORE INSERT ON payment FOR EACH ROW SET NEW.payment_date = NOW();
CREATE TRIGGER rental_date BEFORE INSERT ON rental FOR EACH ROW SET NEW.rental_date = NOW();

-- ---------- 12. 校验 ----------
SELECT 'city' AS t, COUNT(*) AS n FROM city WHERE city_id >= 601
UNION ALL SELECT 'address', COUNT(*) FROM address WHERE address_id > 605
UNION ALL SELECT 'customer', COUNT(*) FROM customer WHERE customer_id > 599
UNION ALL SELECT 'film', COUNT(*) FROM film WHERE film_id > 1000
UNION ALL SELECT 'film_text', COUNT(*) FROM film_text WHERE film_id > 1000
UNION ALL SELECT 'actor', COUNT(*) FROM actor WHERE actor_id > 200
UNION ALL SELECT 'film_actor', COUNT(*) FROM film_actor WHERE film_id > 1000
UNION ALL SELECT 'film_category', COUNT(*) FROM film_category WHERE film_id > 1000
UNION ALL SELECT 'inventory', COUNT(*) FROM inventory WHERE inventory_id > 4581
UNION ALL SELECT 'rental', COUNT(*) FROM rental WHERE rental_id > 16049
UNION ALL SELECT 'payment', COUNT(*) FROM payment WHERE payment_id > 16049
UNION ALL SELECT 'active_rental', COUNT(*) FROM rental WHERE return_date IS NULL;

SELECT DATE_FORMAT(payment_date, '%Y-%m') AS m, COUNT(*) AS cnt, ROUND(SUM(amount), 2) AS rev
FROM payment WHERE payment_date >= '2025-12-01'
GROUP BY DATE_FORMAT(payment_date, '%Y-%m') ORDER BY m;
