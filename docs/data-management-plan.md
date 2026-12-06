# Phase 7 业务数据管理 · 深度审计与改进计划书

> 审计日期：2026-12-06
> 审计范围：数据看板 / 数据管理（5 张核心业务表）/ CRUD / 权限分层 / 脱敏 / FK 解析

---

## 一、当前状态总览

### 已完成

| # | 模块 | 说明 |
|---|------|------|
| 1 | 数据看板 Dashboard | 6 指标卡 + TOP5 排行 + 30 天趋势柱状图 + 分级分布 + 客户活跃度环形图 |
| 2 | 数据管理 Tab 架构 | 左侧表列表 + 工具栏 + 数据表格 + 分页器 + 编辑弹窗 |
| 3 | 业务表范围 | 5 张核心表：customer / film / inventory / payment / rental |
| 4 | 角色分层字段过滤 | admin 看完整技术字段，业务人员只看精简业务字段 |
| 5 | FK 名称解析 | customer_id → customer_name, inventory_id → film_title, film_id → film_title |
| 6 | 后端 CRUD 接口 | GET/POST/PUT/DELETE，Sa-Token 双层守卫 |
| 7 | 前端 CRUD UI | 新增/编辑/删除弹窗表单，按列类型自动生成 input |
| 8 | 权限级 UI 控制 | 非 admin 隐藏新增/编辑/删除按钮 |
| 9 | 导航栏挂载 | DA.renderHeader({ active: 'data' }) |

### 未完成

| # | 模块 | 状态 |
|---|------|------|
| 10 | CSV 导出 | 前端按钮占位，后端 export 接口返回 200 OK 但角色感知未验证 |
| 11 | CSV 导入 | 后端有 importCsv Service 方法，无 Controller 路由，无前端 UI |

---

## 二、深度审计问题清单（按严重程度分级）

### 【S 级 · P0 必须立即修】—— 业务功能回归基本可用

| # | 问题 | 实测证据 | 业务影响 | 根因 |
|---|------|----------|----------|------|
| S1 | payment.amount 脱敏荒谬 | mgr_test（销售主管）看 payment 表，所有金额都是星号 | 整个 payment 表对业务人员等于废物 | SENSITIVE_COLUMNS 里 payment.amount 被标记为敏感。Sakila 是 DVD 租赁示例库，没有真金白银；即使生产环境，金额字段单独脱敏也不合理 |
| S2 | rental_date/return_date 业务视图是 ISO 裸格式 | "2005-05-24T22:53:30" 而非 "2005-05-24 22:53" | T 分隔符业务人员看不懂 | 需二次确认前端渲染层是否有统一 format |
| S3 | active BIT 列显示 true/False | MARY SMITH → active=True | 业务人员看到一堆裸布尔值 | ColumnInfo 没有 displayHint，前端无类型感知渲染逻辑 |
| S4 | 4 列裸 label = 列名 | payment.user_id → label='user_id' | 业务人员看到 "user_id" 不知道是什么意思 | COLUMN_LABELS Map 遗漏了 4 列中文映射 |

### 【A 级 · P1 应该修】—— 业务视图真正可用

| # | 问题 | 实测证据 | 业务影响 | 根因 |
|---|------|----------|----------|------|
| A1 | film business view 缺库存数量 | film_id=1 有 inventory 8 份，但业务视图只给 6 列影片属性 | 业务人员看片列表最关心"有没有货"，当前做不到 | BUSINESS_VIEW_FIELDS 无跨表聚合 |
| A2 | rental business view 缺在租/超期状态 | return_date 为空=在租中，但当前没计算没显示 | 销售主管一眼想知道哪些单子超期了 | 没有 status 计算字段 |
| A3 | payment business view 缺 film_title | payment 有 rental_id 但没解析到影片 | 业务主管想知道"这是哪部片的租赁费" | FK_RESOLVES 只配了 customer_id |
| A4 | inventory business view 只有 film_title 太单薄 | 同一张片出现 8 行，每行 film_title 完全相同 | 一行一行重复的片名，完全没意义 | 应该按 film_id GROUP BY 聚合 |
| A5 | customer business view 缺城市/门店 | 只有 full_name, email, active | 销售主管想知道客户在哪座城市 | 没有 address → city 链式 FK resolve |
| A6 | 搜索 keyword 不按角色区分 | admin 和 mgr_test 搜 ACADEMY 都返回 2 条 | admin 搜全部列，业务只该搜业务视图那 6 列 | keyword 参数没按角色白名单限制搜索列 |

### 【B 级 · P2 体验优化】—— 锦上添花

| # | 问题 | 实测证据 | 业务影响 | 根因 |
|---|------|----------|----------|------|
| B1 | 编辑弹窗 PK 字段可修改 | 前端 editableColumns 没排除 PK | admin 改 customer_id 就对不上了 | whitelistColumns 需强制 excludePk=true |
| B2 | 编辑弹窗 last_update 暴露且可改 | admin 视图有 last_update，whitelistColumns 没排除它 | 保存时 last_update 会被覆盖成任意值 | PUT/POST payload 需黑名单排除 last_update |
| B3 | 编辑弹窗日期字段是纯文本 input | input type=text value="2005-05-24T22:53:30" | 应使用 datetime-local 原生选择器 | 前端渲染没按 typeName 判断 |
| B4 | 编辑弹窗 admin 外键字段是裸数字 | admin 编辑 rental 看到 inventory_id: 367 | 应渲染为下拉框：BLANKET BEVERLY (367) | 前端无外键感知组件 |
| B5 | CSV 导出角色感知未验证 | export 接口返回 200 OK | 必须和页面一致：admin 完整 / 业务精简 | 需验证是否走了 transformRows |
| B6 | 缺少 drill-down 关联跳转 | 看到 customer_name 点不进去看租赁历史 | 业务分析需要跨表串联 | 无关联查询 UI |

---

## 三、改进计划（5 Commits）

### Commit 1：S 级问题全修（P0）

> 目标：让数据管理回归业务基本可用

**后端改造**：

1. **S1 - 移除 payment.amount / film.replacement_cost 的敏感标记**
   - 从 SENSITIVE_COLUMNS 中删除这两个字段
   - 保留 customer.email、staff.password、address.phone 脱敏
   - 脱敏策略重新明确：只有身份标识类字段单独脱敏（email/phone/password），金额类不脱敏

2. **S2 - 确认 Timestamp 格式化在业务视图也生效**
   - 当前 transformRows 的 Timestamp → yyyy-MM-dd HH:mm 转换在 BUSINESS_VIEW_FIELDS 过滤之前执行
   - 验证 rental_date, return_date, payment_date 在业务视图已是 yyyy-MM-dd HH:mm 格式
   - 前端额外加 String.replace("T", " ") 安全网

3. **S4 - COLUMN_LABELS 补全 4 列中文映射**
   - payment.user_id → "操作人"
   - payment.dept_id → "所属部门"
   - rental.user_id → "操作人"
   - rental.dept_id → "所属部门"

4. **S3 - ColumnInfo 加 displayHint 字段**
   - 新增 displayHint: "badge-green" / "badge-gray" / "datetime" / "currency" / "number" 元信息

**前端改造 (data.js / data.html)**：

1. 表格 cell 渲染逻辑：识别 active / BOOLEAN 列 → 渲染彩色 badge
2. 统一日期显示：匹配 ISO 格式 → value.replace("T", " ").slice(0, 16)

---

### Commit 2：A 级业务视图补全（P1）

> 目标：让业务视图真的有用

**后端改造**：

1. **A1 - film business view 加 stock_count**
   - 批量查 SELECT film_id, COUNT(*) cnt FROM inventory GROUP BY film_id
   - Map 缓存注入 stock_count 字段到 film 行
   - BUSINESS_VIEW_FIELDS 追加 "stock_count"

2. **A2 - rental business view 加 status 计算**
   - return_date IS NULL 且 NOW() > rental_date + INTERVAL rental_duration DAY → "超期 X 天"
   - return_date IS NULL 其他情况 → "在租中"
   - return_date IS NOT NULL → "已归还"
   - 同时加 overdue_days 数值列
   - BUSINESS_VIEW_FIELDS 追加 "status", "overdue_days"

3. **A3 - payment business view 加 film_title（链式 FK resolve）**
   - payment.rental_id → rental.inventory_id → inventory.film_id → film.title
   - 三轮 IN 查询批量实现，避免 N+1

4. **A4 - inventory business view 改聚合**
   - 不走原始 SELECT * FROM inventory
   - 聚合 SQL：
   `sql
   SELECT i.film_id, f.title AS film_title,
          COUNT(*) AS stock_count,
          COUNT(DISTINCT i.store_id) AS store_count
   FROM inventory i JOIN film f ON i.film_id = f.film_id
   GROUP BY i.film_id
   `

5. **A5 - customer business view 加城市**
   - customer.address_id → address.city_id → city.city
   - 批量查 address → 批量查 city → 注入 city 字段

6. **A6 - keyword 搜索按角色白名单限制**
   - 非 admin 用户仅对 BUSINESS_VIEW_FIELDS 列做 LIKE
   - admin 用户保持对所有列 LIKE

---

### Commit 3：B 级编辑弹窗体验（P2）

**后端改造**：

1. **B1+B2 - PUT/POST 黑名单排除 PK 和 last_update**
   - whitelistColumns 调用统一加 excludePk=true
   - 额外加 last_update 列黑名单
   - 后端再做一次强制过滤（防御性）

2. **ColumnInfo 加 editable 元信息**
   - editable: !primaryKey && name != "last_update" && name != "create_date"

**前端改造 (data.js / data.html)**：

1. **PK / last_update 字段只读展示**
   - editableColumns 过滤掉 primaryKey=true 和 last_update 列
   - 弹窗顶部以灰色标签形式展示

2. **日期字段 type=datetime-local**
   - 根据 ColumnInfo.typeName 匹配 DATE / DATETIME / TIMESTAMP
   - 渲染 input type=datetime-local 并格式化为 YYYY-MM-DDTHH:mm
   - 提交时转回 ISO 格式字符串

3. **外键字段 admin 视图渲染下拉框**
   `js
   const FK_DROPDOWN = {
     rental: { customer_id: 'customer_name', inventory_id: 'film_title' },
     payment: { customer_id: 'customer_name' }
   };
   `
   - 弹窗打开时预加载 options
   - 渲染为 select：选项文本 MARY SMITH (1)
   - 保存时从 option 的 value 取 ID

4. **必填字段红星 + 前端校验**
   - ColumnInfo.nullable=false 的列 → 红星标记
   - 提交前校验必填字段非空

---

### Commit 4：CSV 导出 + 导入（admin）

**后端改造**：

1. **导出 - 确认角色感知**
   - 验证 exportCsv 走了 transformRows + maskRowsIfNeeded
   - 添加 UTF-8 BOM 头解决 Excel 中文乱码
   - Content-Disposition: attachment; filename="{table}_{yyyyMMdd}.csv"

2. **导入 - Controller 暴露路由**
   - POST /data/{table}/import - 仅 admin 可调用
   - 解析流程：multipart → UTF-8 → 第一行 header → 列名校验 → 类型转换 → 策略选择（skip / update / append）→ 批量写入
   - 返回结构：
   `json
   { "successCount": 48, "skipCount": 2, "errorCount": 1,
     "errors": [{ "row": 52, "msg": "column type mismatch" }] }
   `

**前端改造**：

1. 工具栏新增导入按钮（仅 admin 可见）
2. 点击 → 导入弹窗：
   - file picker（accept=.csv）
   - 上传后预览前 5 行 + 自动匹配的列名映射
   - 用户确认列映射（可手调）
   - 导入策略选择（radio：跳过重复 / 更新已存在 / 追加报错）
3. 导入完成 → 结果弹窗（成功/跳过/错误统计 + 前 10 条错误详情）

---

### Commit 5：Drill-down 关联跳转（可选）

**后端改造**：

1. 新增轻量关联查询接口：GET /data/{table}/{pk}/related?ref={ref_table}
   - 例如：GET /data/customer/1/related?ref=rental → 该客户的租赁历史
   - 内部实现：查 FK_RESOLVES 反推，SELECT * FROM rental WHERE customer_id = ?
   - 复用 transformRows 保持角色一致性

**前端改造**：

1. 表格可点击列：customer_name、film_title 等 FK 解析列
2. 点击 → 右侧抽屉面板或弹窗内嵌套迷你表格

---

## 四、关键设计决策记录

| 决策点 | 选择 | 理由 |
|--------|------|------|
| 脱敏策略 | 只有身份标识类（email/phone/password），金额不脱敏 | 生产场景金额通常需要审批流程但不是不可见；示例库无真实敏感数据 |
| 角色视图分层粒度 | 列级白名单过滤 + FK 解析 + 聚合增强 | 比简单隐藏列更彻底——业务视图完全是业务语义而非技术字段集合 |
| inventory 业务视图 | 聚合（按 film_id GROUP BY） | 逐行明细对业务人员无意义，同一张片重复 8 次只是噪音 |
| 编辑弹窗外键 | admin 下拉框 / 业务视图不显示外键 | admin 有操作外键的能力，业务视图看不到外键列 |
| CSV 导出内容 | 走 transformRows + maskRowsIfNeeded | 保证与页面看到的完全一致，admin 完整 / 业务精简 |
| CSV 导入 | 仅 admin | 写操作已双层守卫，导入是批量写更要收紧 |
| keyword 搜索按角色白名单 | 非 admin 仅搜 BUSINESS_VIEW_FIELDS 列 | 避免业务人员搜 replacement_cost 或 film_id 这种技术列搜不到还困惑 |
