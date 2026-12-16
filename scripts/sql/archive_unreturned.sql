-- 分支3 F2: 历史未归还归档（2026-12-16）
-- 背景：183 条 return_date IS NULL 全部落在 2005-05~2006-02 数据断点
--       （182 条在 2006-02，1 条在 2005-08），不是真实在租业务，
--       按 NOW() 计算会显示"超期 7607 天"，严重失真。
-- 做法：按数据快照日 2006-02-14 归档（非业务归还），先备份可回滚。
USE checkdata_agent;

-- 1. 备份（可回滚）
CREATE TABLE IF NOT EXISTS rental_bak_20261216 AS
SELECT * FROM rental WHERE return_date IS NULL;

-- 2. 归档：数据截止日 2006-02-14 23:59:59
UPDATE rental SET return_date = '2006-02-14 23:59:59' WHERE return_date IS NULL;

-- 3. 校验：应显示 0 条未归还
SELECT COUNT(*) AS remaining_unreturned FROM rental WHERE return_date IS NULL;
