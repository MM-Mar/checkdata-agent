# RBAC 精细化改造方案

> 日期：2026-12-05
> 目标：非 admin 用户可只读查看角色/部门/技能管理页，增删改仅 admin 可用；用户管理保持 admin-only

---

## 一、需求拆解

| 模块 | 所有人（普通 user） | 仅 admin |
|------|:---:|:---:|
| **角色管理** role.html | ✅ 查看列表/详情 | ✏️ 新增/编辑/禁用/删除 |
| **部门管理** dept.html | ✅ 查看树/详情 | ✏️ 新增/编辑/禁用/删除 |
| **技能管理** skills.html | ✅ 查看技能列表/状态 | ✏️ 上传/toggle/删除 |
| **用户管理** users.html | ❌ 不可见 | ✅ 完整 CRUD（保持不变） |

---

## 二、现状问题

| 层级 | 问题 | 位置 |
|------|------|------|
| **后端守卫** | `/sys/**` 和 `/api/skills/**` 整体一刀切 admin | `SaTokenConfig.java:50-55` |
| **前端导航** | roles/dept/skills 三个入口只对 admin 显示 | `common.js:372-376` |
| **前端守卫** | role.js / dept.js 入口即 `requireAdmin()` 拦截 | `role.js:206`, `dept.js:300` |
| **UI 按钮** | 所有页面的增删改按钮对非 admin 无隐藏逻辑 | role.html / dept.html / skills.html |

---

## 三、改造方案（按层级）

### L1 后端 — SaTokenConfig 守卫拆分

**当前（一刀切）：**
```java
SaRouter.match("/sys/**").check(r -> StpUtil.checkRole("admin"));
SaRouter.match("/api/skills/**").check(r -> StpUtil.checkRole("admin"));
```

**改造后（按 HTTP 方法粒度控制）：**
```java
// DeptController (/sys/dept) — GET 放行，写操作 admin
SaRouter.match("/sys/dept/**")
    .notMatch(r -> "GET".equalsIgnoreCase(r.getMethod()))
    .check(r -> StpUtil.checkRole("admin"));

// RoleController (/sys/role) — GET 放行，写操作 admin  
SaRouter.match("/sys/role/**")
    .notMatch(r -> "GET".equalsIgnoreCase(r.getMethod()))
    .check(r -> StpUtil.checkRole("admin"));

// UserController (/sys/user/**) — 整体 admin（保持不变）
SaRouter.match("/sys/user/**").check(r -> StpUtil.checkRole("admin"));

// SkillController (/api/skills) — GET 放行，写操作 admin
SaRouter.match("/api/skills")                    // GET /api/skills
    .notMatch(r -> "GET".equalsIgnoreCase(r.getMethod()))
    .check(r -> StpUtil.checkRole("admin"));
SaRouter.match("/api/skills/**")                 // POST/PUT/DELETE /api/skills/xxx
    .check(r -> StpUtil.checkRole("admin"));
```

**涉及文件：** `src/main/java/com/checkdata/agent/config/SaTokenConfig.java`

---

### L2 前端导航 — common.js

**当前（admin 才能看到 4 个入口）：**
```js
if (isAdminUser) {
    navItems.push({ key: 'skills', ... });
    navItems.push({ key: 'users', ... });
    navItems.push({ key: 'role', ... });
    navItems.push({ key: 'dept', ... });
}
```

**改造后（users 保持 admin，其余 3 个对所有人显示）：**
```js
navItems.push({ key: 'skills', href: 'skills.html', icon: 'fa-bolt', text: 'Skills' });
navItems.push({ key: 'role', href: 'role.html', icon: 'fa-user-shield', text: '角色' });
navItems.push({ key: 'dept', href: 'dept.html', icon: 'fa-sitemap', text: '部门' });
if (isAdminUser) {
    navItems.push({ key: 'users', href: 'users.html', icon: 'fa-users', text: '用户管理' });
}
```

**涉及文件：** `src/main/resources/static/js/common.js`

---

### L3 前端页面入口守卫

| 页面 | 当前 | 改造后 |
|------|------|--------|
| role.js 末尾 | `await DA.requireAdmin()` → 非 admin 直接踢走 | `await DA.requireAuth()` + 暴露 `const isAdmin = DA.isAdmin(user)` 给模板 |
| dept.js 末尾 | 同上 | 同上 |
| skills.js 末尾 | 已经是 `requireAuth()` ✅ | 不变，加 `isAdmin` 暴露 |

**涉及文件：**
- `src/main/resources/static/js/role.js`
- `src/main/resources/static/js/dept.js`
- `src/main/resources/static/js/skills.js`

---

### L4 前端 UI 按钮级隐藏

| 页面 | 需隐藏的按钮 | 做法 |
|------|-------------|------|
| role.html:30-32 | "新增角色" 顶部按钮 | `v-if="isAdmin"` |
| role.html:76-87 | 编辑 / 启停 / 删除 三个行操作 | `v-if="isAdmin"` |
| dept.html:30-32 | "新增部门" 顶部按钮 | `v-if="isAdmin"` |
| dept.html:51-53 | "创建第一个部门" 空态按钮 | `v-if="isAdmin"` |
| skills.html:44 | 上传按钮 / 拖拽区域 | `v-if="isAdmin"` |
| skills.html:57-60 | 启用/停用 toggle 开关 | `v-if="isAdmin"` |
| skills.html:71-75 | 删除按钮 | `v-if="isAdmin"` |

**涉及文件：**
- `src/main/resources/static/role.html`
- `src/main/resources/static/dept.html`
- `src/main/resources/static/skills.html`

---

## 四、改动文件汇总（共 8 个）

```
后端（1）:
  src/main/java/com/checkdata/agent/config/SaTokenConfig.java

前端（7）:
  src/main/resources/static/js/common.js          ← 导航菜单
  src/main/resources/static/js/role.js             ← 守卫 + isAdmin 暴露
  src/main/resources/static/js/dept.js             ← 守卫 + isAdmin 暴露
  src/main/resources/static/js/skills.js           ← 加 isAdmin 暴露
  src/main/resources/static/role.html              ← 按钮 v-if
  src/main/resources/static/dept.html              ← 按钮 v-if
  src/main/resources/static/skills.html            ← 按钮 v-if
```

---

## 五、分支策略

```
main ──────────────────────── (stable)
  │
  └── feature/rbac-readonly-pages ── (本次开发)
         │
         ├── commit 1: backend - SaTokenConfig 守卫拆分
         ├── commit 2: frontend - 导航菜单 + 页面守卫
         └── commit 3: frontend - UI 按钮 v-if 隐藏

         验证通过后 → PR 合入 main
```

---

## 六、验证清单（改完后跑）

| # | 验证项 | 预期 |
|:-:|--------|------|
| 1 | 普通用户登录 → 导航 | 看到 Skills / 角色 / 部门，**看不到** 用户管理 |
| 2 | 普通用户进 role.html | 页面打开、列表加载正常，**没有** 新增/编辑/删除按钮 |
| 3 | 普通用户进 dept.html | 页面打开、树正常，**没有** 新增/编辑按钮 |
| 4 | 普通用户进 skills.html | 页面打开、列表正常，**没有** 上传/toggle/删除 |
| 5 | 普通用户 `GET /sys/role/list` | ✅ 200 |
| 6 | 普通用户 `POST /sys/role` | ❌ 403 |
| 7 | 普通用户 `GET /sys/dept/tree` | ✅ 200 |
| 8 | 普通用户 `DELETE /sys/dept/{id}` | ❌ 403 |
| 9 | 普通用户 `GET /api/skills` | ✅ 200 |
| 10 | 普通用户 `POST /api/skills/upload` | ❌ 403 |
| 11 | 普通用户 `GET /sys/user/list` | ❌ 403（用户管理保持 admin-only） |
| 12 | admin 用户 | 所有页面 + 所有按钮 + 所有 API 全部正常 |

---

# Phase 2 — 数据管理台（新增）

> 日期：2026-12-05
> 背景：数据库 28 张表（含 4.5 万行 Sakila 业务数据 + AgentX 运行时数据），前端无可视化管理入口

---

## 七、现状分析

### 7.1 数据库表全景（28 张）

| 类别 | 表 | 行数 | 说明 |
|------|-----|:----:|------|
| **A. 系统管理** | sys_user / sys_role / sys_dept / sys_user_role / sys_user_dept / user_profile | 48 | ✅ 已有 role/dept/user 后台（Phase 1 覆盖） |
| **B. AgentX 运行时** | agentx_session / agentx_conversation / agentx_skill / agentx_trace | 99 | ⚠️ skill 有后台，session 有接口，conversation/trace 无后台 |
| **C. AgentX 内部** | agentx_memory / agentx_pause_state / agentx_file | 0 | 空表/内部状态，暂不开放 |
| **D. Sakila 业务** | customer(599) / film(1000) / actor(200) / category(16) / language(6) / payment(15969) / rental(15639) / inventory(4581) / city(600) / country(109) / address(0) / film_actor(5462) / film_category(1000) / film_text(1000) | ~44,900 | ❌ 完全没有可视化后台，只能靠 Chat Agent 查 |

### 7.2 现有后端接口覆盖

| 模块 | 已有接口 | 缺失接口 |
|------|---------|---------|
| Sakila 业务表 | **0** | 所有 14 张表的分页查询 CRUD |
| AgentX runtime | GET `/session/list` / `GET /api/skills` | conversation / trace / 各表 CRUD |
| 系统表 | ✅ role/dept/user 全套 | — |

### 7.3 现有角色体系

```
admin  → 超级管理员（1 人）
manager → 部门经理（1 人）
analyst → 分析师（6 人）
employee → 普通员工（5 人）
```

> ⚠️ **role 表无 permission 字段**，当前权限模型只能到**角色粒度**，不支持细粒度 permission

---

## 八、需求拆解

### 8.1 数据管理台页面（data.html）

一个统一的数据管理后台，左侧表树、右侧数据表格，支持分页/搜索/排序/行编辑/增删。

### 8.2 权限矩阵（按表类 × 角色）

| 表类 | admin | manager | analyst | employee |
|------|:-----:|:-------:|:-------:|:--------:|
| **A. sys_user / user_profile** | ✏️ CRUD | 🔍 只读自己 | 🔍 只读自己 | 🔍 只读自己 |
| **A. sys_role / sys_dept** | ✏️ CRUD | 🔍 只读 | 🔍 只读 | 🔍 只读 |
| **B. AgentX runtime**（session/conv/skill/trace） | ✏️ CRUD | 🔍 只读 | 🔍 只读 | 🔍 只读自己 session |
| **C. Sakila 业务表**（customer/film/payment/rental...） | ✏️ CRUD | ✏️ CRUD | 🔍 只读 | 🔍 只读 |
| **D. AgentX 内部**（memory/pause/file） | ❌ 不开放 | ❌ | ❌ | ❌ |

**manager 为什么能改业务表？**
- manager = 部门经理，负责维护业务主数据（如 customer 资料、film 信息）
- analyst/employee 是数据消费者，只读不写
- agentx runtime 是系统自动产生的状态数据，不需要手动 CRUD

---

## 九、技术方案

### 9.1 后端 — 新增 DataController 统一入口

Sakila 14 张表结构清晰且相对简单，用**一个通用 DataController** + 反射/MyBatis-Plus 动态表查询来统一处理，避免写 14 个 Controller。

```java
@RestController
@RequestMapping("/api/data")
public class DataController {

    // 可开放查询的表白名单
    private static final Set<String> QUERYABLE_TABLES = Set.of(
        "customer", "film", "actor", "category", "language",
        "payment", "rental", "inventory", "city", "country", "address",
        "film_actor", "film_category", "film_text",
        "agentx_session", "agentx_conversation", "agentx_trace", "agentx_skill"
    );

    // 允许 CRUD 的表 + 最低角色
    // admin 对所有表 CRUD；manager 对 Sakila 业务表 CRUD；其他角色只读
    private static final Map<String, String[]> WRITABLE_TABLES = Map.of(
        "customer",   new String[]{"admin", "manager"},
        "film",       new String[]{"admin", "manager"},
        "actor",      new String[]{"admin", "manager"},
        "category",   new String[]{"admin", "manager"},
        "payment",    new String[]{"admin"},
        "rental",     new String[]{"admin"},
        "inventory",  new String[]{"admin", "manager"},
        "city",       new String[]{"admin", "manager"},
        "country",    new String[]{"admin", "manager"},
        "agentx_skill",     new String[]{"admin"},
        "agentx_session",   new String[]{"admin"},
        "agentx_conversation", new String[]{"admin"}
    );

    @GetMapping("/tables")           // 返回可访问的表列表（按当前用户权限过滤）
    @GetMapping("/{table}/columns")  // 返回表结构信息（列名/类型/注释）
    @GetMapping("/{table}")          // 分页查询：?page=1&size=20&keyword=xxx&sort_by=xxx
    @PostMapping("/{table}")         // 新增（写权限校验）
    @PutMapping("/{table}/{id}")     // 更新（写权限校验）
    @DeleteMapping("/{table}/{id}")  // 删除（写权限校验）
}
```

**权限校验逻辑（每次写操作执行前）：**
```
1. 查当前用户角色列表
2. 查 WRITABLE_TABLES.get(table) → 允许角色列表
3. 角色列表 contains 当前用户任一角色 → 放行
4. 否则 → 返回 403
5. GET 请求一律放行（已通过 QUERYABLE_TABLES 白名单过滤）
```

**涉及文件：**
- 新建 `src/main/java/com/checkdata/agent/controller/DataController.java`
- 修改 `SaTokenConfig.java` — 新增 `/api/data/**` 路由守卫（当前登录即放行，写操作内部再校）

### 9.2 前端 — 新增 data.html

#### 页面结构
```
┌──────────────────────────────────────────────────────┐
│ [顶部导航] chat | Skills | 角色 | 部门 | 数据管理 |   │
├──────────────┬───────────────────────────────────────┤
│ 📊 数据管理   │  表：customer          [搜索框] [刷新] │
│              │  ┌──┬──────┬────┬────┬────┬───┐        │
│ ▼ Sakila     │  │id│name  │addr│city│tel │...│       │
│   customer   │  ├──┼──────┼────┼────┼────┼───┤        │
│   film       │  │1 │ xxx  │xx  │xx  │xx  │   │       │
│   actor      │  │2 │ yyy  │yy  │yy  │yy  │   │       │
│   ...        │  └──┴──────┴────┴────┴────┴───┘        │
│              │  [新增] [批量删除]  1-20/599  < 1 2 3 >│
│ ▼ AgentX     │                                         │
│   session    │  （底部：行内编辑按钮 — 仅 admin/manager）│
│   skill      │                                         │
│   trace      │                                         │
└──────────────┴───────────────────────────────────────┘
```

#### 根据角色动态显示
| 角色 | 左侧表树 | 右侧操作按钮 |
|------|---------|------------|
| admin | 全部表 | 新增 / 编辑 / 删除 |
| manager | 全部表 | 新增 / 编辑 / 删除（仅 Sakila 业务表）；AgentX runtime 只读 |
| analyst | 全部表 | 只读，无增删改按钮 |
| employee | 全部表 | 只读，无增删改按钮 |

#### 涉及文件（新增 3 个）
- `src/main/resources/static/data.html` — 数据管理台主页面
- `src/main/resources/static/js/data.js` — 前端逻辑
- （可选）`src/main/resources/static/css/data.css` — 样式（复用 common.css 时不新建）

#### 修改文件（2 个）
- `src/main/resources/static/js/common.js` — 导航菜单加"数据管理"入口（所有人可见）
- `src/main/java/com/checkdata/agent/config/SaTokenConfig.java` — `/api/data/**` 路由放行（内部再做写权限校验）

---

## 十、改动文件汇总

### Phase 1（RBAC 只读改造 — 8 文件）
```
后端（1）: SaTokenConfig.java
前端（7）: common.js / role.js / dept.js / skills.js / role.html / dept.html / skills.html
```

### Phase 2（数据管理台 — 5 个新增 + 2 个修改）
```
后端（1 新增 + 1 修改）:
  新增: controller/DataController.java
  修改: config/SaTokenConfig.java（追加 /api/data/** 放行规则）

前端（2 新增 + 2 修改 + 1 可选）:
  新增: data.html / js/data.js
  可选: css/data.css（如果 common.css 不够用）
  修改: js/common.js（导航菜单加"数据管理"）
```

---

## 十一、分支策略（含两个 Phase）

```
main ─────────────────────────────────────────────── (stable)
  │
  └── feature/rbac-and-data-admin ─────────────────── (合并分支)
         │
         ├── commit 1: [Phase 1] backend SaTokenConfig 守卫拆分
         ├── commit 2: [Phase 1] frontend 导航菜单 + 页面守卫
         ├── commit 3: [Phase 1] frontend UI 按钮 v-if 隐藏
         │
         ├── commit 4: [Phase 2] backend DataController + 权限校验
         ├── commit 5: [Phase 2] frontend data.html + data.js + 导航入口
         │
         验证 → PR → 合入 main
```

---

## 十二、验证清单

### Phase 1 验证（同第六节）
### Phase 2 验证

| # | 验证项 | 预期 |
|:-:|--------|------|
| 1 | 所有用户登录 → 导航 | 看到 **数据管理** 入口 |
| 2 | 打开 data.html | 左侧表树正常，右侧默认加载第一张表分页数据 |
| 3 | 普通 employee 用户 | 页面正常，**所有表无增删改按钮**，纯只读 |
| 4 | analyst 用户 | 同 employee，只读 |
| 5 | manager 用户 | Sakila 表有增删改按钮；AgentX 表只读 |
| 6 | admin 用户 | 所有表有增删改按钮 |
| 7 | manager 调 `GET /api/data/customer?page=1` | ✅ 200 |
| 8 | manager 调 `POST /api/data/customer` | ✅ 200 |
| 9 | analyst 调 `POST /api/data/customer` | ❌ 403 |
| 10 | manager 调 `POST /api/data/agentx_skill` | ❌ 403（agentx_skill 仅 admin） |
| 11 | admin 调 `DELETE /api/data/agentx_session/1` | ✅ 200 |
| 12 | 尝试查询未开放表（如 sys_user_role） | ❌ 404（不在白名单） |
| 13 | 分页/搜索/排序 | 正常工作 |
| 14 | 行内编辑保存 | 正常 |