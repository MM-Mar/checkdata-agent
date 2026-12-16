# 业务数据管理台优化计划（基于真实数据库盘点）

> 盘点日期：2026-12-16
> 目标：以数据库真实业务数据为依据，修复数据管理台（/data 模块：数据看板 + 数据管理）的功能缺失、数据失真与体验问题，全程按分支开发、主干合并推进。

---

## 一、基线

| 项 | 值 |
|----|-----|
| 代码基线 | `main @ 3adac56`（merge: proto P2设计细节修复） |
| 数据库 | MySQL 8.0.34 @ 127.0.0.1:3306 / checkdata_agent |
| 模块 | `TableQueryController` / `TableQueryService` / `static/data.html` / `static/js/data.js` |
| 工作区注意 | `proto_permission.html` 有未提交改动（单文件原型，不参与本次分支）；`PROTO_PLAN.md` 未跟踪 |

---

## 二、真实业务盘点（本次优化的数据依据）

### 2.1 业务口径

DVD 租赁业务（sakila）：影片 → 库存 → 租赁 → 支付。数据管理台承担三类业务：**经营看板**（营收/租赁/客户）、**明细管理**（16 表 CRUD）、**权限分层**（5 角色 × 数据范围）。

### 2.2 表行数（2026-12-16 真实查询）

| 表 | 行数 | 表 | 行数 |
|----|------|----|------|
| actor 演员 | 200 | film_category 影片-分类 | 1,000 |
| **address 地址** | **0** | film_text 影片文本 | 1,000 |
| category 分类 | 16 | inventory 库存 | 4,581 |
| city 城市 | 600 | language 语言 | 6 |
| country 国家 | 109 | payment 支付 | 16,044 |
| customer 客户 | 599 | rental 租赁 | 16,044 |
| film 影片 | 1,000 | **store 门店** | **表不存在** |
| film_actor 影片-演员 | 5,462 | **staff 员工** | **表不存在** |

### 2.3 组织与权限（真实）

- 部门：31 个，3 层（集团 100 → 大区/总部 → 分公司/中心 → 部门）；用户 18 人；角色 5 个（admin/manager/analyst/employee/market_staff）。
- `sys_data_table_permission`：admin 15 表可查+可导；analyst/employee/manager 各 15 表可查、不可导；**market_staff 0 行（空权限）**。

### 2.4 业务数据分布（真实）

payment/rental 各 16,044 行，全部落在 4 个销售部：

| 部门 | 笔数 | 营收 |
|------|------|------|
| 上海销售部 (211) | 3,993 | $16,625.07 |
| 杭州销售部 (221) | 3,988 | $16,837.12 |
| 南京销售部 (231) | 4,072 | $17,116.28 |
| 广州销售部 (311) | 3,991 | $16,828.09 |
| **合计** | **16,044** | **$67,406.56** |

- 华东大区 (201 及子)：12,053 笔 / $50,578.47；华南大区 (301 及子)：3,991 笔 / $16,828.09。
- customer 活跃 584 / 停用 15；183 条租赁未归还（182 条集中在 2006-02，1 条在 2005-08）。

### 2.5 数据时点（核心痛点依据）

- 全部支付/租赁落在 **2005-05-24 ~ 2006-02-14**，距今天（2026-12-16）约 20 年。
- 月度分布：2005-05（1,156 笔/$4,823.44）、2005-06（2,311/$9,629.89）、2005-07（6,709/$28,368.91）、2005-08（5,686/$24,070.14）、2006-02（182/$514.18）。
- 按 `NOW()` 计算，183 条未归还全部显示 **超期 7,607 天**；看板"近 30 天租赁趋势"实际渲染的是 2005-05~2006-02 这 5 个月。

### 2.6 数据完整性与审计现状（真实）

- `customer.address_id ∈ [5,605]`（599 个不同值），但 **address 表 0 行 → 599/599 客户地址全部孤儿**，"客户"表业务视图的"所在城市"列恒为空。
- rental→inventory→film、film_actor、film_category 引用完整（0 孤儿）。
- `sys_audit_log` 共 295 条：auth.login 263 + auth.logout 31 + user.update 1 —— **数据管理台 CRUD / 导入导出审计 0 条**。

---

## 三、痛点清单

| 编号 | 级别 | 痛点 | 真实证据 |
|------|------|------|---------|
| D1 | P0 | market_staff 权限为空，市场专员打开数据管理台左侧表列表为空 | 权限表 market_staff 0 行；原型计划中市场角色应有 payment 金额可见（选品定价） |
| D2 | P0 | store 表在 `ALLOWED_TABLES` 白名单但数据库中不存在 → 侧边栏"门店 0 条 0 列"空壳，点击报错 | information_schema 无 store；白名单含 store |
| D3 | P0 | staff 表死配置（LABELS/敏感列配置齐全，但表不存在且不在白名单） | information_schema 无 staff |
| D4 | P0 | 数据管理台 CRUD/导入导出完全无审计痕迹 | 审计表 295 条中数据管理台 0 条；TableQueryController 无 @AuditLog |
| D5 | P0 | "高消费客户 TOP 5"指标错位：后端按租赁次数排序、前端当美元金额展示 | 真实 TOP1 KARL SEAL 消费 $221.55（45 次），面板显示 `$ 45` |
| E1 | P1 | employee 对 12 张主数据表 can_query=1，但 SELF 数据权限拦截为 `1=0`，点进去恒 0 行 | BusinessMasterDataPermissionRule SELF→1=0；权限表 employee 15 表可查 |
| E2 | P1 | 侧边栏行数显示全量（如 customer 599），与实际可见行数不一致 | rowCountCache 全量 COUNT，未按 scope |
| E3 | P1 | 员工看板与权限脱节：employee 的 customers/films/inventory 指标恒 0 | overview 查询被 SELF 拦截 1=0 |
| E4 | P1 | payment.dept_id 默认值 1 悬空（sys_dept 从 100 起），漏填即产生孤儿数据 | DESC payment：dept_id DEFAULT 1 |
| E5 | P1 | 死配置：customer.store_id、payment.staff_id 在列配置里但库中无此列 | DESC customer/payment 无这两列 |
| E6 | P1 | 非管理员在 payment/rental 关键字搜索静默失效（无字符串列可 LIKE，搜索框无效果） | payment/rental 原始列无字符串类型；enrich 列未参与 SQL 过滤 |
| F1 | P1 | address 表被清空，599 个客户地址全部孤儿，客户"所在城市"列恒空 | address 0 行；customer 599/599 孤儿 |
| F2 | P1 | 数据冻结 20 年：未归还 183 条全部"超期 7,607 天"、"在租中 183"、"近 30 天趋势"显示 2005 年月度 | 数据期 2005-05~2006-02；NOW()=2026-12 |
| F3 | P1 | 看板时间维度与数据脱节：趋势图月份标签无年份（slice(5) 显示"05-08"）、标题"近 30 天"名不副实 | data.js formatShortDate 截断年份 |
| G1 | P2 | 删除被关联引用的行（customer/film）直接报数据库原生错误，体验差且泄露结构信息 | deleteRow 无外键异常处理 |
| G2 | P2 | 新增/编辑表单 dept_id/user_id 纯文本输入，无合法性校验、无下拉 | data.html 全字段用 input 渲染 |
| G3 | P2 | 导入失败无行级明细（errors 返回了但前端不展示，CSV 导入只记日志） | importExcel 返回 errors 数组；data.js 只 toast 汇总 |
| G4 | P2 | trend30d 返回 revenue 前端未用；高消费客户与趋势图未展示金额 | 后端返回 revenue；前端仅渲染 rentals |
| G5 | P2 | 表列表 15 张平铺，无分组/搜索 | data.js tables 直接渲染 |

---

## 四、分支 1：`feature/data-admin-P0-real-fixes`（P0 功能缺失）

### D1 · market_staff 权限补齐 + payment 金额放行

| 项 | 内容 |
|----|------|
| 问题 | market_staff 在 `sys_data_table_permission` 0 行 → 市场专员（用户 33/42）登录后表列表为空，无法做选品定价。 |
| 改什么 | 1) 执行 SQL 授予 6 张表查询权：`INSERT INTO sys_data_table_permission (role_code, table_name, can_query, can_export) VALUES ('market_staff','film',1,0), ('market_staff','category',1,0), ('market_staff','film_category',1,0), ('market_staff','inventory',1,0), ('market_staff','payment',1,0), ('market_staff','rental',1,0);`<br>2) `TableQueryService.maskRowsIfNeeded()` 增加 market_staff 放行：`payment.amount` 对 market_staff 不脱敏（选品定价需要真实金额，对应 proto P2-9 规则正式入库落地）。 |
| 交付标准 | 市场专员登录：侧边栏 6 张表；payment 明细 amount 显示 $4.99 类真实金额；其余敏感字段照常脱敏；无导出按钮。 |

### D2 · store 空壳表治理

| 项 | 内容 |
|----|------|
| 问题 | store 在白名单/标签/权限规则/权限表里，但数据库无此表 → 侧边栏"门店 0 条 0 列"，点击查询报错。 |
| 改什么 | 1) `TableQueryService.ALLOWED_TABLES` 移除 store；`TABLE_LABELS` 移除 store。<br>2) `BusinessMasterDataPermissionRule.TABLES` 移除 store。<br>3) 执行 SQL：`DELETE FROM sys_data_table_permission WHERE table_name='store';`<br>4) 门店维度由 sys_dept 表达（31 部门树已覆盖大区/分公司/销售部），在 data.html 侧边栏顶部加注释说明。 |
| 交付标准 | 侧边栏无"门店"；admin 显示 14 张表且全部可正常打开。 |

### D3 · staff 死配置清理

| 项 | 内容 |
|----|------|
| 问题 | staff 在 TABLE_LABELS/COLUMN_LABELS/SENSITIVE_COLUMNS 配置齐全，但表不存在且不在白名单，属于死代码。 |
| 改什么 | 删除 `TableQueryService` 中 staff 的 TABLE_LABELS、COLUMN_LABELS、SENSITIVE_COLUMNS 三处条目；员工主数据以 sys_user（18 人）为准，数据管理台不管理员工表。 |
| 交付标准 | 编译通过；grep 无 staff 残留配置；行为无变化。 |

### D4 · 数据管理台审计接入

| 项 | 内容 |
|----|------|
| 问题 | 审计表 295 条全是 auth/login+logout（294）和 user update（1），数据管理台增删改、导入导出无任何痕迹。 |
| 改什么 | `TableQueryController` 7 个写/导接口加注解（切面已支持任意返回类型）：<br>`insertRow` → `@AuditLog(module="data", action="insert")`<br>`updateRow` → `@AuditLog(module="data", action="update")`<br>`deleteRow` → `@AuditLog(module="data", action="delete")`<br>`exportCsv/exportExcel` → `action="export"`<br>`importCsv/importExcel` → `action="import"` |
| 交付标准 | admin 在管理台执行一次新增/编辑/删除/导出，`sys_audit_log` 出现 4 条 module=data 记录，含操作人、IP、耗时、成败。 |

### D5 · 高消费客户 TOP 5 修复

| 项 | 内容 |
|----|------|
| 问题 | `getOverview()` topCustomersSql 按租赁次数 `COUNT(r.rental_id)` 排序并返回 rentals；前端把 total_spent 兜底成 rentals 后用 `$` 格式化 → "高消费客户"实际显示租赁次数（KARL SEAL 显示 `$ 45`，真实消费 $221.55）。 |
| 改什么 | topCustomersSql 改为按 `SUM(p.amount)` 排序：`SELECT c.first_name, c.last_name, SUM(p.amount) AS total_spent, COUNT(r.rental_id) AS rentals FROM customer c JOIN rental r ON ... JOIN payment p ON p.rental_id=r.rental_id GROUP BY c.customer_id ORDER BY total_spent DESC LIMIT 5`；返回 `total_spent` 与 `rentals` 两个字段；前端已兼容 total_spent 优先。 |
| 交付标准 | 面板显示 KARL SEAL $221.55、ELEANOR HUNT $216.54、CLARA SHAW $195.58（与真实查询一致）。 |

**分支 1 Commit 信息**：
```
fix(data-admin-P0): 真实业务修复 - market_staff补6表权限+payment.amount放行 / store空壳从白名单移除 / staff死配置清理 / CRUD+导入导出接入审计 / 高消费客户按真实消费金额排序
```

---

## 五、分支 2：`feature/data-admin-P1-scope-consistency`（P1 权限一致性）

### E1 · employee 主数据表权限与数据拦截语义统一

| 项 | 内容 |
|----|------|
| 问题 | employee 权限表 15 表 can_query=1，但 12 张主数据表被 SELF 拦截为 1=0，点进去永远 0 行，侧边栏却显示"599 条"，权限配置与真实能力矛盾。 |
| 改什么 | 执行 SQL：`UPDATE sys_data_table_permission SET can_query=0 WHERE role_code='employee' AND table_name IN ('actor','address','category','city','country','film','film_actor','film_category','film_text','inventory','language');`（保留 payment/rental 可查，SELF 过滤生效） |
| 交付标准 | employee 登录侧边栏只显示 payment/rental 两张表，点开能看到自己经手的行；不再出现"客户 599 条 → 点开 0 行"。 |

### E2 · 侧边栏行数按数据范围计算

| 项 | 内容 |
|----|------|
| 问题 | `rowCountCache` 全量 COUNT，employee 侧边栏 payment 显示 16,044，实际可见 3,993，数字不一致。 |
| 改什么 | `listTables()` 的 rows 字段：admin 用全量缓存；非 admin 用 `rewriteWithScope("SELECT COUNT(*) FROM t")` 实时计算；前端 sub 文案改"可见 N 条 / 全量 M 条"。 |
| 交付标准 | employee 侧边栏 payment 显示"可见 3,993 条"；manager(华东) 显示"可见 12,053 条"；admin 显示全量。 |

### E3 · 分角色看板（员工/经理看板与权限对齐）

| 项 | 内容 |
|----|------|
| 问题 | employee 的 customers/films/inventory 指标被 1=0 拦成 0，看板大屏对员工毫无意义。 |
| 改什么 | `getOverview()` 按角色出指标：employee 返回个人卡（我的租赁 3,993 / 我的营收 $16,625.07 / 在租中 / 本月目标），隐藏客户/影片/库存卡；manager/analyst 按 dept scope 渲染（rewriteWithScope 已保证）；admin 保持全量。前端 `data.js` metricCards 按 role 分组渲染。 |
| 交付标准 | employee 看板 4 张个人卡，数字与 SQL 直查一致（3993/$16,625.07）；manager(华东) 看板 12,053/$50,578.47；无 0 值卡。 |

### E4 · dept_id 默认值治理 + 写入校验

| 项 | 内容 |
|----|------|
| 问题 | payment.dept_id DEFAULT 1（sys_dept 从 100 起），导入/新增漏填即产生孤儿数据，任何 DEPT 范围用户都看不到。 |
| 改什么 | 1) 执行 SQL：`ALTER TABLE payment MODIFY dept_id BIGINT NOT NULL COMMENT '所属部门'; ALTER TABLE rental MODIFY dept_id BIGINT NOT NULL COMMENT '所属部门';`（去 DEFAULT 1）<br>2) `insertRow/updateRow/importCsv/importExcel` 对 payment/rental 增加 `validateScopeColumns()`：dept_id 必须存在于 sys_dept、user_id 必须存在于 sys_user，否则拒绝并提示。 |
| 交付标准 | 导入/新增 payment 漏 dept_id 时收到明确报错；库中不再产生 dept_id 悬空数据。 |

### E5 · 死配置清理

| 项 | 内容 |
|----|------|
| 问题 | COLUMN_LABELS/BUSINESS_VIEW_FIELDS 配置了 customer.store_id、payment.staff_id，但库中无此列（schema 从元数据读取，配置永不生效）。 |
| 改什么 | 删除 `TableQueryService` 中 customer.store_id、payment.staff_id 两条列配置；customer 业务视图字段改为 address_id（真实存在）。 |
| 交付标准 | 列配置与 `DESC` 结果一一对应，无库中不存在的列名。 |

### E6 · 非管理员关键字搜索修复

| 项 | 内容 |
|----|------|
| 问题 | payment/rental 原始列无字符串类型，`filterKeywordColsForRole` 只扫 schema 原始列 → 非管理员在 payment/rental 搜索关键字静默失效（返回全量）。 |
| 改什么 | `pageQuery()` 对 enrich 列（customer_name/film_title）支持搜索：关键字命中 enrich 字段时，改用子查询条件（`customer_id IN (SELECT customer_id FROM customer WHERE CONCAT(first_name,' ',last_name) LIKE ?)` / `inventory_id IN (SELECT ... film.title LIKE ?)`）注入 SQL；total 同步过滤。 |
| 交付标准 | 非管理员在 payment 表搜"SEAL"能命中 KARL SEAL 的行；空关键字行为不变。 |

**分支 2 Commit 信息**：
```
fix(data-admin-P1-scope): 权限与业务一致 - employee主数据表can_query归零 / 侧边栏行数按scope计算 / 分角色看板 / dept_id默认值治理+写入校验 / customer.store_id+payment.staff_id死配置清理 / payment+rental关键字搜索enrich列支持
```

---

## 六、分支 3：`feature/data-admin-P1-data-governance`（P1 数据治理）

### F1 · address 空表恢复（599 孤儿客户）

| 项 | 内容 |
|----|------|
| 问题 | address 0 行，customer 599/599 引用悬空（address_id ∈ [5,605]），客户"所在城市"列恒空、地址表在管理台是空壳。 |
| 改什么 | 新增 `scripts/sql/restore_address.sql`：按 sakila 标准恢复 address 1~605 行（覆盖 customer 引用的 [5,605] 区间），address2/district/postal_code/phone 与标准集一致；city_id 关联已有 city（600 行）表。执行后 `enrichCustomer` 的城市链路自动恢复。 |
| 交付标准 | address 表 605 行；customer 孤儿数 0；管理台客户表"所在城市"列显示真实城市；地址表可正常浏览。 |

### F2 · 历史未归还归档 + 数据快照基准

| 项 | 内容 |
|----|------|
| 问题 | 183 条未归还（182 条在 2006-02，数据断点而非真实在租），按 NOW() 全部显示"超期 7,607 天"，在租中 183 严重失真。 |
| 改什么 | 1) 新增 `scripts/sql/archive_unreturned.sql`：先备份 `CREATE TABLE rental_bak_20261216 AS SELECT * FROM rental WHERE return_date IS NULL;`，再把这 183 条 `return_date` 补为 `2006-02-14 23:59:59`（数据截止日归档，注释说明非业务归还）。<br>2) `application.yml` 新增 `data-admin.snapshot-date: 2006-02-14`；`enrichRental()` 超期计算基准从 `LocalDateTime.now()` 改为快照日。 |
| 交付标准 | 在租中归 0；不再出现"超期 7,607 天"；对 2005-08 那 1 条历史超期（截至快照）状态正确；归档可回滚（备份表存在）。 |

### F3 · 看板时间维度真实化

| 项 | 内容 |
|----|------|
| 问题 | "近 30 天租赁趋势"实际渲染 2005-05~2006-02 的 5 个月；X 轴标签 slice(5) 丢年份（"05-08"）；标题误导。 |
| 改什么 | 1) 后端 trend30d 改名为 trendMonthly，返回 `periodStart/periodEnd`（数据期起止）；<br>2) 前端标题改"租赁月度趋势（数据期 2005-05 ~ 2006-02，截至快照 2006-02-14）"，X 轴显示完整"2005-05"；<br>3) 指标卡"在租中"加口径说明"截至数据快照日"。 |
| 交付标准 | 看板所有时间表述与真实数据期一致，无"近 30 天"字样；图表 5 根柱标签带年份。 |

**分支 3 Commit 信息**：
```
fix(data-admin-P1-governance): 数据治理 - address恢复605行修复599孤儿客户 / 183条历史未归还按快照日归档+超期计算基准改快照 / 看板时间维度真实化(数据期标注+年份标签)
```

---

## 七、分支 4（可选，需业务确认）：`feature/data-admin-data-refresh`

| 项 | 内容 |
|----|------|
| 背景 | F1~F3 修复后看板与数据一致，但"在租中恒 0、无近月趋势"——数据没有"现在"。若要让管理台真正活起来，需补种近 12 个月业务数据。 |
| R1 | 新增 `scripts/sql/seed_2025_2026.sql`：生成 2025-12-01 ~ 2026-12-14 业务数据——4 个销售部每月各 ~300 笔租赁+支付（约 15,000 笔）、新增 2025-2026 发行影片 100 部 + 库存补货 400、新客户 240 人（复用恢复后的 address 表新行 700+）；保留 2005-2006 数据作历史。 |
| R2 | 补种后 snapshot-date 机制自然失效（NOW() 与数据同步），看板"近 12 个月趋势/在租中/超期"全部为真实运营数。 |
| R3 | 只增不删，不触碰历史数据；脚本幂等（按日期区间判断已存在则跳过）。 |
| 交付标准 | 看板出现 2025-12~2026-12 月度趋势；在租中/超期为真实值；历史 2005-2006 数据仍可查询。 |

**分支 4 Commit 信息**：
```
feat(data-admin-refresh): 近12个月业务数据补种(2025-12~2026-12) - 4销售部租赁支付/新影片新库存/新客户, 幂等可重跑, 保留历史
```

---

## 八、分支 5：`feature/data-admin-P2-polish`（P2 体验打磨）

### G1 · 删除被引用行的友好提示

| 项 | 内容 |
|----|------|
| 改什么 | `deleteRow()` 捕获 `DataIntegrityViolationException`，返回友好提示："该记录存在关联数据（租赁/支付/库存引用），请先处理关联记录后再删除"，不再透传数据库原生错误。 |
| 交付标准 | admin 删除有租赁记录的 customer 收到上述提示而非 SQL 报错。 |

### G2 · dept_id/user_id 下拉选择

| 项 | 内容 |
|----|------|
| 改什么 | `TableQueryController` 新增 `GET /data/refs/scope`（仅 admin）：返回 sys_dept 树 + sys_user 列表；`data.html` 编辑弹窗对 dept_id/user_id 列渲染为 `<select>`（显示"上海销售部 (211)"式名称）。 |
| 交付标准 | 编辑 payment 时 dept_id 是部门下拉、user_id 是用户下拉，提交值必为真实存在的主键。 |

### G3 · 导入失败行级明细

| 项 | 内容 |
|----|------|
| 改什么 | `importExcel` 的 errors 数组改为逐行错误（行号+原因，上限 50 条）；`importCsv` 同样收集行级错误并返回；前端 toast 显示"成功 N / 失败 M"，失败时弹窗列出前 3 条原因。 |
| 交付标准 | 故意导入 2 条坏行，前端能看到具体行号和原因，而不是只有汇总数字。 |

### G4 · 图表金额系列完善

| 项 | 内容 |
|----|------|
| 改什么 | 趋势图双柱（租赁笔数 + 营收 $，后端 revenue 已返回）；tooltip 显示两者；高消费客户面板加"租赁次数"小字（金额为主）。 |
| 交付标准 | 2005-07 柱显示 6,709 笔 / $28,368.91，与真实查询一致。 |

### G5 · 表列表分组

| 项 | 内容 |
|----|------|
| 改什么 | 侧边栏按业务分组：交易数据（payment/rental）、主数据（customer/film/actor/address/category/city/country/language/inventory/film_text）、关联表（film_actor/film_category），data.js 静态分组渲染。 |
| 交付标准 | 侧边栏 3 个分组标题，表在组内平铺，选中逻辑不变。 |

**分支 5 Commit 信息**：
```
fix(data-admin-P2): 体验打磨 - 外键删除友好提示 / dept+user下拉选择 / 导入行级错误明细 / 趋势图营收双柱 / 表列表分组
```

---

## 九、合并顺序

```
main@3adac56
  │
  ├─ git checkout -b feature/data-admin-P0-real-fixes        ← 分支1
  │    ├─ D1~D5 全部完成 + 自测
  │    ├─ git commit -m "fix(data-admin-P0): 真实业务修复 - ..."
  │    ├─ git checkout main
  │    └─ git merge --no-ff feature/data-admin-P0-real-fixes -m "merge: data-admin P0真实业务修复"
  │
  ├─ git checkout -b feature/data-admin-P1-scope-consistency ← 分支2
  │    ├─ E1~E6 完成 + 自测
  │    ├─ git commit -m "fix(data-admin-P1-scope): ..."
  │    ├─ git checkout main
  │    └─ git merge --no-ff feature/data-admin-P1-scope-consistency -m "merge: data-admin P1权限一致性"
  │
  ├─ git checkout -b feature/data-admin-P1-data-governance   ← 分支3
  │    ├─ F1~F3 完成（SQL 脚本先备份后执行）
  │    ├─ git commit -m "fix(data-admin-P1-governance): ..."
  │    ├─ git checkout main
  │    └─ git merge --no-ff feature/data-admin-P1-data-governance -m "merge: data-admin P1数据治理"
  │
  ├─ git checkout -b feature/data-admin-data-refresh         ← 分支4（可选，业务确认后执行）
  │    ├─ R1~R3 完成
  │    ├─ git commit -m "feat(data-admin-refresh): ..."
  │    ├─ git checkout main
  │    └─ git merge --no-ff feature/data-admin-data-refresh -m "merge: data-admin 数据补种"
  │
  └─ git checkout -b feature/data-admin-P2-polish            ← 分支5
       ├─ G1~G5 完成 + 自测
       ├─ git commit -m "fix(data-admin-P2): ..."
       ├─ git checkout main
       └─ git merge --no-ff feature/data-admin-P2-polish -m "merge: data-admin P2体验打磨"
```

合并规则：
1. 按 P0 → P1-scope → P1-governance → (可选 refresh) → P2 顺序串行合并，每个分支只做一类问题，冲突面最小；
2. 每分支合并前在本地跑一遍 8.x 启动自测（`data.html` 四角色登录 + 真实 SQL 核对数字）；
3. 分支 3/4 涉及数据变更的 SQL 必须先建备份表（`rental_bak_20261216` 等）再执行；
4. 合并后 `git push origin main` 前确认 `sys_data_table_permission` 与计划一致。

---

## 十、验收 Checklist

### 按角色验（数字均为 2026-12-16 真实查询基准）

| 角色（账号） | 侧边栏 | 看板指标 | 明细 |
|------|---------|---------|------|
| Admin (admin) | 14 张表，全量行数 | 599 客户 / 1,000 影片 / 4,581 库存 / $67,406.56 / 16,044 租赁 / 在租中 0（归档后） | 全字段、金额完整、可 CRUD/导入导出 |
| Manager 华东 (mgr_test) | 可见行数 12,053（payment） | 12,053 笔 / $50,578.47 | 华东 3 市数据，无广州 311 行 |
| Manager 上海 (sh_mgr) | 可见 3,993 | 3,993 / $16,625.07 | 仅上海销售部 |
| Analyst (analyst_test, 211/212/213) | 15 表可查 | 3,993 / $16,625.07 | payment 搜索"SEAL"可命中 |
| Market (sh_market, 211/212/213) | **6 张表**（D1 后） | 无全量卡 | payment.amount 显示 $4.99 真实金额，无导出按钮 |
| Employee (sh_sales) | **2 张表**（E1 后）：payment/rental 可见 3,993 | 个人卡 3,993 / $16,625.07 | 仅自己经手的行，email 脱敏 |

### 按数据验

- [ ] address 表 605 行，customer 孤儿 0，客户表"所在城市"列有真实值
- [ ] 无"超期 7,607 天"；在租中 0（分支 4 执行前）
- [ ] 看板趋势图显示 2005-05~2006-02 五个月，标签带年份
- [ ] 高消费客户 TOP1 = KARL SEAL $221.55
- [ ] 库中无 dept_id=1 的 payment/rental 新数据；无 store 表残留配置

### 按审计验

- [ ] admin 新增/编辑/删除/导出/导入各 1 次 → sys_audit_log 新增 5 条 module=data 记录（操作人/IP/耗时/成败）

---

## 十一、风险与回滚

| 风险 | 缓解 |
|------|------|
| F1 address 恢复可能与历史数据不完全一致 | 恢复前 `CREATE TABLE address_bak_20261216 AS SELECT * FROM address`（当前空表，备份语句留痕）；恢复脚本按 customer 引用区间 [5,605] 校验 |
| F2 归档 183 条不可逆 | 归档前强制建 `rental_bak_20261216` 备份表，脚本内置检查 |
| E1 收回 employee 12 表查询权可能影响已有使用习惯 | 权限表 UPDATE 可回滚（记录原值）；与后端 1=0 拦截语义一致，实际可见能力不变 |
| 分支 4 补种数据量大 | 只增不删、幂等、分批 INSERT，可随时中断重跑 |
| 切面审计对导出大文件有性能开销 | AuditLogAspect 已异步落库（insert 单行），导出仅记录 1 条审计 |

---

## 十二、执行记录（2026-12-16 已全部完成）

| 分支 | Commit | 结果 |
|------|--------|------|
| 1 `data-admin-P0-real-fixes` | `648cc6f` | ✅ 已合入 main |
| 2 `data-admin-P1-scope-consistency` | `b389c1b` | ✅ 已合入 main |
| 3 `data-admin-P1-data-governance` | `1da0661` | ✅ 已合入 main |
| 4 `data-admin-data-refresh`（补种，中文内容） | `4872b8d` + 收尾修正 | ✅ 已合入 main |
| 5 `data-admin-P2-polish` | `da8b8a3` | ✅ 已合入 main |
| 验收收尾（审计操作人回查/补种方差/verify 脚本） | `17a09be` | ✅ |

**端到端验收**：`scripts/verify_data_admin.py` 18/18 通过（2026-12-16 运行）。
关键实测数字（补种后）：

- admin：839 客户 / 1,100 影片 / 4,981 库存 / $114,349.56 / 31,644 租赁 / 在租中 446
- manager(华东)：可见 23,753 笔；employee(sh_sales)：可见 7,893 笔 / 个人营收 $28,347.07
- market_staff：6 张表，payment.amount 真实金额可见（$4.99 类）
- 高消费 TOP1：韩娜 $276.15（85 次），金额有真实方差
- 关键字搜索：中文片名《星河远征》命中 158 行（admin）/ 123 行（manager）
- 在租行状态："超期 94 天"（2026-09-08 未归还，按当前时间与 film 租赁期计算），历史行全部"已归还"
- 审计：数据管理台 insert/update/delete/export/import 全部落 sys_audit_log（module=data，操作人可查）
- 数据补种：15,600 租赁 + 15,600 支付 1:1、4 中文城市、240 中文客户、100 中文影片、60 中文演员、film_text 触发器镜像

**实施中发现并顺带修复的问题**（超出原计划清单）：
1. 删除按钮 `DA.confirm` 未定义（common.js 无此函数）→ 点击即抛错，改用本地确认弹窗（分支 1）
2. `enrichRental` 读取不存在的 `rental.rental_duration` 列 → 超期从未真正计算，改为从 film 取（分支 3）
3. 导入结果前端误判 `data.success`（R 包装为 `code===200`）→ 导入永远提示失败（分支 5）
4. 补种触发 sakila 日期触发器（`rental_date`/`payment_date` 强制 NOW()）与唯一键碰撞 → 脚本内摘除重建触发器 + 秒级日期偏移（分支 4）
5. 审计操作人在会话无 username 时记 anonymous → 按 operatorId 回查 sys_user（收尾）

## 十三、历史

| 版本 | 日期 | 说明 |
|------|------|------|
| v1 | 2026-12-16 | 基于真实数据库盘点（14 张表行数/组织/权限矩阵/审计/数据时点）产出 5 分支优化计划 |
| v2 | 2026-12-16 | 5 分支全部开发合并完成，端到端验收 18/18 通过（含分支 4 中文数据补种） |
