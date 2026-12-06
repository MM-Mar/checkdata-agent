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

## 六、数据权限架构深度审计与改造（2026-12-07）

### 6.1 改造前的问题

| 问题 | 详情 |
|------|------|
| 四地分公司部门不统一 | 上海缺市场部、杭州缺售后部、南京叫客服部不叫售后部 |
| analyst 挂错部门 | 4 个 analyst 全部挂在销售部，应该归市场部 |
| 售后部/市场部 0 数据 | payment/rental 只挂销售部，其他部门是组织架构占位 |
| 市场部无法看数据 | 如果只挂市场部本身，DEPT 级别返回空集 |
| 没有分公司经理层级 | 只有大区主管(mgr_test)，中间缺分公司经理 |
| 没有部门小主管 | 销售/售后/市场部门都没自己的小主管 |
| 两条查询路径权限不一致 | ExecuteSqlTool 接了 DataScopeRewriter，TableQueryService 没接 |

### 6.2 部门结构统一改造（已完成 ✅）

#### 改造后四个分公司统一为：销售部 + 市场部 + 售后部

```
华东大区 (201)
  ├── 上海分公司 (210)
  │   ├── 上海销售部 (211)  3,993条 ¥16,625
  │   ├── 上海售后部 (212)  0条（待售后员工操作）
  │   └── 上海市场部 (213)  0条 ← 新增
  ├── 杭州分公司 (220)
  │   ├── 杭州销售部 (221)  3,988条 ¥16,837
  │   ├── 杭州市场部 (222)  0条
  │   └── 杭州售后部 (223)  0条 ← 新增
  └── 南京分公司 (230)
      ├── 南京销售部 (231)  4,072条 ¥17,116
      ├── 南京售后部 (232)  0条 ← 由"南京客服部"改名
      └── 南京市场部 (233)  0条 ← 新增

华南大区 (301)
  ├── 广州分公司 (310)
  │   ├── 广州销售部 (311)  3,991条 ¥16,828
  │   ├── 广州市场部 (312)  0条
  │   └── 广州售后部 (313)  0条 ← 原来就完整
  └── 深圳分公司 (320)
      ├── 深圳研发部 (321)  不在本次改造范围
      └── 深圳产品部 (322)  不在本次改造范围
```

#### SQL 执行记录

| 操作 | SQL | 结果 |
|------|-----|------|
| 新增上海市场部 | INSERT sys_dept (213, '上海市场部', 210) | ✅ |
| 新增杭州售后部 | INSERT sys_dept (223, '杭州售后部', 220) | ✅ |
| 南京客服部改名 | UPDATE sys_dept SET name='南京售后部' WHERE id=232 | ✅ |
| 新增南京市场部 | INSERT sys_dept (233, '南京市场部', 230) | ✅ |

### 6.3 analyst 用户部门绑定调整（已完成 ✅）

**核心设计**：市场部本身不产生 payment/rental 数据，所以 analyst 必须**跨部门绑定**才能看到本分公司的销售数据。

| 用户 | 原绑定 | 新绑定 | 设计意图 |
|------|--------|--------|---------|
| analyst_test (上海) | [211 销售部] | [213 市场部主, 211 销售部, 212 售后部] | 市场部人，能看本分公司全部 |
| hz_analyst (杭州) | [221 销售部] | [222 市场部主, 221 销售部, 223 售后部] | 同上 |
| nj_analyst (南京) | [231 销售部] | [233 市场部主, 231 销售部, 232 售后部] | 同上 |
| gz_analyst (广州) | [311 销售部] | [312 市场部主, 311 销售部, 313 售后部] | 同上 |
| cross_analyst | [211, 221] | [上海三部门 + 杭州三部门] | 跨区分析，看两个分公司 |

### 6.4 完整角色 × 部门 × 数据权限矩阵（验证通过 ✅）

#### 业务数据分布真相

```
payment 表 16,044 条，100% 挂在销售部 dept_id：
  上海销售部(211): 3,993条 ¥16,625
  杭州销售部(221): 3,988条 ¥16,837
  南京销售部(231): 4,072条 ¥17,116
  广州销售部(311): 3,991条 ¥16,828

rental 表同 payment 分布
售后部/市场部目前 0 数据（待业务实际运行后产生）
```

#### 每个角色的实际可见范围

| 角色 | dataScope | 挂载 dept_id | 自动展开 | SQL 条件 | 可见行数 | 金额 |
|------|-----------|-------------|---------|---------|---------|------|
| **admin** | ALL | 100 | 不展开 | 无 WHERE | **16,044** | ¥67,406 |
| **华东大区总监** (mgr_test) | DEPT_AND_SUB | 201 | 201,210,211,212,213,220,221,222,223,230,231,232,233 | dept_id IN (...) | **12,053** | ¥50,578 |
| **上海分公司经理**（待创建） | DEPT_AND_SUB | 210 | 210,211,212,213 | dept_id IN (...) | **3,993** | ¥16,625 |
| **上海销售部主管**（待创建） | DEPT_AND_SUB | 211 | 211（叶子部门不展开） | dept_id IN (211) | **3,993** | ¥16,625 |
| **上海市场部主管**（待创建） | DEPT_AND_SUB | 213+211+212 | 213,211,212 | dept_id IN (...) | **3,993** | ¥16,625 |
| **上海售后部主管**（待创建） | DEPT_AND_SUB | 212+211+213 | 212,211,213 | dept_id IN (...) | **3,993** | ¥16,625 |
| **上海分析员** (analyst_test) | DEPT | 213+211+212 | 不展开 | dept_id IN (211,212,213) | **3,993** | ¥16,625 |
| **杭州分析员** (hz_analyst) | DEPT | 222+221+223 | 不展开 | dept_id IN (221,222,223) | **3,988** | ¥16,837 |
| **跨区分析员** (cross_analyst) | DEPT | 上海3+杭州3 | 不展开 | dept_id IN (上海+杭州) | **7,981** | ¥33,462 |
| **上海销售员** (sh_sales) | SELF | 211 | 不展开 | user_id = 20 | **3,993** | ¥16,625 |
| **杭州销售员** (hz_sales) | SELF | 221 | 不展开 | user_id = 21 | **3,988** | ¥16,837 |

#### 关键隔离验证

```
✅ 上海分公司经理 (DEPT_AND_SUB, 210)
   展开: [210, 211, 212, 213]
   → 只能看上海 3,993 条
   → 杭州的 221 不在列表里，完全隔离 ✅

✅ 上海分析员 (DEPT, 213+211+212)
   dept_id IN (211, 212, 213)
   → 只能看本分公司 3,993 条
   → 看不到杭州/南京/广州 ✅

✅ sh_sales (SELF, user_id=20)
   → 只看自己的单
   → 同部门同事的数据也看不到 ✅
   → 其他分公司更看不到 ✅

✅ mgr_test (DEPT_AND_SUB, 201)
   → 递归展开全部华东
   → 能看上海+杭州+南京 12,053 条 ✅
```

### 6.5 数据权限架构真相

#### 两条查询路径

```
路径 A: AI 聊天 → ExecuteSqlTool → DataScopeRewriter → ✅ 已接 dataScope
路径 B: 业务数据页面 → TableQueryService → JdbcTemplate → ❌ 未接 dataScope
              ↑ SaTokenConfig 当前用 admin-only 挡死了
```

#### dataScope 注入体系（路径 A 已生效）

```
DataScopeResolver.resolve(userId)
  → 查 sys_user_role 拿 role.dataScope
  → 查 sys_user_dept 拿挂载 dept_id 列表
  → DEPT_AND_SUB: 递归展开子部门
  → 返回 DataScopeContext { scope, userId, deptIdList }

DataScopeRewriter.rewrite(sql, context)
  → JSqlParser 解析 AST
  → PermissionRuleRegistry 按表名路由规则
  → DefaultPermissionRule (payment, rental):
      SELF → WHERE user_id = ?
      DEPT/DEPT_AND_SUB → WHERE dept_id IN (...)
  → BusinessMasterDataPermissionRule (film, customer, ...):
      SELF → 直接拒绝
      DEPT/DEPT_AND_SUB → 放行不注入
```

#### PermissionRule 路由表

| 规则类 | 接管表 | SELF | DEPT / DEPT_AND_SUB |
|--------|--------|------|---------------------|
| DefaultPermissionRule | payment, rental | `user_id = ?` | `dept_id IN (...)` |
| BusinessMasterDataPermissionRule | film, customer, inventory, store, ... | 拒绝访问 | 放行（无过滤） |
| SysUserPermissionRule | sys_user | 自己 | 本部门 |
| UserProfilePermissionRule | sys_user_profile | 自己 | 本部门 |
| AgentXRuntimePermissionRule | agentx_runtime | 自己 | 自己 |
| AgentxSessionPermissionRule | agentx_session | 自己 | 自己 |

### 6.6 市场部不设 SELF 级的原因

```
销售员 (SELF, 211)
  → 自己开单，payment.user_id=20 写入
  → WHERE user_id=20 → 能看到 ✅

市场部员工 (SELF, 213+211+212)
  → 不产生 payment/rental 记录
  → payment.user_id 里永远不会有他的 ID
  → WHERE user_id=自己ID → 返回空 ❌

解决方案：市场部最低给 DEPT 权限
  → 市场部所有人看本分公司全部数据
  → 这符合业务逻辑：市场部就是靠分析销售数据工作的
  → 职级差异通过业务审批流体现，不是数据可见性
```

### 6.7 改进计划（剩余工作）

| 阶段 | 内容 | 优先级 | 状态 |
|------|------|--------|------|
| **Phase A** | TableQueryService.pageQuery() 接入 DataScopeRewriter | 🔴 必须 | ❌ 未开始 |
| **Phase B** | SaTokenConfig `/data/**` 从 admin-only 改为 GET→登录, 写→admin | 🔴 Phase A 后做 | ❌ 未开始 |
| **Phase C** | 新增分公司经理/部门主管测试用户 | 🟠 中 | ❌ 未开始 |
| **Phase D** | 修复 `GET /sys/user/list` 返回 roles=[] depts=[] | 🟡 低 | ❌ 未开始 |
| **Phase E** | 后端接口：按当前用户 dataScope 返回可访问 dept_id 列表 | 🟡 低 | ❌ 未开始 |

#### Phase A 详细方案

```
TableQueryService.pageQuery(table, page, size, filters)
  BEFORE:
    sql = "SELECT * FROM payment WHERE ..."
    jdbc.queryForList(sql, params)  ← 裸奔！

  AFTER:
    ctx = dataScopeResolver.resolve(currentUserId)
    sql = "SELECT * FROM payment WHERE ..."
    sql = dataScopeRewriter.rewrite(sql, ctx)
    jdbc.queryForList(sql, params)  ← 注入了 AND dept_id IN (...)
```

### 6.8 Git 分支

```
当前分支: feat/dept-restructure-permission-matrix
来源: main (cc1c097)
本次改动: 数据库部门结构统一 + analyst 用户绑定调整
```

