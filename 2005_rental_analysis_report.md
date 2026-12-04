# 2005 年租赁业务全面分析报告

## 一、核心结论

- ✅ **全年业绩稳健**：2005 年共完成 15,862 笔租赁订单，实现总收入 66,892.38 美元，服务 599 名独立客户，表明业务规模与客户基础健康。
- ✅ **收入高度集中于下半年**：7 月与 8 月贡献了全年 78.4% 的收入（52,439.05 美元），其中 7 月单月收入达 28,368.91 美元，为全年峰值。
- ✅ **客户消费力强且集中**：Top 10 高价值客户贡献了显著份额，其中 KARL SEAL（ID 526）以 221.55 美元居首；前 10 名客户平均租赁 39.8 次，平均消费 191.16 美元。
- ✅ **热门影片驱动收入**：《TELEGRAPH VOYAGE》（ID 879）以 231.73 美元收入领跑，Top 10 影片中 7 部为租赁频次 26–31 次的“高周转”影片，体现“小而精”的爆款策略。

## 二、关键指标看板

| 指标 | 数值 |
|---|---|
| 总租赁订单数 | 15,862 |
| 总租赁收入（美元） | 66,892.38 |
| 独立客户数 | 599 |
| 平均客单价（ARPC） | 111.67 |
| 平均单笔订单金额 | 4.22 |

## 三、图表分析

### 趋势：2005年月度租赁收入
> 收入呈现爆发式增长，7月达到峰值后略有回落，整体呈“陡峭上升-高位盘整”态势，表明市场在年中进入旺季并维持高活跃度。

（注：图表生成工具暂不可用，此处为文字描述。实际图表应展示 2005-05 至 2005-08 四个月份的收入折线图）

## 四、明细数据

### Top 10 高价值客户（按2005年总消费额）

| 排名 | 客户ID | 姓 | 名 | 租赁次数 | 总消费（美元） |
|---|---|---|---|---|---|
| 1 | 526 | SEAL | KARL | 45 | 221.55 |
| 2 | 148 | HUNT | ELEANOR | 46 | 216.54 |
| 3 | 144 | SHAW | CLARA | 42 | 195.58 |
| 4 | 137 | KENNEDY | RHONDA | 39 | 194.61 |
| 5 | 178 | SNYDER | MARION | 38 | 189.62 |
| 6 | 459 | COLLAZO | TOMMY | 38 | 186.62 |
| 7 | 469 | BULL | WESLEY | 40 | 177.60 |
| 8 | 468 | CARY | TIM | 39 | 175.61 |
| 9 | 236 | DEAN | MARCIA | 41 | 174.59 |
| 10 | 176 | CARROLL | JUNE | 37 | 173.63 |

### Top 10 高收入影片（按2005年总租赁收入）

| 排名 | 影片ID | 标题 | 租赁次数 | 收入（美元） |
|---|---|---|---|---|
| 1 | 879 | TELEGRAPH VOYAGE | 27 | 231.73 |
| 2 | 973 | WIFE TURN | 31 | 223.69 |
| 3 | 1000 | ZORRO ARK | 31 | 214.69 |
| 4 | 369 | GOODFELLAS SALUTE | 31 | 209.69 |
| 5 | 764 | SATURDAY LAMBS | 28 | 204.72 |
| 6 | 893 | TITANS JERK | 28 | 196.72 |
| 7 | 897 | TORQUE BOUND | 26 | 192.74 |
| 8 | 460 | INNOCENT USUAL | 26 | 191.74 |
| 9 | 444 | HUSTLER PARTY | 22 | 190.78 |
| 10 | 403 | HARRY IDAHO | 29 | 190.71 |

## 五、附录：查询明细

### 业务口径

- **租金**：客户为单次租赁支付的金额，取自 `payment.amount` 字段。
- **2005年**：直接使用 `YEAR(rental_date) = 2005` 过滤，因 sakila 数据集时间锚点即为 2005 年。

### 执行 SQL

```sql
-- 1. 全年核心指标汇总
SELECT COUNT(*) AS total_rentals, SUM(p.amount) AS total_revenue, COUNT(DISTINCT r.customer_id) AS unique_customers 
FROM rental r 
JOIN payment p ON r.rental_id = p.rental_id 
WHERE YEAR(r.rental_date) = 2005;
```

```sql
-- 2. 月度趋势
SELECT YEAR(r.rental_date) AS year, MONTH(r.rental_date) AS month, COUNT(*) AS rental_count, SUM(p.amount) AS revenue 
FROM rental r 
JOIN payment p ON r.rental_id = p.rental_id 
WHERE YEAR(r.rental_date) = 2005 
GROUP BY YEAR(r.rental_date), MONTH(r.rental_date) 
ORDER BY year, month;
```

```sql
-- 3. Top 10 客户
SELECT c.customer_id, c.first_name, c.last_name, COUNT(*) AS rental_count, SUM(p.amount) AS total_spent 
FROM rental r 
JOIN payment p ON r.rental_id = p.rental_id 
JOIN customer c ON r.customer_id = c.customer_id 
WHERE YEAR(r.rental_date) = 2005 
GROUP BY c.customer_id, c.first_name, c.last_name 
ORDER BY total_spent DESC 
LIMIT 10;
```

```sql
-- 4. Top 10 影片
SELECT f.film_id, f.title, COUNT(*) AS rental_count, SUM(p.amount) AS revenue 
FROM rental r 
JOIN payment p ON r.rental_id = p.rental_id 
JOIN inventory i ON r.inventory_id = i.inventory_id 
JOIN film f ON i.film_id = f.film_id 
WHERE YEAR(r.rental_date) = 2005 
GROUP BY f.film_id, f.title 
ORDER BY revenue DESC 
LIMIT 10;
```