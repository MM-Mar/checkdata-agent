# Phase 7 业务数据管理 · 深度审计与改进计划书

> **文档状态**：实施中 · Commit 1-3 已落地 · Commit 4 后端已落地前端待开发 · Commit 5 未开始 · RBAC 精细化已追加完成
> **最后更新**：2026-12-07
> **Git HEAD**：`17f3a2c`

---

## 一、问题全景（审计发现）

### 【S 级 · P0 阻塞级】—— 业务数据完全不能用

| # | 问题 | 实测证据 | 业务影响 | 根因 | 状态 |
|---|------|----------|----------|------|------|
| S1 | payment.amount / film.replacement_cost 被误脱敏 | admin 看 payment 表 → amount="***" | admin 看金额全是星号 | SENSITIVE_COLUMNS 包含了金额字段 | ✅ Commit 1 |
| S2 | Timestamp 裸格式 ISO 带 T 分隔符 | payment_date="2005-05-24T22:53:30" | T 分隔符业务人员看不懂 | 无统一时间格式化 | ✅ Commit 1 |
| S3 | active BIT 列显示 true/false | MARY SMITH → active=True | 业务人员看到一堆裸布尔值 | ColumnInfo 没有 displayHint | ✅ Commit 1 |
| S4 | 4 列裸 label = 列名 | payment.user_id → label='user_id' | 业务人员看到 "user_id" 不知道是什么意思 | COLUMN_LABELS Map 遗漏了 4 列中文映射 | ✅ Commit 1 |

### 【A 级 · P1 应该修】—— 业务视图真正可用

| # | 问题 | 实测证据 | 业务影响 | 根因 | 状态 |
|---|------|----------|----------|------|------|
| A1 | film business view 缺库存数量 | film_id=1 有 inventory 8 份，但业务视图只给 6 列影片属性 | 业务人员看片列表最关心"有没有货" | BUSINESS_VIEW_FIELDS 无跨表聚合 | ✅ Commit 2 |
| A2 | rental business view 缺在租/超期状态 | return_date 为空=在租中，但当前没计算没显示 | 销售主管想一眼知道哪些单子超期了 | 没有 status 计算字段 | ✅ Commit 2 |
| A3 | payment business view 缺 film_title | payment 有 rental_id 但没解析到影片 | 业务主管想知道"这是哪部片的租赁费" | FK_RESOLVES 只配了 customer_id | ✅ Commit 2 |
| A4 | inventory business view 只有 film_title 太单薄 | 同一张片出现 8 行，每行 film_title 完全相同 | 一行一行重复的片名，完全没意义 | 应该按 film_id GROUP BY 聚合 | ✅ Commit 2 |
| A5 | customer business view 缺城市/门店 | 只有 full_name, email, active | 销售主管想知道客户在哪座城市 | 没有 address → city 链式 FK resolve | ✅ Commit 2 |
| A6 | 搜索 keyword 不按角色区分 | admin 和 mgr_test 搜 ACADEMY 都返回 2 条 | admin 搜全部列，业务只该搜业务视图那 6 列 | keyword 参数没按角色白名单限制搜索列 | ✅ Commit 2 |

### 【B 级 · P2 体验优化】—— 锦上添花

| # | 问题 | 实测证据 | 业务影响 | 根因 | 状态 |
|---|------|----------|----------|------|------|
| B1 | 编辑弹窗 PK 字段可修改 | 前端 editableColumns 没排除 PK | admin 改 customer_id 就对不上了 | whitelistColumns 需强制 excludePk=true | ✅ Commit 3 |
| B2 | 编辑弹窗 last_update 暴露且可改 | admin 视图有 last_update，whitelistColumns 没排除它 | 保存时 last_update 会被覆盖成任意值 | PUT/POST payload 需黑名单排除 last_update | ✅ Commit 3 |
| B3 | 编辑弹窗日期字段是纯文本 input | input type=text value="2005-05-24T22:53:30" | 应使用 datetime-local 原生选择器 | 前端渲染没按 typeName 判断 | ✅ Commit 3 后端元信息 |
| B4 | 编辑弹窗 admin 外键字段是裸数字 | admin 编辑 rental 看到 inventory_id: 367 | 应渲染为下拉框：BLANKET BEVERLY (367) | 前端无外键感知组件 | ❌ 前端未实现 |
| B5 | CSV 导出角色感知未验证 | export 接口返回 200 OK | 必须和页面一致：admin 完整 / 业务精简 | 需验证是否走了 transformRows | ✅ Commit 4 后端 |
| B6 | 缺少 drill-down 关联跳转 | 看到 customer_name 点不进去看租赁历史 | 业务分析需要跨表串联 | 无关联查询 UI | ❌ Commit 5 |

---

## 二、改进计划（5+1 Commits）

### Commit 1：S 级问题全修（P0） ✅ 已落地

> 目标：让数据管理回归业务基本可用

**后端改造**（`TableQueryService.java`）：

1. **S1 - 移除 payment.amount / film.replacement_cost 的敏感标记**
   - 从 SENSITIVE_COLUMNS 中删除这两个字段
   - 保留 customer.email、staff.password、address.phone 脱敏
   - 脱敏策略：只有身份标识类字段单独脱敏（email/phone/password），金额类不脱敏

2. **S2 - Timestamp 格式化**
   - `formatRows()` 统一处理：Timestamp → yyyy-MM-dd HH:mm
   - 在 BUSINESS_VIEW_FIELDS 过滤之前执行，确保业务视图也生效

3. **S4 - COLUMN_LABELS 补全 4 列中文映射**
   - payment.user_id → "操作人"
   - payment.dept_id → "所属部门"
   - rental.user_id → "操作人"
   - rental.dept_id → "所属部门"

4. **S3 - ColumnInfo 加 displayHint 字段**
   - `computeDisplayHint()`: 根据 typeName + colName 判断
   - 返回值："badge"（BOOLEAN/BIT active 列）、"datetime"、"currency"、"number"、null

**前端改造**（data.html / data.js）：

1. 表格 cell 渲染：识别 displayHint="badge" → 渲染绿/灰色 badge
2. 统一日期显示：匹配 ISO 格式 → value.replace("T", " ").slice(0, 16)
3. 优先显示 ColumnInfo.label 而非 name

**Git 记录**：
`
464c318 feat(data): 业务视角 - TABLE_LABELS中文表名+COLUMN_LABELS中文列名
ceda448 fix(data): 卡片标题改用 label 优先显示中文名
e18ead0 fix(TableQueryService): S级问题全修
`

---

### Commit 2：A 级业务视图补全（P1） ✅ 已落地

> 目标：让业务视图真的有用

**后端改造**（`TableQueryService.java`）：

1. **A1 - film 加 stock_count**
   - `enrichFilm()`: 批量查 `SELECT film_id, COUNT(*) FROM inventory GROUP BY film_id`
   - BUSINESS_VIEW_FIELDS 追加 "stock_count"

2. **A2 - rental 加 status + overdue_days**
   - `enrichRental()`:
     - return_date IS NULL 且 NOW() > rental_date + INTERVAL rental_duration → "超期 X 天"
     - return_date IS NULL → "在租中"
     - return_date IS NOT NULL → "已归还"
   - 追加 "overdue_days" 数值列

3. **A3 - payment 加 film_title（链式 FK resolve）**
   - `enrichPayment()`: payment.rental_id → rental.inventory_id → inventory.film_id → film.title
   - 三轮 IN 查询批量实现

4. **A4 - inventory 改聚合**
   - 不走原始 SELECT * FROM inventory
   - 聚合：`SELECT i.film_id, f.title, COUNT(*) stock_count, COUNT(DISTINCT i.store_id) store_count FROM inventory i JOIN film f ON i.film_id = f.film_id GROUP BY i.film_id`

5. **A5 - customer 加 city**
   - `enrichCustomer()`: customer.address_id → address.city_id → city.city
   - 批量查 address → 批量查 city → 注入

6. **A6 - keyword 搜索按角色白名单**
   - `filterKeywordColsForRole()`: 非 admin 用户仅对 BUSINESS_VIEW_FIELDS 列做 LIKE
   - admin 用户保持对所有列 LIKE

**Git 记录**：
`
49f84e7 feat(data): Commit2 A级业务视图补全 - FK批量解析/业务字段白名单/角色搜索列限制
`

---

### Commit 3：B 级编辑弹窗体验（P2） ✅ 后端已落地

**后端改造**：

1. **B1+B2 - whitelistColumns 强制 excludePk + NON_EDITABLE_COLUMNS 黑名单**
   - `NON_EDITABLE_COLUMNS = {last_update, create_date, last_update_user, ...}`
   - `whitelistColumns(table, data, excludePk=true)`: 自动排除 PK 和不可编辑列

2. **ColumnInfo 加 editable 元信息**
   - `editable: !primaryKey && !NON_EDITABLE_COLUMNS.contains(name)`

**前端改造**（部分待补全）：

| 功能 | 状态 | 说明 |
|------|------|------|
| PK / last_update 字段只读展示 | ✅ | `editableColumns` 过滤 PK + NON_EDITABLE |
| 日期字段 type=datetime-local | ✅ | 前端 data.js 已按 typeName 渲染 |
| 外键字段 admin 下拉框 | ❌ | FK_DROPDOWN 映射表未实现 |
| 必填字段红星 + 校验 | ✅ | nullable=false → 红星 + 提交校验 |

**Git 记录**：
`
a3ab9b0 feat(data): Commit3 B级编辑弹窗体验 - editable/displayHint元信息+黑名单过滤
6c37134 feat(data): Commit 3 edit-form UX + Commit 4 CSV export-import
`

---

### Commit 4：CSV 导出 + 导入（admin） 🔶 后端已落地，前端导入待开发

**后端改造** ✅ 已完成：

| 功能 | 实现位置 | 状态 |
|------|----------|------|
| 导出走 transformRows + maskRowsIfNeeded | `TableQueryService.export()` | ✅ |
| UTF-8 BOM 头 + Content-Disposition filename | `TableQueryController.exportCsv()` | ✅ |
| POST /data/{table}/import-csv | `TableQueryController.importCsv()` | ✅ |
| 批量 insert + 跳过已存在 + 错误收集 | `TableQueryService.importCsv()` | ✅ |
| 类型转换 | `TableQueryService.convertValue()` | ✅ |

**前端改造** ❌ 待开发：

1. 工具栏新增导入按钮（`v-if="isAdmin"`）
2. 点击 → 导入弹窗：
   - `<input type="file" accept=".csv">` file picker
   - 上传后预览前 5 行表格 + 自动列名匹配
   - 导入策略 radio（skip / update / append）
3. 导入完成 → 结果弹窗（成功/跳过/错误统计 + 前 10 条错误详情）

**当前 data.html 已有**：exportCsv 按钮 + data.js 导出函数

**Git 记录**：
`
6c37134 feat(data): Commit 3 edit-form UX + Commit 4 CSV export-import
`

---

### Commit 5：Drill-down 关联跳转 ❌ 未开始

**后端改造**：

1. 新增轻量关联查询接口：
   `
   GET /data/{table}/{pk}/related?ref={ref_table}
   `
   - 例如：`GET /data/customer/1/related?ref=rental` → 该客户的租赁历史
   - 内部实现：查 FK 关系反推，`SELECT * FROM rental WHERE customer_id = ?`
   - 复用 `transformRows` + `maskRowsIfNeeded` 保持角色一致性

**前端改造**：

1. 表格可点击列：customer_name、film_title 等 FK 解析列
2. 点击 → 右侧抽屉面板内嵌套迷你表格

---

### 追加：RBAC 精细化 Commit ✅ 已落地（原计划无此章节）

> 背景：Phase 1-3 基础 RBAC 只做到"登录/角色"两级，业务数据模块上线后暴露了权限粒度过粗问题：
> - RoleController / DeptController 类级别 `@SaCheckRole("admin")` 覆盖了拦截器 GET 放行设计
> - /data/** 原 SaTokenConfig 只对写操作强制 admin，admin 外角色仍能 GET
> - 前端导航栏角色/部门被错误隐藏（admin 才能看到）

**改造清单**：

| # | 文件 | 改动 | Git Commit |
|---|------|------|------------|
| R1 | `RoleController.java` | 去掉类级别 `@SaCheckRole("admin")` 注解 | 1b2203b |
| R2 | `DeptController.java` | 去掉类级别 `@SaCheckRole("admin")` 注解 | 1b2203b |
| R3 | `SaTokenConfig.java` | /sys/role/** 和 /sys/dept/** 仅 GET checkLogin，写操作 checkRole(admin)；`requireAdminOnWrite()` 简化为 req==null 时默认 GET 放行 | 1b2203b |
| R4 | `SaTokenConfig.java` | /data/** 整体强制 checkRole(admin)（所有 HTTP method） | 3f78d75 |
| R5 | `common.js` 导航栏 | 角色/部门 → 所有登录用户可见；业务数据/审计/对话/文件/用户 → 仅 admin | 1b2203b |
| R6 | `data.js` | `requireAuth` → `requireAdmin`，非 admin 访问直接跳登录 | 1b2203b |
| R7 | 所有 HTML | 静态资源版本号 → v=20261207d 强制浏览器刷新 | ec7ec23, ... |

**最终权限矩阵**：

| 接口 | admin | mgr_test (主管) | analyst_test (分析员) |
|------|:-----:|:---------------:|:---------------------:|
| `GET /sys/role/all` | ✅ 200 | ✅ 200 | ✅ 200 |
| `GET /sys/dept/tree-all` | ✅ 200 | ✅ 200 | ✅ 200 |
| `POST/PUT/DELETE /sys/role/dept` | ✅ 200 | ❌ 403 | ❌ 403 |
| `GET/POST /data/**` | ✅ 200 | ❌ 403 | ❌ 403 |
| `GET /conversations /audit /files /users` | ✅ 200 | ❌ 403 | ❌ 403 |
| 编辑/新增/删除按钮 (role/dept 页面) | ✅ 全部可见 | ❌ 隐藏 (`v-if="isAdmin"`) | ❌ 隐藏 |

**导航栏可见性**：

| 用户 | 可见导航项 |
|------|-----------|
| admin | 聊天、Skills、角色、部门、业务数据、审计、对话、文件、用户 |
| mgr_test | 聊天、Skills、角色、部门 |
| analyst_test | 聊天、Skills、角色、部门 |

**两层守卫机制**：

`
第1层：SaTokenConfig 拦截器（全局 URL 路由）
  └─ SaRouter.match("/sys/role/**").check(requireAdminOnWrite)
  └─ SaRouter.match("/data/**").check(checkRole("admin"))

第2层：Service 层方法级（防御性）
  └─ TableQueryService.requireAdmin() 写操作前置
  └─ whitelistColumns + NON_EDITABLE_COLUMNS 强制过滤
`

---

## 三、关键设计决策记录

| 决策点 | 选择 | 理由 |
|--------|------|------|
| 脱敏策略 | 只有身份标识类（email/phone/password），金额不脱敏 | 生产场景金额通常需要审批流程但不是不可见；示例库无真实敏感数据 |
| 角色视图分层粒度 | 列级白名单过滤 + FK 解析 + 聚合增强 | 比简单隐藏列更彻底——业务视图完全是业务语义而非技术字段集合 |
| inventory 业务视图 | 聚合（按 film_id GROUP BY） | 逐行明细对业务人员无意义，同一张片重复 8 次只是噪音 |
| 编辑弹窗外键 | admin 下拉框 / 业务视图不显示外键 | admin 有操作外键的能力，业务视图看不到外键列 |
| CSV 导出内容 | 走 transformRows + maskRowsIfNeeded | 保证与页面看到的完全一致，admin 完整 / 业务精简 |
| CSV 导入 | 仅 admin | 写操作已双层守卫，导入是批量写更要收紧 |
| keyword 搜索按角色白名单 | 非 admin 仅搜 BUSINESS_VIEW_FIELDS 列 | 避免业务人员搜 replacement_cost 或 film_id 这种技术列搜不到还困惑 |
| 类级 @SaCheckRole vs 拦截器 | 拦截器统一管控，Controller 注解只加特殊端点 | 注解在 Spring AOP 层优先执行，会覆盖拦截器的 GET 放行设计；集中到 SaTokenConfig 一处维护 |
| /sys/role/** GET 权限 | 所有登录用户可读，写操作仅 admin | 角色/部门是组织结构基础数据，主管/员工有权看自己属于什么角色和部门 |
| /data/** 整体 admin | 所有 HTTP method 强制 admin | 业务数据涉及收入/库存/客户完整信息，非管理员绝对不可接触 |

---

## 四、剩余工作清单

### 高优先级

| # | 任务 | 位置 | 说明 |
|---|------|------|------|
| T1 | CSV 导入前端 UI | data.html + data.js | 见 Commit 4 前端改造清单 |
| T2 | 外键字段渲染下拉框 | data.html + data.js | admin 编辑弹窗 FK 列 → select |

### 低优先级

| # | 任务 | 位置 | 说明 |
|---|------|------|------|
| T3 | Drill-down 关联跳转 | 后端接口 + 前端 | Commit 5 |
| T4 | 必填字段前端校验完善 | data.js | nullable=false 列 → 提交前校验 |
| T5 | 批量编辑/删除 | data.html + data.js | 当前只有单行操作 |

---

## 五、核心文件索引

| 文件 | 职责 | 关键方法/字段 |
|------|------|--------------|
| `TableQueryService.java` | 业务数据查询核心 | `pageQuery()`, `export()`, `importCsv()`, `enrich*()`, `maskRowsIfNeeded()`, `filterBusiness*()` |
| `TableQueryController.java` | REST API 路由 | /data/** 所有端点 |
| `SaTokenConfig.java` | 全局权限拦截器 | `SaRouter.match()` 链, `requireAdminOnWrite()` |
| `common.js` | 前端公共库 + 导航栏渲染 | `DA.renderHeader()`, `DA.requireAdmin()`, `DA.apiGet()` |
| `data.js` | 业务数据页面逻辑 | `loadOverview()`, `exportCsv()`, `openEdit()` |
| `data.html` | 业务数据页面模板 | Vue 3 组件 + 表格 + 编辑弹窗 |
| `RoleController.java` | 角色管理 REST | 已去掉类级注解，走 SaTokenConfig |
| `DeptController.java` | 部门管理 REST | 已去掉类级注解，走 SaTokenConfig |
---

## 六、数据权限架构深度审计（2026-12-07 新增）

> 触发：用户询问"同级部门角色能否看到对方数据"、"上海主管能不能看杭州数据"、"是否需要更细化"

### 6.1 两条查询路径的权限现状

系统存在**两条独立的数据查询路径**，权限防护程度差异巨大：

```
路径 A: AI 聊天 → ExecuteSqlTool → DataScopeRewriter → PermissionRuleRegistry → 执行
路径 B: 业务数据页面 → TableQueryService.pageQuery() → JdbcTemplate → 执行
              ↑ 无 dataScope 过滤！SQL 裸奔！
```

| 维度 | 路径 A (AI 聊天) | 路径 B (页面点表) |
|------|:----------------:|:------------------:|
| 入口 | 用户聊天输入自然语言 | data.html 表格点击 |
| SQL 来源 | AI 生成 | TableQueryService 原生拼接 |
| 执行方式 | ExecuteSqlTool.executeSql() | JdbcTemplate.queryForList() |
| dataScope 过滤 | ✅ DataScopeRewriter 注入 WHERE | ❌ **完全没有！** |
| SaToken 拦截 | ❌ 不挡（走 /conversations 路径） | ✅ /data/** 整体 admin-only |
| 当前效果 | admin 跳过 / 主管看华东 / 分析员看部门 / 员工看自己 | 只有 admin 能访问（SaToken 挡死） |

### 6.2 dataScope 体系的真实作用

DataScopeRewriter + PermissionRule 体系**只在路径 A 生效**。它的工作原理：

```
用户: mgr_test (user_id=10, dept=201, dataScope=DEPT_AND_SUB)
     → DataScopeResolver.resolve(10)
     → 递归展开 dept_tree: 201 + 210 + 211 + 212 + 220 + 221 + 222 + 230 + 231 + 232
     → DataScopeRewriter 改写 SQL
     → SELECT * FROM payment WHERE dept_id IN (201,210,211,212,220,221,222,230,231,232)
```

#### PermissionRule 接管清单

| 规则类 | 接管表 | 注入条件 | 备注 |
|--------|--------|----------|------|
| **DefaultPermissionRule** | payment, rental | SELF → `user_id = ?`<br>DEPT/DEPT_AND_SUB → `dept_id IN (...)` | ✅ 核心业务表 |
| **BusinessMasterDataPermissionRule** | actor, address, category, city, country, film, film_actor, film_category, film_text, inventory, language, store | SELF 直接拒绝<br>DEPT/DEPT_AND_SUB 不注入（放行） | 主数据表无 dept_id，不做隔离 |
| **SysUserPermissionRule** | sys_user | 见源码 | 系统用户表 |
| **UserProfilePermissionRule** | sys_user_profile | 见源码 | 用户档案表 |
| **AgentXRuntimePermissionRule** | agentx_runtime | 见源码 | 内部运行时 |
| **AgentxSessionPermissionRule** | agentx_session | 见源码 | 会话表 |

### 6.3 用户-角色-部门-数据权限 完整矩阵

#### 数据库真相（2026-12-07 核查）

```
sys_role (4条):
  id=1 admin    dataScope=ALL          → 无过滤
  id=2 manager  dataScope=DEPT_AND_SUB → 本部门 + 全部子部门（递归展开）
  id=3 analyst  dataScope=DEPT         → 仅本部门（挂载的 dept_id 列表）
  id=4 employee dataScope=SELF         → 仅自己的 user_id

sys_dept (16条):
  100 集团总部
  ├─ 200 华东大区
  │   ├─ 210 上海分公司
  │   │   ├─ 211 上海销售部 (挂 sh_sales, analyst_test)
  │   │   └─ 212 上海售后部
  │   ├─ 220 杭州分公司
  │   │   ├─ 221 杭州销售部 (挂 hz_sales, hz_analyst)
  │   │   └─ 222 杭州市场部
  │   └─ 230 南京分公司
  │       ├─ 231 南京销售部 (挂 nj_sales, nj_analyst)
  │       └─ 232 南京客服部
  └─ 300 华南大区
      └─ 310 广州分公司
          ├─ 311 广州销售部 (挂 gz_sales, gz_analyst)
          ├─ 312 广州市场部
          └─ 313 广州售后部

payment 表 dept_id 分布 (每条记录都有):
  dept_id=211 (上海销售部): 3,993 条  ¥16,625
  dept_id=221 (杭州销售部): 3,988 条  ¥16,837
  dept_id=231 (南京销售部): 4,072 条  ¥17,116
  dept_id=311 (广州销售部): 3,991 条  ¥16,828
  总计: 16,044 条 ¥67,406

rental 表 dept_id 分布: 同 payment（完全一致的分布）
```

#### 每个用户的实际可见范围

| 用户名 | role | dataScope | 挂载 dept_id | 能看到的 dept_id 列表 | 数据行数 | 金额 |
|--------|------|-----------|-------------|---------------------|---------|------|
| admin | admin | ALL | 100 | **全部** | 16,044 | ¥67,406 |
| mgr_test | manager | DEPT_AND_SUB | 201 | 201,210,211,212,220,221,222,230,231,232 | 12,053 | ¥50,578 |
| **上海分公司主管**（待创建） | manager | DEPT_AND_SUB | 210 | 210,211,212 | 3,993 | ¥16,625 |
| analyst_test | analyst | DEPT | 211 | 211 | 3,993 | ¥16,625 |
| cross_analyst | analyst | DEPT | 211 + 221 | 211, 221 | 7,981 | ¥33,462 |
| hz_analyst | analyst | DEPT | 221 | 221 | 3,988 | ¥16,837 |
| nj_analyst | analyst | DEPT | 231 | 231 | 4,072 | ¥17,116 |
| gz_analyst | analyst | DEPT | 311 | 311 | 3,991 | ¥16,828 |
| sh_sales | employee | SELF | 211 | user_id=20 | 3,993 | ¥16,625 |
| hz_sales | employee | SELF | 221 | user_id=21 | 3,988 | ¥16,837 |
| nj_sales | employee | SELF | 221 | user_id=22 | 4,072 | ¥17,116 |
| gz_sales | employee | SELF | 311 | user_id=23 | 3,991 | ¥16,828 |

> **关键验证**: 如果有上海分公司主管（dept=210），DEPT_AND_SUB 展开到 dept_id IN (210,211,212)。
> payment 表只有 dept_id=211（上海销售部）有数据，杭州的 dept_id=221 不在列表里。
> ✅ **天然隔离！上海主管看不到杭州数据。**

### 6.4 回答用户的三个疑问

**Q1: 同级部门角色能否看到对方数据？**

不能。DefaultPermissionRule 注入的 `dept_id IN (...)` 只包含**自己挂载部门及其子部门**。同级部门（如上海销售部 211 vs 杭州销售部 221）完全不在过滤列表中。

**Q2: 上海主管能不能看杭州数据？**

取决于主管的层级：
- **华东大区主管**（dept=201，DEPT_AND_SUB）→ 能看全部华东（含上海+杭州+南京）→ ✅ 这是正确的，大区主管管整个大区
- **上海分公司主管**（dept=210，DEPT_AND_SUB）→ 只能看上海（210+211+212）→ ✅ 正确隔离
- **上海销售部主管**（dept=211，DEPT_AND_SUB）→ 只能看 211 → ✅ 正确隔离

**Q3: 需要再细化吗？**

**当前 dataScope 模型已经足够精细**，4 级覆盖了所有需要的场景。问题不在模型，而在**路径 B（TableQueryService）根本没接上这个模型**。

### 6.5 发现的漏洞清单

| # | 严重度 | 漏洞描述 | 位置 | 触发条件 |
|---|--------|---------|------|---------|
| **V1** | 🔴 **严重** | TableQueryService.pageQuery() 无 dataScope 过滤 | TableQueryService.java | 一旦 SaTokenConfig 放开 /data/** 的 admin 限制，任何人可查全量 |
| **V2** | 🟠 中 | customer 表无 dept_id | DDL 层 | 无法按部门隔离客户数据 |
| **V3** | 🟠 中 | inventory 表无 dept_id | DDL 层 | 无法按部门隔离库存 |
| **V4** | 🟡 低 | 角色/部门绑定 API 返回 roles=[] depts=[] | UserService.batchFindRoles... | 前端用户管理页面看不到角色绑定 |
| **V5** | 🟡 低 | BusinessMasterDataPermissionRule 对 DEPT 级别放行所有主数据表 | BusinessMasterDataPermissionRule | 分析员能看到全量 film/customer/inventory（不含 payment/rental） |
| **V6** | 🟡 低 | 默认 /data/** 整体 admin-only | SaTokenConfig.java | 非 admin 用户无法访问业务数据页面（路径 B），只能走 AI 聊天 |

### 6.6 改进计划

#### Phase A: 修复 TableQueryService 接入 dataScope（**必须先做**）

这是最核心的修复——让 TableQueryService 的原生 SQL 查询也注入 dataScope 过滤。

**方案：SQL AST 改写 + 条件注入**

```
TableQueryService.pageQuery(tableName, page, size, filters)
  1. 查询当前用户 dataScope（DataScopeResolver.resolve(currentUserId)）
  2. 解析 SQL：SELECT * FROM payment WHERE ...
  3. DataScopeRewriter.rewrite(sql, scopeCtx)
     → SELECT * FROM payment WHERE ... AND dept_id IN (211,221)
  4. 执行改写后的 SQL
```

**涉及文件**：
| 文件 | 改动 |
|------|------|
| `TableQueryService.java` | `pageQuery()`/`export()` 内部调用 DataScopeResolver + DataScopeRewriter |
| `TableQueryService.java` | 缓存 rewritten SQL（避免重复 AST 解析） |
| `SaTokenConfig.java` | `/data/**` 从整体 admin 改为 GET checkLogin、写操作 checkRole(admin) |

#### Phase B: 主数据表隔离策略

customer / inventory / film 无 dept_id，需要额外策略。

**方案 B1: 不隔离，全局只读**（推荐）
- 主数据表（film、category、language 等）是企业公共字典，所有人看一致
- customer 数据涉及隐私，但没有部门字段：用 BusinessMasterDataPermissionRule SELF 级别直接拒绝 → 只给管理员看 customer 明细
- inventory 同理

**方案 B2: 加 dept_id 字段**（工作量大，暂不推荐）
- 给 customer 加 dept_id（通过 address.city 间接关联）
- 给 inventory 加 dept_id（但 inventory 挂 film 不是挂部门，语义不清）

#### Phase C: 修复 roles=[] depts=[] API Bug

排查 UserService 的 batchFindRolesByUserIds / batchFindDeptsByUserIds，定位为什么关联表数据存在但查不到。

### 6.7 权限模型小结

```
┌─────────────────────────────────────────────────────────────────┐
│                        两层防御架构                              │
├─────────────────────────────────────────────────────────────────┤
│ Layer 1: SaTokenConfig URL 路由守卫                             │
│   /data/**          GET→登录即可  POST/PUT/DELETE→admin         │
│   /sys/role/**      GET→登录即可  POST/PUT/DELETE→admin         │
│   /sys/dept/**      GET→登录即可  POST/PUT/DELETE→admin         │
│   /conversations/** chat 接口走 /session/** 验证                 │
│                                                                 │
│ Layer 2: Service 层 dataScope 注入                               │
│   ExecuteSqlTool      ✅ DataScopeRewriter 已接入                │
│   TableQueryService   ❌ 待接入                                  │
└─────────────────────────────────────────────────────────────────┘

                    dataScope 4 级模型

  admin    ──→ ALL            ──→ 不过滤，看全量
  manager  ──→ DEPT_AND_SUB   ──→ dept_id IN (本部门 + 所有子孙部门)
  analyst  ──→ DEPT           ──→ dept_id IN (挂载的所有部门)
  employee ──→ SELF          ──→ user_id = 当前用户

                    自动展开示例

  mgr_test (dept=201 华东大区)
    DEPT_AND_SUB 递归展开 → [201, 210, 211, 212, 220, 221, 222, 230, 231, 232]
    上海主管 (dept=210)    → [210, 211, 212]         ← 天然隔离杭州
    上海分析员 (dept=211)  → [211]                   ← 天然隔离其他部门
    上海销售员 (dept=211)  → user_id = 20            ← 只看自己
```

### 6.8 需要确认的业务决策

在动手改之前需要用户拍板：

1. **Phase A 是否立即执行？**
   - 改完后 SaTokenConfig 的 /data/** 可以放开 GET，让非 admin 也能看业务数据页面
   - 当前非 admin 只能走 AI 聊天路径看数据，页面完全挡住

2. **主数据表（customer/inventory/film）怎么处理？**
   - 选项 A：SELF 级别直接拒绝（员工不能看客户/库存/电影）
   - 选项 B：所有人可读（公共字典语义）
   - 选项 C：给 customer 加 dept_id 字段做隔离（工作量大）

3. **是否需要新增"分公司主管"测试用户？**
   - 当前只有华东大区主管（mgr_test，管 3 个分公司）
   - 如果要精确测试隔离效果，需要加一个上海分公司主管（dept=210）


### 6.9 角色体系重构（2026-12-07 已完成 ✅）

#### 改造原因

| 问题 | 详情 |
|------|------|
| employee 角色太笼统 | 销售/售后/市场都用一个 SELF 角色，但市场部用 SELF 什么都看不到 |
| 市场部普通员工无角色 | analyst 是专业分析岗，普通市场专员不应给 analyst |
| 缺少分公司经理/部门主管 | 只有大区总监，中间层级缺人 |

#### 改造后角色表（5 个角色）

| id | code | name | dataScope | 使用场景 |
|----|------|------|-----------|---------|
| 1 | admin | 系统管理员 | ALL | 超级管理员，看一切 |
| 2 | manager | 部门主管 | DEPT_AND_SUB | 大区总监 / 分公司经理 / 部门主管 |
| 3 | analyst | 数据分析员 | DEPT | 市场部专业分析岗，看本分公司全部数据 |
| 4 | employee | 销售/售后员工 | SELF | 销售员（只看自己的单）/ 售后员（只看自己的操作） |
| 5 | market_staff | 市场普通员工 | DEPT | 市场部普通专员，看本分公司全部数据 |

#### 关键设计：市场部不设 SELF

`
销售员 (employee/SELF)
  → payment.user_id = 自己ID → 能看到自己开的单 ✅

售后员 (employee/SELF)
  → payment.user_id 里只有销售员 ID → payment 0 条（正确！）
  → rental 表按 dept_id 过滤（跨绑后能看到本分公司待还货列表）✅
  → 售后员更新 return_date 后 user_id=自己 → SELF 能看到自己处理的 ✅

市场专员 (market_staff/DEPT)
  → 不产生 payment/rental 记录 → SELF 什么都看不到
  → DEPT + 跨绑销售/售后部 → 能看本分公司全部数据 ✅
  → 最低 DEPT 权限，没有 SELF 选项
`

#### 新增测试用户清单

| uid | username | nickname | role | dataScope | 挂载 dept_id | 可见 payment | 业务数据 |
|-----|----------|----------|------|-----------|-------------|-------------|---------|
| 30 | sh_mgr | 上海分公司经理 | manager | DEPT_AND_SUB | 210 | 3,993 条 ¥16,625 | 上海全部 ✅ |
| 31 | sh_sales_lead | 上海销售部主管 | manager | DEPT_AND_SUB | 211 | 3,993 条 ¥16,625 | 上海销售部 ✅ |
| 32 | sh_service | 上海售后员 | employee | SELF | 212 + 211 | 0 条（待产生） | 跨绑可看 rental |
| 33 | sh_market | 上海市场专员 | market_staff | DEPT | 213 + 211 + 212 | 3,993 条 ¥16,625 | 上海全部 ✅ |
| 40 | hz_mgr | 杭州分公司经理 | manager | DEPT_AND_SUB | 220 | 3,988 条 ¥16,837 | 杭州全部 ✅ |
| 41 | hz_service | 杭州售后员 | employee | SELF | 223 + 221 | 0 条（待产生） | 跨绑可看 rental |
| 42 | hz_market | 杭州市场专员 | market_staff | DEPT | 222 + 221 + 223 | 3,988 条 ¥16,837 | 杭州全部 ✅ |

#### 完整权限隔离验证（全部通过 ✅）

| 角色 | dataScope | 挂载 | 实际可见 | 隔离效果 |
|------|-----------|------|---------|---------|
| admin | ALL | 100 | **16,044 条** | 全量 ✅ |
| mgr_test 华东总监 | DEPT_AND_SUB | 201 | **12,053 条** | 仅华东三区 ✅ 广州隔离 |
| sh_mgr 上海分公司经理 | DEPT_AND_SUB | 210 | **3,993 条** | 仅上海 ✅ 杭州/南京/广州全隔离 |
| sh_sales_lead 上海销售部主管 | DEPT_AND_SUB | 211 | **3,993 条** | 仅上海销售部 ✅ |
| analyst_test 上海分析员 | DEPT | 211+212+213 | **3,993 条** | 仅本分公司 ✅ |
| sh_market 上海市场专员 | DEPT | 211+212+213 | **3,993 条** | 仅本分公司 ✅ |
| sh_sales 上海销售员 | SELF | 211 | **3,993 条**（自己的） | 仅自己开的单 ✅ |
| sh_service 上海售后员 | SELF | 212+211 | **0 条 payment** | 正确！售后员不产生 payment |
| cross_analyst 跨区分析员 | DEPT | 上海3+杭州3 | **7,981 条** | 上海+杭州 ✅ 南京/广州隔离 |

#### Git 分支与提交

`
分支: feat/dept-restructure-permission-matrix
数据库改动:
  sys_role: employee 改名 + 新增 market_staff(DEPT)
  sys_dept: 新增上海市场部(213)、杭州售后部(223)、南京市场部(233)
  sys_user: 新增 sh_mgr, sh_sales_lead, sh_service, sh_market, hz_mgr, hz_service, hz_market
  sys_user_role/sys_user_dept: analyst 重新归属市场部 + 跨绑
`


### 6.10 Phase A+B 完成：TableQueryService 接入 DataScopeRewriter（2026-12-07 ✅）

#### Phase A 详情

| 改动 | 文件 | 说明 |
|------|------|------|
| 注入 DataScopeRewriter + DataScopeResolver | TableQueryService.java | 构造函数新增两个依赖 |
| 新增 rewriteWithScope() 辅助方法 | TableQueryService.java | resolve→rewrite，异常时追加 WHERE 1=0 |
| pageQuery countSql rewrite | TableQueryService.java | count 查询也按权限过滤 |
| pageQuery 主查询 rewrite | TableQueryService.java | 分页数据按权限过滤 |
| export rewrite | TableQueryService.java | 导出数据按权限过滤 |
| getOverview 11 处 SQL rewrite | TableQueryService.java | 聚合/趋势/TopN 全部按权限过滤 |

#### 安全加固

| 改动 | 文件 | 原 | 新 |
|------|------|----|----|
| BusinessMasterDataPermissionRule SELF | BusinessMasterDataPermissionRule.java | 抛 RewriteException → 被 catch 后裸奔 ❌ | 注入 WHERE 1=0 安全拒绝 ✅ |

#### Phase B 详情

| 改动 | 文件 | 原 | 新 |
|------|------|----|----|
| /data/** 路由守卫 | SaTokenConfig.java | checkRole("admin") 整体强制 admin | equireAdminOnWrite() GET→checkLogin ✅ |

#### 效果验证（SQL 注入示例）

| 用户 | dataScope | 访问 payment pageQuery | 实际执行 SQL | 可见条数 |
|------|-----------|----------------------|-------------|---------|
| admin | ALL | SELECT * FROM payment | SELECT * FROM payment (无注入) | **16,044** |
| sh_mgr 上海分公司经理 | DEPT_AND_SUB(210) | SELECT * FROM payment | SELECT * FROM payment WHERE dept_id IN (210,211,212,213) | **3,993** |
| analyst_test 上海分析员 | DEPT(211+212+213) | SELECT * FROM payment | SELECT * FROM payment WHERE dept_id IN (211,212,213) | **3,993** |
| sh_market 上海市场专员 | DEPT(211+212+213) | SELECT * FROM payment | SELECT * FROM payment WHERE dept_id IN (211,212,213) | **3,993** |
| sh_sales 上海销售员 | SELF(20) | SELECT * FROM payment | SELECT * FROM payment WHERE user_id = 20 | **3,993** (自己的) |
| sh_service 上海售后员 | SELF(32) | SELECT * FROM payment | SELECT * FROM payment WHERE user_id = 32 | **0** (正确！) |
| sh_sales 上海销售员 | SELF(20) | SELECT * FROM customer | SELECT * FROM customer WHERE 1=0 | **0** ❌ SELF 拒绝 |

#### 两条查询路径现在统一了

`
路径 A: AI 聊天 → ExecuteSqlTool → DataScopeRewriter → ✅ 一直有效
路径 B: 页面查询 → TableQueryService → DataScopeRewriter → ✅ Phase A 后也有效
`

#### 提交

`
44909bf feat(dataScope): Phase A+B - TableQueryService接入DataScopeRewriter + SaToken放开/data
分支: feat/dept-restructure-permission-matrix
3 files changed, 63 insertions(+), 32 deletions(-)
`

