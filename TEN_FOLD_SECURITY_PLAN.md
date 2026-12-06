# 十倍安全加固方案（基于真实代码扫描）

> 日期：2026-12-05
> 前提：项目已有**相当完整**的安全底座，但存在关键链路断裂和 P0 级漏洞

---

## 〇、项目现有安全底座（不要重复造轮子）

我完整扫描了你的项目后发现，**很多我之前方案里"要新建"的东西已经存在且质量很高**：

| 组件 | 位置 | 状态 | 评价 |
|------|------|------|------|
| 统一响应 R.java | common/R.java | ✅ 已存在 | 完整 code/msg/data，有 ok/fail/paramError/forbidden/notFound |
| 全局异常处理 | common/GlobalExceptionHandler.java | ✅ 已存在 | 处理 Sa-Token 异常 + 兜底 Exception，不暴露堆栈 |
| 数据权限枚举 | common/enums/DataScope.java | ✅ 已存在 | ALL/DEPT_AND_SUB/DEPT/SELF 四档，fail-closed |
| 数据权限解析 | common/datascope/DataScopeResolver.java | ✅ 已存在 | 按 role.data_scope + 部门树展开 dept_id 列表 |
| SQL 改写引擎 | service/DataScopeRewriter.java | ✅ 已存在 | **JSqlParser AST 级别改写**，支持 JOIN/子查询/CTE/UNION |
| 权限规则注册中心 | service/permission/PermissionRuleRegistry.java | ✅ 已存在 | 表名→规则 路由 |
| 默认权限规则 | service/permission/DefaultPermissionRule.java | ✅ 已存在 | 管控 payment/rental（有 dept_id+user_id） |
| ExecuteSqlTool 安全流水线 | tools/ExecuteSqlTool.java | ✅ 已存在 | 安全校验→数据权限改写→EXPLAIN 预检查→脱敏 |
| SQL 安全守卫 | service/SqlSafetyGuard.java | ✅ 已存在 | 白名单/强制 LIMIT/禁止写操作 |
| SensitiveFilter 脱敏 | service/SensitiveFilter.java | ✅ 已存在 | mask-fields 配置驱动 |
| Sa-Token 认证 | config/SaTokenConfig.java | ✅ 已存在 | 路由守卫 + @SaCheckRole 注解 |
| 登录限流拦截器 | config/RateLimitInterceptor.java | ✅ 已存在 | 滑动窗口 10次/min |
| CORS 白名单 | config/CorsConfig.java | ✅ 已存在 | 4 个开发域名 |
| DTO 参数校验 | sys/dto/DeptFormDTO / RoleFormDTO | ✅ 已存在 | @NotBlank + @Size |
| StpInterfaceImpl | config/StpInterfaceImpl.java | ✅ 已存在 | 角色权限提供 |
| data-permission 开关 | application.yml:94 | ✅ 已开启 | enabled: true |
| sensitive-filter 开关 | application.yml:98 | ✅ 已开启 | mask-fields 已配置 |

### 已有的角色 + 数据范围（实际查库结果）

| username | role | data_scope | dept_id_list |
|----------|------|-----------|-------------|
| admin | admin | **ALL** | 空（不注入条件） |
| mgr_test | manager | DEPT_AND_SUB | 部门树含子部门 |
| analyst_test | analyst | DEPT | 仅本部门 |
| sh_sales 等 5 人 | employee | SELF | 仅本人 user_id |

✅ **admin=ALL、manager=DEPT_AND_SUB 配置正确！** 之前担心的 admin 也是 DEPT 是虚惊一场（role 表默认值 vs 用户-角色关联实际值）。

---

## 十四、一句话总结

> 你的项目已经有了**相当扎实的安全底座**（数据权限 AST 改写引擎、统一响应、全局异常、SQL 安全流水线），但**P0 级明文密码**和**P1 级 PermissionRule 覆盖断裂**把这一切打回原形。修复这两个点，再补上审计日志 + RBAC 只读 + 数据管理台，安全系数不是十倍是二十倍。

---

## 一、🔴 P0 级漏洞：密码明文存储 + 明文比对

### 现状证据
```java
// AuthServiceImpl.java 注释明确写着：
// "登录流程：查用户 → 明文校验密码 → 校验状态 → StpUtil.login → 返回 LoginUserVO"

// AuthServiceImpl.java:70
if (!request.getPassword().equals(user.getPassword())) { ... }

// 数据库实际存储
mysql> SELECT id, username, password FROM sys_user LIMIT 5;
// admin → 123456    mgr_test → 123456    analyst_test → 123456
```

### 修复方案

| 步骤 | 内容 | 文件 |
|------|------|------|
| 1 | 引入 spring-security-crypto（BCryptPasswordEncoder） | pom.xml 加 dependency |
| 2 | AuthServiceImpl.login() 改为 BCrypt.matches(raw, encoded) | AuthServiceImpl.java |
| 3 | UserFormDTO 校验密码最小长度 ≥ 8 | UserFormDTO.java |
| 4 | SysUser.password 字段 setter 自动 BCrypt 加密 | 新建 PasswordEncoder 工具类 |
| 5 | ResetPasswordDTO 加密码强度校验（≥8 位 + 字母 + 数字） | ResetPasswordDTO.java |
| 6 | **数据库全量密码加密迁移**：把所有明文密码用 BCrypt 哈希覆盖 | 一次性 SQL patch + Java 迁移脚本 |

### 改动文件
```
pom.xml                                    ← 加 spring-security-crypto
auth/service/impl/AuthServiceImpl.java     ← BCrypt 替换明文比对
sys/dto/UserFormDTO.java                  ← @Size(min=8)
sys/dto/ResetPasswordDTO.java             ← @Size(min=8) + 密码强度校验注解
sys/entity/SysUser.java                   ← password setter 自动加密
common/crypto/PasswordEncoder.java         ← 新建，封装 BCrypt
db/migrate/001_encrypt_passwords.sql      ← 新建，一次性迁移
```

---

## 二、🟠 P1 级：数据权限规则覆盖断裂

### 现状分析

```
PermissionRuleRegistry 只有 3 个规则：
├── DefaultPermissionRule   → 只管 payment、rental（有 dept_id+user_id）
├── SysUserPermissionRule   → 只管 sys_user
└── UserProfilePermissionRule → 只管 user_profile

问题表（有 user_id 但无 PermissionRule）：
├── agentx_session        ✗ 有 session_id→conv→user 链路
├── agentx_conversation   ✗ 有 user_id 字段！
├── agentx_memory         ✗ 有 user_id 字段！
└── agentx_file           ✗ 通过 conversation_id→conv→user

问题表（Sakila 业务主数据，无 user_id/dept_id）：
├── customer / film / actor / category / language / city / country
├── inventory / address / film_actor / film_category / film_text
└── 共 14 张表 ← employee/analyst 查询这些表会绕过所有数据权限！
```

**后果：** 一个 SELF 级别的 employee 用户，通过 ExecuteSqlTool 执行 `SELECT * FROM customer`，能查到**全部 599 条 customer 数据**——数据权限完全失效。

### 修复方案

#### 2a. AgentX 运行时表 — 补 PermissionRule（按 user_id 过滤）

```java
// AgentXRuntimePermissionRule implements PermissionRule
// 接管表: agentx_conversation, agentx_memory, agentx_file
// SELF → WHERE user_id = #{currentUserId}
// DEPT/DEPT_AND_SUB → 拒绝（运行时数据不跨部门）
// ALL → 放行
```

```java
// AgentxSessionPermissionRule implements PermissionRule
// 接管表: agentx_session
// 无直接 user_id，通过 conversation_id JOIN agentx_conversation.user_id
// 改写策略：注入 WHERE conversation_id IN (
//   SELECT conversation_id FROM agentx_conversation WHERE user_id = #{uid}
// )
```

#### 2b. Sakila 业务主数据表 — 按角色分级

这 14 张表**没有 dept_id/user_id**，是 demo 数据。修复策略是**角色黑名单**：

| 角色 | customer/film/actor/city/country 等主数据 | payment/rental |
|------|:---:|:---:|
| admin | ✅ 全量 CRUD | ✅ 全量 CRUD |
| manager | ✅ 全量 CRUD | ✅ 按 dept_id CRUD |
| analyst | ✅ 全量只读 | 🔍 按 dept_id 只读 |
| **employee** | **❌ 拒绝查询**（没 dept_id 字段可过滤，要么全给要么全不给，SELf 级别不给看全量 customer 合理） | **❌ 拒绝查询** |

实现方式：在 PermissionRule 里对无 dept_id/user_id 的表，如果 ctx.scope() == SELF 直接返回 false（抛权限异常），而不是放行。

### 改动文件
```
service/permission/AgentXRuntimePermissionRule.java   ← 新建，接管 conversation/memory/file
service/permission/AgentxSessionPermissionRule.java    ← 新建，接管 session（通过 conv_id 子查询）
service/permission/BusinessMasterDataPermissionRule.java ← 新建，接管 Sakila 主数据表（SELF 级别拒绝）
service/DataScopeRewriter.java                        ← RewriteException 需暴露为 403 而非 500
```

---

## 三、🟠 P1 级：审计日志完全缺失

### 现状
```
Grep "audit|AuditLog|sys_audit|@Aspect|@Around" → No matches found
```
**没有任何审计能力。** 谁登录了、谁改了用户密码、谁删了数据——全部无迹可寻。

### 修复方案

#### 3a. 新建 sys_audit_log 表
```sql
CREATE TABLE sys_audit_log (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    module VARCHAR(64) NOT NULL COMMENT '模块: auth/user/role/dept/skill/customer...',
    action VARCHAR(16) NOT NULL COMMENT 'LOGIN/CREATE/UPDATE/DELETE/QUERY',
    target_id VARCHAR(64) COMMENT '操作目标主键',
    target_snapshot JSON COMMENT '变更后快照',
    diff_json JSON COMMENT 'UPDATE 变更字段 diff',
    operator_id BIGINT NOT NULL,
    operator_username VARCHAR(64) NOT NULL,
    operator_role VARCHAR(64),
    client_ip VARCHAR(64),
    user_agent VARCHAR(512),
    success TINYINT(1) NOT NULL DEFAULT 1,
    error_msg VARCHAR(512),
    duration_ms INT,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_module (module),
    INDEX idx_operator (operator_id),
    INDEX idx_created (created_at)
) COMMENT='全局操作审计日志';
```

#### 3b. AOP 切面 + 自定义注解
```java
@AuditLog(module = "auth", action = ActionType.LOGIN)
@PostMapping("/login")
public R<LoginUserVO> login(@RequestBody LoginRequest request) { ... }

@AuditLog(module = "user", action = ActionType.CREATE)
@PostMapping
public R<UserVO> create(@RequestBody UserFormDTO form) { ... }
```

#### 3c. 审计触发点清单（首批）

| 模块 | Action | 覆盖接口 |
|------|--------|---------|
| auth | LOGIN / LOGIN_FAIL | POST /auth/login |
| user | CREATE / UPDATE / DELETE / RESET_PASSWORD | /sys/user/** |
| role | CREATE / UPDATE / DELETE / STATUS_CHANGE | /sys/role/** |
| dept | CREATE / UPDATE / DELETE / STATUS_CHANGE | /sys/dept/** |
| skill | UPLOAD / TOGGLE / DELETE | /api/skills/** |
| agent | SQL_EXECUTE | （ExecuteSqlTool 里已有日志，需落库） |

### 改动文件
```
db/sys_audit_log.sql                   ← 新建
common/audit/AuditLog.java             ← 新建注解
common/audit/ActionType.java           ← 新建枚举
common/audit/AuditLogAspect.java        ← 新建切面
sys/mapper/SysAuditLogMapper.java      ← 新建
sys/entity/SysAuditLog.java            ← 新建
```

---

## 四、🟠 P1 级：UserFormDTO 缺少参数校验

### 现状
```
DeptFormDTO  → ✅ @NotBlank + @Size
RoleFormDTO  → ✅ @NotBlank + @Size
UserFormDTO  → ❌ 刚才 Grep 没出现，大概率缺失
```

### 修复
在 UserFormDTO 上加：
- username: @NotBlank @Size(min=3, max=64) @Pattern(regexp="^[a-zA-Z0-9_]+$")
- password: @NotBlank @Size(min=8, max=128)
- nickname: @Size(max=64)
- 以及 Controller 方法参数加 @Valid

---

## 五、🟡 P2 级：Druid 监控无保护

### 现状
```java
// SaTokenConfig.java
.notMatch("/druid/**")   // ← 完全放行，任何人可访问
```

Druid 监控暴露：SQL 执行历史 + 数据源连接池 + 慢查询列表。**这是数据库攻击的绝佳侦察入口。**

### 修复
```yaml
# application.yml 加 Druid 内置登录保护
spring:
  datasource:
    druid:
      stat-view-servlet:
        enabled: true
        login-username: ${DRUID_USERNAME:admin}
        login-password: ${DRUID_PASSWORD:changeme}
        allow: 127.0.0.1
```
配合 SaTokenConfig 里移除 `.notMatch("/druid/**")`，改为 `.notMatch("/druid/login.html")`（放行登录页）。

---

## 六、🟡 P2 级：Actuator 端点范围确认

### 现状
application.yml 第 144 行只有 `management:` 没展开，需确认暴露端点。

### 建议
```yaml
management:
  endpoints:
    web:
      exposure:
        include: health,info,metrics
        exclude: env,beans,configprops,shutdown,dump,threaddump,heapdump
  endpoint:
    health:
      show-details: when-authorized
```

---

## 七、🟡 P2 级：application.yml 敏感配置外置

### 现状
```yaml
spring:
  ai:
    deepseek:
      api-key: sk-6900160746d34c39acafd5b1521b1382    # ← 明文！
    openai:
      api-key: sk-ws-H.XDDXHXX...                      # ← 明文！
  datasource:
    password: "root"
  data:
    redis:
      password: (空)
```

虽然 application.yml 在 .gitignore 里不被 git 追踪，但**服务器上的配置文件如果被拖走，所有密钥瞬间泄露**。

### 修复（优先级：生产环境必须，开发环境可选）
```yaml
spring:
  ai:
    deepseek:
      api-key: ${DEEPSEEK_API_KEY}    # 读环境变量
    openai:
      api-key: ${DASHSCOPE_API_KEY}
  datasource:
    password: ${DB_PASSWORD:root}
```
启动命令：`DEEPSEEK_API_KEY=xxx DASHSCOPE_API_KEY=xxx java -jar app.jar`

---

## 八、🟡 P2 级：ResetPasswordDTO 密码强度

### 现状
重置密码接口只传 userId + newPassword，没有强度校验。

### 修复
```java
public class ResetPasswordDTO {
    @NotNull
    private Long userId;

    @NotBlank
    @Size(min = 8, max = 128, message = "密码长度 8-128 位")
    @Pattern(regexp = "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d).+$",
             message = "密码必须包含大小写字母和数字")
    private String newPassword;
}
```

---

## 九、Phase 1 RBAC 只读改造（之前方案不变）

详见 RBAC_READONLY_PLAN.md，8 文件改动。**注意：Controller 加 @Valid 时顺便修复 UserFormDTO 校验。**

---

## 十、Phase 2 数据管理台（基于现有底座）

### 关键调整：**不要新建通用 DataController**

原因：项目已有完整的三层架构基础（domain/entities + mapper + service/permission + common/datascope）。DataController 会**绕开**这套已有的安全机制，是安全风险。

**正确做法：按现有三层模式，逐表补完整 CRUD。**

### 数据管理台架构

```
前端 data.html
    ↓
Controller 层（完整三层 per 表）
    ↓
Service 层（注入 DataScopeResolver）
    ↓
MyBatis-Plus Mapper
    ↓
拦截/改写层
    ├── MyBatis 拦截器（写入 user_id/dept_id，查询时注入条件）
    └── DataScopeRewriter（对复杂 JOIN 查询做 AST 改写）
```

### Step 6 按批次实施（贴合实际项目表）

> 实际项目无 Sakila 业务表，仅含：Sys 系统表（7 张）+ AgentX Runtime 表（4 张）。
> 当前 Step 1~5 已完成 P0 密码加密 / P1 基础加固 / P1 PermissionRule / P1 审计底座 / RBAC 只读。
> Step 6 补齐 **审计日志查看台** + **AgentX Runtime 完整管理** + **Sys 关联表三层** + **数据权限拦截器** 四大块。

| 批次 | 目标 | 现有基础 | 核心新增 | 权限策略 |
|------|------|---------|---------|---------|
| **Phase 1** | 审计日志查看台 | ✅ Entity + Mapper + 审计切面已落库 | SysAuditLogService + AuditLogController + audit.html | admin 只读全局；普通用户仅查自己 |
| **Phase 2** | AgentX Runtime 后端补全 | ⚠️ 现有 SessionController/FileController/SkillController 只有部分接口 | ConversationController + 3 表 Service + 现有 Controller 分页/审计注解/按 user_id 过滤 | GET 放行；写操作 admin（走 SaTokenConfig.requireAdminOnWrite） |
| **Phase 3** | Sys 关联表完整三层 | ⚠️ 有 Entity + Mapper 但无 Controller | SysUserRoleController + SysUserDeptController + UserProfileController | admin CRUD；user_profile 允许本人 GET/PUT 自己的 profile |
| **Phase 4** | 数据权限基础设施 | ❌ 无 MyBatis 拦截器 | DataScopeInterceptor + @DataScope 注解 + PageSizeLimitInterceptor + MaskEmailSerializer | 自动按 data_scope 注入 WHERE 条件；敏感字段查询脱敏 |
| **Phase 5** | AgentX Runtime 前端管理 | ❌ 无 | sessions.html + conversations.html + files.html + common.js 导航入口 | 三页面对所有登录用户可见，写操作按钮 v-if="isAdmin" 条件隐藏 |

---

## 十一、完整改动文件清单（按优先级）

### P0 级（密码加密 — 6 文件）
```
pom.xml                                        — 加 spring-security-crypto
auth/service/impl/AuthServiceImpl.java         — BCrypt 替换明文比对
sys/dto/UserFormDTO.java                      — @Size(min=8) + @Pattern 复杂度
sys/dto/ResetPasswordDTO.java                 — @Size(min=8) + 密码强度正则
sys/entity/SysUser.java                       — password 字段自动加密
common/crypto/PasswordCrypto.java              — 新建，封装 BCrypt
db/migrate/001_encrypt_passwords.java         — 新建，一次性全量迁移
```

### P1 数据权限补全（4 文件）
```
service/permission/AgentXRuntimePermissionRule.java     — 新建
service/permission/AgentxSessionPermissionRule.java      — 新建
service/permission/BusinessMasterDataPermissionRule.java — 新建
service/DataScopeRewriter.java                          — RewriteException 映射为 403
```

### P1 审计日志（7 文件）
```
sql/sys_audit_log.sql                         — 新建
common/audit/AuditLog.java                    — 新建注解
common/audit/ActionType.java                  — 新建枚举
common/audit/AuditLogAspect.java              — 新建切面
sys/mapper/SysAuditLogMapper.java             — 新建
sys/entity/SysAuditLog.java                   — 新建
sys/service/SysAuditLogService.java           — 新建
```

### P1 UserFormDTO 校验 + Druid/Actuator（3 文件）
```
sys/dto/UserFormDTO.java                     — 补全校验注解
application.yml                              — Druid 登录保护 + Actuator 端点限制 + 环境变量外置
SaTokenConfig.java                           — Druid 放行规则调整
```

### Phase 1 RBAC 只读（8 文件，不变）
```
后端: SaTokenConfig.java
前端: common.js / role.js / dept.js / skills.js / role.html / dept.html / skills.html
```

### Phase 2 数据管理台（30~40 新文件）
按第十节分批，每批 Entity/VO/CreateDTO/UpdateDTO/Mapper/Service/Controller

---

## 十二、执行顺序（最安全、不打断开发）

```
Step 1: P0 密码加密迁移 ← 最紧急，30 分钟搞定，改完立即生效
Step 2: P1 UserFormDTO 校验 + Druid 保护 + Actuator 限制 ← 2 小时
Step 3: P1 PermissionRule 补全 ← 3~4 小时，最复杂的一步
Step 4: P1 审计日志底座 ← 2~3 小时
Step 5: Phase 1 RBAC 只读改造 ← 1~2 小时
Step 6: Phase 2 数据管理台（5 批×实际项目表）← 最大工作量，详见第十节
```

---

## 十三、分支与合并策略

### 13.0 前置条件：先清理当前 main 分支的脏状态

```bash
# 当前 main 有未提交改动：
# - sql/init.sql（已修改）
# - CorsConfig / RateLimitInterceptor / FileManageService（Phase5 安全加固）
# - 4 个测试文件（已修复）
# - 3 个新 md 文件（本计划书系列）

# 操作：先把 Phase5 改动提交到 main，再推送远程
git add src/main/java/com/checkdata/agent/config/CorsConfig.java \
        src/main/java/com/checkdata/agent/config/RateLimitInterceptor.java \
        src/main/java/com/checkdata/agent/service/FileManageService.java \
        sql/init.sql
git add src/test/java/com/checkdata/agent/service/*.java
git commit -m "chore: Phase5 安全加固（CORS 白名单 + 登录限流 + 文件上传白名单 + 测试修复）"
git push origin main

# 然后把计划书 md 文件也一并提交（文档资产）
git add TEN_FOLD_SECURITY_PLAN.md RBAC_READONLY_PLAN.md DATA_ADMIN_SECURE_PLAN.md
git commit -m "docs: 十倍安全加固方案 + RBAC 只读改造方案 + 数据管理台方案"
git push origin main

# 此时 main 分支干净，再切分支
git status   # 应该显示 nothing to commit
```

### 13.1 分支命名规范

| 类型 | 格式 | 示例 |
|------|------|------|
| hotfix（紧急安全修复） | `hotfix/P{X}-简短描述` | `hotfix/P0-bcrypt-password` |
| feature（新功能 / 安全能力） | `feature/{简短英文描述}` | `feature/permission-rule-gap` |
| feature（批量业务开发） | `feature/data-admin-phase-{N}` | `feature/data-admin-phase-1` |

### 13.2 各阶段分支 → Commit → PR → 合并

```
main (HEAD) ───────────────────────────────────────────────────────────────────────────── (始终是 stable)
  │
  ├── [Step 1] hotfix/P0-bcrypt-password ──── 紧急修复（~30 min，独立 PR 直合 main）
  │   ├── commit 1: pom.xml 加 spring-security-crypto
  │   ├── commit 2: PasswordCrypto 工具类
  │   ├── commit 3: SysUser.password setter 自动加密
  │   ├── commit 4: AuthServiceImpl.login() BCrypt.matches 替换明文
  │   ├── commit 5: UserFormDTO + ResetPasswordDTO 加密码强度校验
  │   └── commit 6: 一次性迁移脚本（全量明文密码 → BCrypt）
  │
  │   验证：用 admin/123456 登录 → 成功；数据库查 sys_user.password 全是 $2a$ 哈希
  │   PR → Code Review → squash merge 到 main → 立即推远程 + 重启服务生效
  │
  ├── [Step 2] feature/security-hardening-foundation ──── 安全基础加固（~2 h，独立 PR）
  │   ├── commit 1: UserFormDTO 补全校验注解（username @Pattern 等）
  │   ├── commit 2: application.yml Druid 登录保护 + Actuator 端点限制 + 环境变量外置
  │   └── commit 3: SaTokenConfig 移除 .notMatch("/druid/**")
  │
  │   验证：Druid 监控需登录；Actuator 只暴露 health/info/metrics
  │   PR → merge 到 main
  │
  ├── [Step 3] feature/permission-rule-gap ──── 数据权限覆盖补全（~4 h，独立 PR）
  │   ├── commit 1: AgentXRuntimePermissionRule（接管 conversation/memory/file）
  │   ├── commit 2: AgentxSessionPermissionRule（接管 session，通过 conv_id 子查询）
  │   ├── commit 3: BusinessMasterDataPermissionRule（接管 Sakila 主数据，SELF 级别拒绝）
  │   └── commit 4: DataScopeRewriter.RewriteException → 映射 HTTP 403
  │
  │   验证：employee 通过 Chat Agent 查 customer → 被拦截（PermissionRule 拒绝 SELF）
  │   验证：employee 查 agentx_conversation → 只能看到自己 user_id 的
  │   验证：admin / manager 正常全量
  │   PR → merge 到 main（**合并后 Run 一遍所有集成测试**，PermissionRule 是底层改动）
  │
  ├── [Step 4] feature/audit-log-foundation ──── 审计日志底座（~3 h，独立 PR）
  │   ├── commit 1: sys_audit_log 表 DDL
  │   ├── commit 2: AuditLog 注解 + ActionType 枚举
  │   ├── commit 3: AuditLogAspect 切面（AOP）
  │   ├── commit 4: SysAuditLog Entity + Mapper + Service
  │   └── commit 5: AuthController + UserController + RoleController + DeptController + SkillController 加 @AuditLog
  │
  │   验证：登录 → sys_audit_log 有 LOGIN 记录；创建用户 → 有 CREATE 记录；diff_json 有变更字段
  │   PR → merge 到 main
  │
  ├── [Step 5] feature/rbac-readonly ──── RBAC 只读改造（~2 h，独立 PR）
  │   ├── commit 1: 后端 SaTokenConfig 守卫拆分（GET 放行写操作拦截）
  │   ├── commit 2: 前端 common.js 导航菜单改（所有人可见 role/dept/skills，admin 可见 user）
  │   ├── commit 3: role.js + role.html 加 v-if 隐藏增删改按钮
  │   ├── commit 4: dept.js + dept.html 同上
  │   └── commit 5: skills.js + skills.html 同上
  │
  │   验证：同计划书第六节 12 项
  │   PR → merge 到 main
  │
  └── [Step 6] feature/data-admin-phase-{1..5} ──── 数据管理台（5 个 PR，分批合入）
      │
      ├── feature/data-admin-phase-1 ── 审计日志查看台（后端 + 前端）
      │   已有：SysAuditLog Entity + Mapper + AuditLog 切面落库 ✅
      │   新增：SysAuditLogService（分页查询 + 按模块/操作人/时间过滤）
      │         AuditLogController /audit/page GET /audit/{id} GET /audit/export GET
      │         audit.html + audit.js + common.js 导航入口（所有登录用户可见，admin 全局/普通仅自己）
      │         SaTokenConfig 追加 /audit/** 规则（admin GET 放行，非 admin 仅查自己）
      │   ├── commit 1: SysAuditLogService + AuditLogController + 接口 DTO/VO
      │   ├── commit 2: SaTokenConfig 追加 /audit/** 守卫
      │   └── commit 3: audit.html + audit.js + common.js 导航入口
      │   PR → merge 到 main
      │
      ├── feature/data-admin-phase-2 ── AgentX Runtime 后端补全
      │   现有：SessionController/SkillController/FileController 部分接口 ⚠️
      │         CheckdataConversation/CheckdataSession/CheckdataFile Entity + Mapper ✅
      │   新增：ConversationService + ConversationController（/conversations/page + GET/{id}）
      │         SessionService + FileService（补齐 Service 层抽象）
      │         SessionController 增强：分页 + @AuditLog + 按 user_id 自动过滤
      │         FileController 增强：GET /api/files + 分页列表 + @AuditLog + 按 user_id 自动过滤
      │         SkillController 增强：GET /api/skills/{name} 详情 + @AuditLog GET
      │         SaTokenConfig 追加 /conversations/** + /api/files/** + /api/conversation/** 规则
      │   ├── commit 1: Service 层 × 3 + VO/DTO
      │   ├── commit 2: ConversationController 新建 + 现有 Controller 增强
      │   └── commit 3: SaTokenConfig 追加守卫 + 编译验证
      │   PR → merge 到 main
      │
      ├── feature/data-admin-phase-3 ── Sys 关联表完整三层
      │   已有：SysUserRole/SysUserDept/SysUserProfile Entity + Mapper ✅
      │         UserController 有 roles/depts 接口但缺独立 Controller ⚠️
      │   新增：SysUserRoleController /user/{uid}/roles POST /user/{uid}/roles PUT /user/{uid}/roles GET
      │         SysUserDeptController /user/{uid}/depts POST/PUT/GET
      │         UserProfileController /user/profile GET /user/profile PUT（当前登录人，admin 可查他人）
      │         @AuditLog 注解补全所有关联关系变更接口
      │   ├── commit 1: SysUserRoleController + SysUserDeptController + 关联 Service
      │   └── commit 2: UserProfileController + SaTokenConfig + 审计注解
      │   PR → merge 到 main
      │
      ├── feature/data-admin-phase-4 ── 数据权限基础设施
      │   新增：common/datascope/DataScopeInterceptor.java（MyBatis 拦截器自动注入 WHERE 条件）
      │         common/datascope/DataScope.java（自定义注解 @DataScope(field="dept_id")）
      │         common/security/PageSizeLimitInterceptor.java（pageSize 上限 100）
      │         common/serialize/MaskEmailSerializer.java（email 自动脱敏 a***@b.com）
      │         common/serialize/MaskIdCardSerializer.java（身份证自动脱敏 110********1234）
      │         sys/dto/UpdatePasswordDTO.java（校验补 @Size(min=8) + 复杂度正则）
      │   说明：拦截器仅加，不立即启用；由 Phase 5 前端管理页逐步打开
      │   ├── commit 1: DataScopeInterceptor + @DataScope 注解
      │   ├── commit 2: PageSizeLimitInterceptor + MybatisPlusConfig 注册
      │   └── commit 3: MaskSerializer × 2 + 应用到 UserVO + 密码校验 DTO
      │   PR → merge 到 main
      │
      └── feature/data-admin-phase-5 ── AgentX Runtime 前端管理
          新增：sessions.html + sessions.js（会话列表，所有登录用户可见）
                conversations.html + conversations.js（对话历史，所有登录用户可见）
                files.html + files.js（上传文件管理，admin 可删/普通仅看自己）
                common.js 导航入口追加 sessions/conversations/files
                三页面对所有登录用户可见（requireAuth），写操作按钮 v-if="isAdmin" 条件隐藏
          说明：后端 Phase 4 拦截器未启用前，前端先跑通；拦截器由 admin 手工开启
          ├── commit 1: sessions.html + sessions.js
          ├── commit 2: conversations.html + conversations.js
          ├── commit 3: files.html + files.js
          └── commit 4: common.js 导航 + 全量验证
          PR → merge 到 main
```

### 13.3 合并策略

| 分支类型 | 合并方式 | 原因 |
|---------|---------|------|
| hotfix/P0-* | **squash merge** | 紧急修复，保持 main 提交历史干净，合并前必须跑通全量测试 |
| feature/* 安全加固 | **squash merge** | 内部 feature 分支，commit 粒度过细，squash 成一个语义化 commit |
| feature/data-admin-phase-* | **merge commit（no-ff）** | 数据管理台是大模块，保留合并记录便于回溯 |

**squash merge 示例命令：**
```bash
git fetch origin
git checkout main
git pull origin main
git merge --squash hotfix/P0-bcrypt-password
git commit -m "hotfix: BCrypt 密码加密替换明文存储"
git push origin main
```

### 13.4 回滚预案

| 场景 | 操作 |
|------|------|
| P0 密码加密合并后发现登录异常 | git revert <hotfix-P0-merge-commit> → 紧急回滚 → 调试修复后重提 PR |
| PermissionRule 合并后 ExecuteSqlTool 大量被拦 | git revert <step3-merge-commit> → 回滚后调整 PermissionRule 放行范围 |
| 数据管理台前端上线后白屏 | 纯前端改动，不影响后端安全，前端单独 revert 即可 |

**原则：main 永远可部署，任何有问题的合并立即 revert，修复后重走 PR 流程。**

### 13.5 每步合并后的必做动作

```bash
# 1. 拉最新代码
git checkout main && git pull origin main

# 2. 全量编译 + 测试
mvn clean compile -q
mvn test -q

# 3. 启动服务手工冒烟（如果改了 Auth/Druid/SaToken）
# 访问 /auth/login 登录页、/druid/index.html、/actuator/health

# 4. 提交 merge commit 到远程
git push origin main

# 5. 通知下一步可以开始（或部署到生产环境）
```

---

## 十五、Phase 3 权限收紧（前后端对齐） ✅ 已完成

### 15.1 需求背景

用户明确提出三条权限规则：

| # | 规则 | 来源 |
|---|------|------|
| ① | **角色 / 部门**：仅 admin 可增删改，所有登录用户可查看 | 用户口述 |
| ② | **审计日志 / 对话轮次 / 文件管理**：三页仅 admin 可见，非 admin 前端导航入口完全不出现 | 用户口述 |
| ③ | **业务数据表后台**：全新功能，用户需要直接查询业务数据（而不是每次都问大模型），权限后续再定 | 用户口述 |

### 15.2 需求①现状盘点（角色 / 部门权限）

| 层 | 现状 | 结论 |
|----|------|------|
| **后端路由** | SaTokenConfig L56-63：`/sys/role/**` 和 `/sys/dept/**` 都是 GET 放行、写操作强制 admin | ✅ 已达标 |
| **后端 Controller** | RoleController / DeptController 的写方法（POST / PUT / DELETE）已加 `@SaCheckRole("admin")` | ✅ 已达标 |
| **前端导航** | role.html / dept.html 入口对所有登录用户可见 | ⚠️ 符合需求①"可查看" |
| **前端按钮** | role.js / dept.js 用 `isAdmin` 控制新增/编辑/删除按钮显隐 | ✅ 已达标 |

**需求①结论：后端路由 + Controller + 前端按钮全部到位，无需改动。**

### 15.3 需求②现状盘点（三页仅 admin 可见）

| 层 | 现状 | 差距 |
|----|------|------|
| **后端路由** | SaTokenConfig L65-73：`/audit/**`、`/conversations/**`、`/session/**`、`/api/files/**` 都是 **GET 放行所有登录用户** | ❌ 需改为整体 admin |
| **Service 层隔离** | AuditLogService / ConversationLogService / FileLogService 都做了 admin/self 数据隔离 | ✅ 但路由收紧后隔离逻辑变成"多一层保险" |
| **前端导航** | common.js L375-377：三个 navItems **无条件 push**，跟 skills/role/dept 同级 | ❌ 需改为 `if (isAdminUser)` 才加入 |
| **前端 requireAdmin** | common.js L109-117：已有 `requireAdmin()` 守卫函数（非 admin 自动跳回 index.html） | ✅ 可直接复用 |

### 15.4 需求②改动清单（2 个文件，~30 行）

#### 文件 1：SaTokenConfig.java（后端路由收紧）

```
改动前（第 65-73 行）：
  SaRouter.match("/audit/**")         → GET 放行，写 admin
  SaRouter.match("/conversations/**") → GET 放行，写 admin
  SaRouter.match("/session/**")       → GET 放行，写 admin
  SaRouter.match("/api/files/**")     → GET 放行，写 admin

改动后：
  SaRouter.match("/audit/**")         → 整体强制 admin（移除 .notMatch(SaMethodModel.GET)）
  SaRouter.match("/conversations/**") → 整体强制 admin
  SaRouter.match("/session/**")       → 整体强制 admin
  SaRouter.match("/api/files/**")     → 整体强制 admin
```

**核心变化**：把 `.notMatch(SaMethodModel.GET)` 去掉，从 "GET 放行" 变成 "所有请求都要 admin 角色"。

#### 文件 2：common.js（前端导航按角色过滤）

```javascript
// common.js renderHeader() 函数内

// 改动前：无条件加三页入口
navItems.push({ key: 'audit', ... });
navItems.push({ key: 'conversations', ... });
navItems.push({ key: 'files', ... });
if (isAdminUser) {
    navItems.push({ key: 'users', ... });
}

// 改动后：全部归到 isAdminUser 块内
if (isAdminUser) {
    navItems.push({ key: 'audit', ... });
    navItems.push({ key: 'conversations', ... });
    navItems.push({ key: 'files', ... });
    navItems.push({ key: 'users', ... });
}
```

**额外防线**：三个目标页面自身的 JS 入口（audit.js / conversations.js / files.js）setup 里把 `requireAuth()` 改为 `requireAdmin()`，即使非 admin 手动输入 URL 也会被踢回主页。

### 15.5 Phase 3 Commit 粒度

| # | Commit | 内容 | 文件 |
|---|--------|------|------|
| 1 | `feat(guard): SaTokenConfig /audit /conversations /session /files 整体强制 admin` | 移除 .notMatch(GET) | SaTokenConfig.java |
| 2 | `feat(nav): 审计/对话/文件三页导航入口仅 admin 可见` | renderHeader 条件化 + 页面 requireAuth→requireAdmin | common.js + audit.js + conversations.js + files.js |

### 15.6 Phase 3 权限矩阵（收紧后）

> ✅ **已完成 Commit**: 98ef8a4 merge + 61c151b SaTokenConfig + 330059c 前端守卫
> 
> **踩坑记录**（合并后发现，非漏洞）：
> /api/files/upload 只有 POST handler，无 GET handler。Spring MVC 在 DispatcherServlet 找不到匹配 Controller 方法时，SaInterceptor.preHandle() 根本不会被调用 → GET /api/files/upload 返回 HTTP=200 code=500（Request method not supported）。
> 这不是漏洞：有效端点 GET /api/files / POST /api/files/upload / GET /api/files/{fileId}/preview 全部被正确拦截返回 401。SaTokenConfig 路由规则本身正确。
> 
> **验证命令**：未登录状态直接调用 → 有效端点 401，无效端点 HTTP 200 但 code=500（Spring 业务层错误，非权限绕过）。


| 路径 | 非 admin 登录 | admin |
|------|--------------|-------|
| `/sys/role/**` GET | ✅ 可看 | ✅ 可看 |
| `/sys/role/**` 写 | ❌ 403 | ✅ |
| `/sys/dept/**` GET | ✅ 可看 | ✅ 可看 |
| `/sys/dept/**` 写 | ❌ 403 | ✅ |
| `/audit/**` **全部** | ❌ 403 | ✅ |
| `/conversations/**` **全部** | ❌ 403 | ✅ |
| `/session/**` **全部** | ❌ 403 | ✅ |
| `/api/files/**` **全部** | ❌ 403 | ✅ |
| 前端导航入口 | 看不到 audit/conv/files/users | 全部可见 |

---

## 十六、Phase 4 业务数据表后台（全新功能） ✅ 已完成

### 16.1 需求背景

现有项目只有一条数据获取路径：**用户提问 → Agent LLM → SQL 生成 → 执行 → 返回**。这导致：
- 不相信 LLM 生成 SQL 的准确性时，无从核对
- 想快速看一眼"某客户下了哪些订单"都必须走完整对话流程
- 运维/数据分析师无法直接浏览业务表

**新增"业务数据表后台"**：让用户像看 MySQL Workbench 一样直接查询业务表。权限后续由用户自行设置。

### 16.2 现有业务表盘点（MySQL checkdata_agent）

排除 `sys_*` 系统表和 `agentx_*` Runtime 表后，Sakila 业务表共 **15 张**：

| 表名 | 中文含义 | 行数级 | 关联 |
|------|---------|--------|------|
| actor | 演员 | ~200 | film_actor |
| address | 地址 | ~600 | city, customer |
| category | 分类 | ~16 | film_category |
| city | 城市 | ~600 | country, address |
| country | 国家 | ~100 | city |
| customer | 客户 | ~600 | address, rental, payment |
| film | 电影 | ~1000 | film_actor, film_category, inventory |
| film_actor | 电影-演员关联 | ~5000 | film, actor |
| film_category | 电影-分类关联 | ~1000 | film, category |
| film_text | 电影全文 | ~1000 | film |
| inventory | 库存 | ~4500 | film, store, rental |
| language | 语言 | ~6 | film |
| payment | 支付 | ~16000 | customer, rental, staff |
| rental | 租凭 | ~16000 | inventory, customer, staff, payment |
| store | 商店 | ~2 | staff, inventory |

### 16.3 设计方案

**核心思路**：一个通用 Controller + 一个动态 SQL 查询 Service，前端一个通用表格组件。

#### 后端

| 新增 | 路径 | 方法 | 说明 |
|------|------|------|------|
| `TableQueryController.java` | GET `/data/tables` | listTables() | 返回可查询的业务表名白名单 + 中文名 + 行数 |
| | GET `/data/{table}/schema` | getSchema() | 返回某表的列信息（列名/类型/是否可空/是否主键） |
| | GET `/data/{table}/rows` | pageQuery() | **核心**：按表名 + 分页 + 可选关键字搜索查询数据 |
| | GET `/data/{table}/export` | exportCsv() | 导出单表 CSV（上限 50000 行） |

**安全红线**：
- ⚠️ **表名白名单**：Service 层硬编码允许查询的表名集合（仅 Sakila 15 张 + 后续新增），**永远不能用用户传的表名直接拼接 SQL**
- ⚠️ **列名白名单**：动态 SELECT 时列名也从 schema 元数据取，用户只能在已知列名中选
- ⚠️ **固定限制**：单页最多 200 行 + 总导出上限 50000 行 + 禁止 JOIN/SUBQUERY/UNION（只允许单表 SELECT ... WHERE ... LIMIT）
- ⚠️ **禁 DDL / 禁写**：整个 Controller 只有 GET 方法，SaTokenConfig 也只放行 GET，天然不接受写操作

**核心 Service 逻辑伪代码**：
```java
// TableQueryService.pageQuery()
public PageResult<Map<String, Object>> pageQuery(String table, TableQueryDTO dto) {
    // 1. 表名白名单校验
    if (!ALLOWED_TABLES.contains(table)) throw new ForbiddenException("表名不在白名单内");
    
    // 2. 列名白名单校验（如果用户指定了 columns）
    List<String> allColumns = schemaCache.getColumns(table);
    List<String> selectCols = dto.columns == null ? allColumns : validateColumns(dto.columns, allColumns);
    
    // 3. 构建安全 SQL（字符串拼接仅限白名单内标识符）
    StringBuilder sql = new StringBuilder("SELECT ");
    sql.append(String.join(", ", selectCols));  // 已校验的白名单列名
    sql.append(" FROM ").append(table);          // 已校验的白名单表名
    
    if (dto.keyword != null) {
        // keyword 模糊搜索所有字符串列，用 PreparedStatement 参数化
        sql.append(" WHERE ").append(buildKeywordClause(allColumns));
    }
    
    sql.append(" LIMIT ? OFFSET ?");  // 数值直接参数化
    
    // 4. JdbcTemplate.queryForList(sql, args)
    // 5. 包装 PageResult 返回
}
```

#### 前端

| 新增 | 说明 |
|------|------|
| `data.html` | 业务数据表后台主页面，左侧表选择列表 + 右侧表格区 |
| `js/data.js` | Vue 3 组件：表列表加载 / schema 加载 / 分页查询 / 关键字搜索 / CSV 导出 |
| `css/data.css` | 左右两栏布局样式，表格 zebra 条纹 + 外键列高亮 |
| `common.js` | renderHeader 里导航追加"业务数据"入口（先所有登录用户可见，权限待定） |

**页面布局**：
```
┌──────────────────────────────────────────────────┐
│  🔍 [搜索表名...]          业务数据表后台       │
├─────────────┬────────────────────────────────────┤
│ 📋 表列表    │  表名: film  共 1000 行            │
│             │  ─────────────────────────────── │
│ ▶ film      │  [🔎 关键字搜索____] [导出CSV]   │
│   actor     │  ─────────────────────────────── │
│   category  │  │ID│标题│描述│年份│评级│...│    │
│   customer  │  │1 │ACADEMY DINOSAUR│...│2006│PG│ │
│   rental    │  │2 │...             │...│    │  │
│   payment   │  ─────────────────────────────── │
│   ...       │          < 1 2 3 4 5 >            │
└─────────────┴────────────────────────────────────┘
```

### 16.4 改动文件清单

#### 后端新增（3 个文件）

| 文件 | 位置 | 行数估计 |
|------|------|---------|
| `TableQueryController.java` | `src/main/java/com/checkdata/agent/sys/controller/TableQueryController.java` | ~60 |
| `TableQueryService.java` | `src/main/java/com/checkdata/agent/sys/service/TableQueryService.java` | ~180 |
| `TableQueryDTO.java` | `src/main/java/com/checkdata/agent/sys/dto/TableQueryDTO.java` | ~30 |

#### 后端修改（1 个文件）

| 文件 | 改动 |
|------|------|
| `SaTokenConfig.java` | 追加 `/data/**` 守卫（先放行所有登录用户，权限后续收紧） |

#### 前端新增（3 个文件）

| 文件 | 说明 |
|------|------|
| `data.html` | 业务数据表后台页面骨架（左右两栏 + Vue 3 挂载） |
| `js/data.js` | 表列表加载 → schema 缓存 → 分页查询 → 关键字搜索 → CSV 导出 |
| `css/data.css` | sidebar 表选中高亮 + 表格 zebra 条纹 + 外键列 border-left 强调色 |

#### 前端修改（1 个文件）

| 文件 | 改动 |
|------|------|
| `common.js` | renderHeader 追加 `{ key: 'data', href: 'data.html', icon: 'fa-database', text: '业务数据' }`（先所有登录用户可见，权限后续调整） |

### 16.5 Phase 4 Commit 粒度

| # | Commit | 内容 | 文件 |
|---|--------|------|------|
| 1 | `feat(data): TableQueryService + DTO - 表名白名单 + 列名白名单 + 动态SQL` | 核心 Service | TableQueryService.java + TableQueryDTO.java |
| 2 | `feat(data): TableQueryController - listTables / getSchema / pageQuery / exportCsv + SaTokenConfig 守卫` | Controller | TableQueryController.java + SaTokenConfig.java |
| 3 | `feat(frontend): data.html + data.js + data.css + common.js 导航入口` | 前端完整实现 | 3 新文件 + common.js |

### 16.6 安全红线再强调

### 16.7 🐛 上线后紧急修复：DataSourceConfig

> ✅ **已完成 Commit**: 9ad434d
> 
> **根因**：Spring AI PgVector Starter 在 PgVectorConfig 中注册了一个 JdbcTemplate Bean（名字 pgVectorJdbcTemplate）。Spring Boot JdbcTemplateAutoConfiguration 上有 @ConditionalOnMissingBean(JdbcTemplate.class)，容器中已存在 JdbcTemplate Bean → **MySQL JdbcTemplate 根本没被创建**。
> TableQueryService 注入到了 pgvector 的 JdbcTemplate → 启动时所有 15 张表白名单 skip table xxx: bad SQL grammar（PG 语法查不到 MySQL 表）。
> 
> **修复**（1 新文件 + 1 修改，共 ~30 行）：
> `java
> // 新增 DataSourceConfig.java
> @Configuration
> public class DataSourceConfig {
>     @Bean(name = jdbcTemplate)
>     public JdbcTemplate jdbcTemplate(DataSource dataSource) {
>         return new JdbcTemplate(dataSource);  // Spring Boot 自动配置的 MySQL DataSource
>     }
> }
> 
> // TableQueryService.java 注入改为 @Qualifier(jdbcTemplate)
> public TableQueryService(
>         @Qualifier(jdbcTemplate) JdbcTemplate jdbc,
>         DataSource dataSource) { ... }
> `
> 
> **为什么 DataSource 没被抢占？** PgVectorConfig 只注册了 JdbcTemplate，DataSourced 仍由 Spring Boot 的 HikariAutoConfiguration 自动配置 → JDBC MetaData 查询（loadColumns()）一直正常，只是 SQL 执行走了 pgvector。
> 
> **通用解法**（如果以后再遇到同名 Bean 冲突）：
> `ash
> # 在 application.yml 排除冲突的 auto-configuration
> spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.JdbcTemplateAutoConfiguration
> `

---

## 十七、Phase 5 业务数据表权限分层（L2 路由级 + L3 配置表） ✅ 已完成

### 17.1 需求背景

用户原需求「权限后续再定」。现在明确为：4 角色 admin / manager / analyst / employee，analyst / employee 无导出权限。同时保留未来灵活调整空间（表级、列级、行级）。

### 17.2 设计：三层递进

| 层级 | 实现 | 粒度 | 说明 |
|------|------|------|------|
| **L2 路由级** | SaTokenConfig /data/** 拆分为查询 + 导出各自守卫 | 路由 | 查询 /data/tables /data/*/schema /data/*/rows → checkLogin()<br>导出 /data/*/export → checkRole('admin') |
| **L3 配置表** | sys_data_table_permission | role × table | 4 角色 × 15 表 = 60 行，字段 can_query / can_export<br>@PostConstruct 加载到 
olePermCache |
| **Service 层** | TableQueryService listTables 过滤 + getSchema/pageQuery/export 运行时校验 | 方法 | listTables() 按当前用户角色过滤可见表<br>canQuery(table) / canExport(table) 不满足抛 SecurityException |

### 17.3 改动文件清单

| 文件 | 改动 | 行数 |
|------|------|------|
| config/SaTokenConfig.java | /data/** 拆分为 checkLogin + /data/*/export checkRole(admin) | +7 -1 |
| sys/service/TableQueryService.java | 新增 
olePermCache + loadPermCache() + canQuery/Export + Service 层校验 + DataTablePerm 内部类 | +82 -5 |
| 
esources/static/js/data.js | canExportSelected computed + exportCsv 前置检查 | +9 -1 |
| 
esources/static/data.html | 导出按钮 -if=canExportSelected | +1 |
| MySQL DDL | 新建 sys_data_table_permission 表 + 60 行初始数据 | 0 文件（SQL 执行） |

### 17.4 初始权限数据

`sql
INSERT IGNORE INTO sys_data_table_permission (role_code, table_name, can_query, can_export)
SELECT r.code, t.table_name,
    CASE WHEN r.code IN ('admin','manager') THEN 1 ELSE 1 END,
    CASE WHEN r.code IN ('admin','manager') THEN 1 ELSE 0 END
FROM sys_role r CROSS JOIN (
    SELECT 'actor' table_name UNION ALL SELECT 'address' ... /* 15 张表 */
) t WHERE r.code IN ('admin','manager','analyst','employee');
`

| 角色 | 可见表 | 查询 | 导出 |
|------|--------|------|------|
| admin | 15 | ✅ | ✅ |
| manager | 15 | ✅ | ✅ |
| analyst | 15 | ✅ | ❌ |
| employee | 15 | ✅ | ❌ |

### 17.5 灵活调整（后续可直接改表）

`sql
-- 只让 employee 看 3 张表
UPDATE sys_data_table_permission SET can_query=0
  WHERE role_code='employee' AND table_name NOT IN ('actor','film','customer');

-- 让 analyst 也能导出
UPDATE sys_data_table_permission SET can_export=1 WHERE role_code='analyst';
`

改完重启应用生效（@PostConstruct 重新加载缓存）。

### 17.6 Commit 粒度

`
feature/phase5-data-permission ──── Phase 5 权限收紧（1 commit，no-ff merge）
  │
  └── commit: feat(phase5): SaTokenConfig export admin + TableQueryService sys_data_table_permission 缓存校验 + 前端导出按钮 v-if canExport
      改动：4 个文件（上面 17.3 清单） + MySQL 执行 DDL
`

### 17.7 Phase 5 验收矩阵

`
[admin]    GET /data/actor/export → HTTP=200 CSV BOM ✅
[analyst]  GET /data/actor/export → HTTP=403 无权限 ✅
[employee] GET /data/actor/export → HTTP=403 无权限 ✅
[analyst]  GET /data/tables       → code=200 canExport=False ✅
[employee] GET /data/tables       → code=200 canExport=False ✅
`



> **为什么不能让用户直接传 SQL？**
> 这是 Text2SQL Agent 的核心护城河。业务数据表后台是**只读浏览**，永远不做"用户写 SQL 执行"。如果要动态查询，也必须把 WHERE 条件限定在白名单列 + 参数化值。
>
> | 危险模式 | 安全替代 |
> |---------|---------|
> | `SELECT * FROM ${table}` | 表名硬编码白名单 + switch 分发 |
> | `WHERE ${col} LIKE '%${kw}%'` | 列名白名单 + keyword 用 PreparedStatement 参数 |
> | 支持 JOIN / UNION / 子查询 | 仅支持单表 SELECT + 可选 WHERE + ORDER BY + LIMIT |
> | 不限制返回行数 | 每页 ≤200 行 + 总导出 ≤50000 行 |

---

---

## 十八、Phase 6 Bug 修复：业务数据表返回 + 历史对话按用户隔离

### 18.1 问题描述

| # | 现象 | 根因 |
|---|------|------|
| ① | 业务数据表页面跳走后回不来，和角色/部门页风格不一致 | 当前是 MPA 多页面跳转架构：index.html / role.html / dept.html / **data.html 各自独立**。data.html 还多了一套 da-data-sidebar 左侧表列表，和其他页面布局风格完全不同，用户感知是进入了另一个系统 |
| ①' | 无匹配表，看不到数据 | sys_data_table_permission 表初始数据不全 / can_query=0 / 前端空数组无友好提示 |
| ② | 历史对话不按用户隔离 | **双根因**：(a) /session/** 被 Phase 3 守卫为 admin-only；(b) Agent 框架写 checkdata_conversation 时未注入 user_id |

#### 当前布局对比

`
index.html（聊天）:  da-header-host + da-sidebar(会话列表) + da-main(聊天区)
role.html（角色）:   da-header-host + da-role-main（单区，无侧边栏）      ← 干净统一
dept.html（部门）:   da-header-host + da-dept-main（单区，无侧边栏）      ← 干净统一
data.html（数据）:   da-header-host + da-data-sidebar(表列表) + da-data-content ← 多了独立 sidebar，风格断裂 ❌
`

#### 修复方向

| 路线 | 内容 | 改动量 | 体验 |
|------|------|--------|------|
| **路线 A（推荐）统一布局** | data.html 去掉 da-data-sidebar，表列表改为页面顶部卡片网格 / 下拉选择器，和 role.html / dept.html 风格对齐 | 中（~300 行 CSS/HTML 调整） | 统一干净 |
| 路线 B（彻底 SPA 化） | 所有模块合并到 index.html，用 Vue v-if 切换视图 | 巨大（重构全部页面） | 最佳 |

**选择路线 A**：SPA 化是架构大改，路线 A 改动量可控且能解决核心体验问题——让 data.html 看起来和 role/dept 是同一个系统里的页面，不需要返回按钮（顶部导航栏随时切）。

### 18.2 根因深挖（代码级）

#### 问题① 导航 / 返回

`
common.js:369-381 navItems 构造:
  navItems = [chat, skills, role, dept, data]   ← 所有登录用户可见
  if (isAdminUser) navItems.push(audit, conversations, files, users)

→ 理论上所有登录用户都能看到 chat/skills/role/dept/data 5 个入口
→ data.html 页面 active='data' 标记应该正确高亮
→ 仍需要补：data.html 页面顶部独立返回聊天快捷按钮（<button onclick=history.back()>）
`

#### 问题② 历史对话隔离

`
SaTokenConfig (Phase 3 收紧):
  SaRouter.match('/session/**').checkRole('admin')
  → 所有 /session/* 端点 admin-only，非 admin 的 chat.js 调 /session/list → 403

SessionService.listConversations:
  .eq(CheckdataConversation::getUserId, currentUserId)
  → 但 Agent 框架运行时写入 checkdata_conversation 时 userId=null/空字符串
  → 所有用户都查不到自己的会话（total>0 但 items=0）

CheckdataSession (agentx_session):
  → 表结构只有 conversation_id，无 user_id 字段
  → 但这不是问题：agentx_session 是消息体存储，conversation 归属由 checkdata_conversation.user_id 决定
`

### 18.3 修复方案

#### Fix 1：SaTokenConfig 路由调整（~5 行）

`java
// /session/** 拆分为：
SaRouter.match(/session/list).checkLogin();                          // 所有人可查自己的
SaRouter.match(/session/{conversationId}).checkLogin();             // 详情，Service 层再校验归属
SaRouter.match(SaRouter.match(/session/**).notMatch(/session/list).notMatch(/session/))
        .checkRole(admin);                                          // 删除等写操作 admin
`

#### Fix 2：SessionService / ConversationLogService 双重校验归属

- getConversation(id)：查到 conversation 后 **校验 conversation.userId == StpUtil.getLoginId()**，不是本人 → 返回 null
- loadOriginalMessages()：当前逻辑已依赖 conversationId 归属（因为 getConversation 会过滤），无需额外改
- 需加一个 **admin 豁免**：admin 可看所有人的会话（用于 conversations.html 审计页面）

#### Fix 3：Agent 运行时注入 userId

这是核心修复。Agent 框架（Agentx / Spring AI Agent）在执行时需要知道当前登录用户。方案：

`java
// 方案 A：Sa-Token 在线程上下文传递（推荐）
// 在 Agent 入口 Controller 里，把当前 userId 放进 ThreadLocal
StpUtil.getLoginIdAsString() → 注入到 Agent 执行上下文

// 方案 B：MCP 工具调用时传递（当前架构）
// 已有 AuthService.getCurrentUserIdOrNull()
// 让 Agent 在持久化 conversation 时调用 authService 获取当前用户

// 方案 C（兜底）：在 CheckdataConversationListener / AgentStreamCallback 中
// 拦截 conversation 保存事件，用当前请求的 SaToken 上下文补写 userId
`

**具体实现**：新增一个 ConversationUserIdInterceptor（HandlerInterceptor），把 StpUtil.getLoginIdAsString() 写入 request attribute。然后在 Agent 框架的 CheckdataConversation 保存回调里读取这个值，填入 userId 字段。

#### Fix 4：data.html 统一布局（~300 行，路线 A）

**核心改动**：去掉 da-data-sidebar 左侧表列表，改为页面顶部卡片网格 / Tab 标签页。

`
之前 data.html 布局:
┌─────────────────────────────────┐
│ da-header-host (导航栏)          │
├──────────────┬──────────────────┤
│ da-data-      │ da-data-content  │
│ sidebar       │ (schema + 表格)  │
│ (表列表+搜索) │                  │
└──────────────┴──────────────────┘

之后（统一风格，和 role.html 一致）:
┌─────────────────────────────────┐
│ da-header-host (导航栏)          │
├─────────────────────────────────┤
│ da-data-main                     │
│  ┌─ 表选择卡片网格 ─────────────┐│
│  │ 📋actor  📋film  📋customer  ││  ← 顶部表名卡片点击切换
│  └───────────────────────────────┘│
│  ┌─ 查询区 ────────────────────┐│
│  │ keyword 搜索框 + 查询/导出   ││
│  └───────────────────────────────┘│
│  ┌─ Schema 提示 chips ──────────┐│
│  └───────────────────────────────┘│
│  ┌─ 数据表格 ──────────────────┐│
│  └───────────────────────────────┘│
└─────────────────────────────────┘
`

| 改动 | 位置 | 内容 |
|------|------|------|
| 去掉 sidebar | data.html | 删除 <aside class="da-data-sidebar"> 整块 + da-data-layout 外层 flex 容器 |
| 表选择卡片网格 | data.html | 新增 <div class="da-table-grid"> 展示表名卡片，点击选中高亮 |
| 空表提示 | data.js | tables.value.length === 0 → 显示当前角色暂无业务数据表访问权限友好提示 |
| 关键词搜索移入顶部 | data.html | keyword 搜索框从 sidebar 移入顶部查询区，和 role.html 的搜索风格统一 |

### 18.4 改动文件清单

| 文件 | 改动 | 行数 |
|------|------|------|
| config/SaTokenConfig.java | /session/** 拆分为 list/detail checkLogin + 写操作 admin | +5 -3 |
| service/SessionService.java | 所有方法加 admin 豁免（admin 可看所有人）+ userId 归属校验 | +20 -5 |
| sys/service/ConversationLogService.java | list/detail admin 豁免（已有 admin 判断，检查完整性） | 补 5 行 |
| **新增** uth/ConversationUserIdBridge.java | Agent 执行时从 SaToken 上下文桥接 userId 到 conversation 保存 | ~50 行 |
| 
esources/static/data.html | 去掉 da-data-sidebar + 改为顶部卡片网格表选择 + 统一 role.html 风格布局 | ~-80/+120 |
| 
esources/static/js/data.js | loadTables 空表友好提示 + 表选择卡片点击事件 + keyword 搜索位置调整 | ~+30 |
| 
esources/static/css/data.css | 去掉 sidebar 样式 + 新增卡片网格样式 + 响应式调整 | ~-100/+150 |
| MySQL DDL | 修复 checkdata_conversation 历史数据的 user_id（UPDATE ... JOIN sys_user） | SQL |

### 18.5 Commit 粒度

`
feature/phase6-bugfix-session-isolation ──── Phase 6 Bug 修复（2-3 commit）
  │
  ├── commit 1: fix(session): SaTokenConfig /session/** 拆分 + SessionService admin 豁免 + userId 归属校验
  │   文件：SaTokenConfig.java + SessionService.java + ConversationLogService.java
  │   内容：路由从 admin-only 改为查询 checkLogin + 写操作 admin + admin 可看所有人 + 本人校验
  │
  ├── commit 2: fix(session): ConversationUserIdBridge 注入 Agent 框架 conversation.userId
  │   文件：新增 ConversationUserIdBridge.java + SessionService.java（写入点）
  │   内容：拦截 Agent conversation 持久化事件 → 从 SaToken 取当前登录用户 → 注入 userId
  │
  └── commit 3: fix(frontend): data.html 统一 role.html 风格布局 - 去掉 da-data-sidebar + 顶部卡片网格表选择 + 空表友好提示
      文件：data.html + js/data.js
      内容：返回聊天按钮 + 当前角色暂无权限空态 + canExport=false 首次 toast
`

### 18.6 验收矩阵

| # | 场景 | 预期 |
|---|------|------|
| ① | admin 登录 → 点导航栏业务数据 → data.html | 布局和 role.html 风格统一（header + main 单区）✅ |
| ①' | data.html 顶部表卡片网格 | 显示 15 张表，点击高亮选中 ✅ |
| ② | analyst 登录 → data.html 顶部表卡片 | 正常显示 15 张表 ✅ |
| ②' | employee 登录 → sys_data_table_permission 全 can_query=0 → data.html | 显示当前角色暂无业务数据表访问权限友好提示 ✅ |
| ③ | analyst 登录 → 点新对话问一句 → 再点历史记录下拉 | 能看到自己的对话 ✅ |
| ③' | analyst 登录 → 历史记录里打开别人的 conversationId | 返回 null / 404（不是本人的看不到）✅ |
| ③'' | admin 登录 → 打开 conversations.html → 看所有人的对话 | 正常 ✅（admin 豁免） |
| ④ | 新注册用户 → 登录 → 开始对话 → checkdata_conversation 表里 | user_id 字段 = 该用户 ID ✅ |

### 18.7 历史数据补救

`sql
-- 把 checkdata_conversation 里 user_id 为空的历史记录关联到一个默认用户（或重新触发）
-- 方案 A：关联到 admin（保守做法，不丢数据）
UPDATE checkdata_conversation c
JOIN sys_user u ON u.username = 'admin'
SET c.user_id = CAST(u.id AS CHAR)
WHERE c.user_id IS NULL OR c.user_id = '';
`

## 十九、执行计划

### 19.1 前置条件：清理 main 分支

```bash
# 确认 main 干净
git checkout main
git pull origin main
git status   # 必须显示 "nothing to commit, working tree clean"
git log --oneline -3   # 最新应该是 Step6 Phase3-5 合并后的 hotfix

# 确认所有远程分支已同步
git fetch origin --prune
```

### 19.2 分支命名规范

| 类型 | 格式 | Phase 3/4 对应 |
|------|------|---------------|
| feature（权限收紧） | `feature/phase3-permission-tighten` | ✅ 本次 Phase 3 |
| feature（新功能模块） | `feature/phase4-data-table-admin` | ✅ 本次 Phase 4 |

### 19.3 详细分支 → Commit → 合并

```
main (HEAD) ──────────────────────────────────────────────────────────────── (始终 stable，可部署) ✅ 当前 HEAD=0c58b4a
  │
  ├── [Phase 3] feature/phase3-permission-tighten ──── 权限收紧（15 min，2 commit，no-ff merge）
  │   │
  │   ├── commit 1: feat(guard): SaTokenConfig /audit /conversations /session /api/files 整体强制 admin ✅ 61c151b
  │   │   文件：config/SaTokenConfig.java
  │   │   改动：4 条 SaRouter.match() 移除 .notMatch(SaMethodModel.GET)
  │   │
  │   └── commit 2: feat(nav): 审计/对话/文件三页导航入口仅 admin 可见 ✅ 330059c
  │       文件：static/js/common.js + static/js/audit.js + static/js/conversations.js + static/js/files.js
  │       改动：
  │         - common.js renderHeader() 把 audit/conversations/files navItems 归到 if (isAdminUser) 块
  │         - audit.js / conversations.js / files.js setup 内 requireAuth() → requireAdmin()
  │
  │   验证步骤（合并前）：
  │     ① admin 登录 → 导航栏全入口可见 → 正常浏览所有页面
  │     ② 非 admin 登录 → 导航栏看不到 audit/conv/files/users → role/dept 可见但按钮灰/隐藏
  │     ③ 非 admin curl GET /audit/page → HTTP 403
  │     ④ 非 admin 手动输入 audit.html URL → 被 requireAdmin 跳回 index.html
  │     ⑤ mvn clean compile 零错误
  │
  │   合并：
  │     git checkout main && git pull && git merge --no-ff feature/phase3-permission-tighten -m "Merge Phase3: 权限收紧"
  │     git push origin main
  │
  └── [Phase 4] feature/phase4-data-table-admin ──── 业务数据表后台（2-3 h，3 commit，no-ff merge）
      │
      ├── commit 1: feat(data): TableQueryService + TableQueryDTO - 表名白名单 + 列名白名单 + 动态SQL ✅ 32abac1
      │   文件：sys/service/TableQueryService.java（新增）+ sys/dto/TableQueryDTO.java（新增）
      │   内容：
      │     - ALLOWED_TABLES 硬编码 15 张 Sakila 业务表名 + 中文名 + 行数
      │     - validateTable() / validateColumns() 白名单校验
      │     - getTableSchema() / getTableRowCount() JdbcTemplate 查询 INFORMATION_SCHEMA
      │     - pageQuery() 动态 SQL 构建（白名单表名 + 白名单列名 + 参数化 keyword + LIMIT/OFFSET）
      │     - exportCsv() 分页累积 + 上限 50000 行 + CSV 格式（含 BOM）
      │
      ├── commit 2: feat(data): TableQueryController - listTables / getSchema / pageQuery / exportCsv + SaTokenConfig 守卫 ✅ 11e4d3d
      │   文件：sys/controller/TableQueryController.java（新增）+ config/SaTokenConfig.java（追加）
      │   内容：
      │     - GET /data/tables → 返回白名单表名 + 中文含义 + 行数
      │     - GET /data/{table}/schema → 返回列元数据
      │     - GET /data/{table}/rows → 核心分页接口
      │     - GET /data/{table}/export → CSV 下载
      │     - SaTokenConfig 追加 /data/** 守卫（先放行所有登录用户，权限后续调整）
      │
      └── commit 3: feat(frontend): data.html + data.js + data.css + common.js 导航入口 ✅ 91713da
          文件：data.html（新增）+ js/data.js（新增）+ css/data.css（新增）+ js/common.js（追加）
          内容：
            - data.html：左右两栏布局 + Vue 3 挂载 + FontAwesome + 主题初始化
            - data.js：表列表加载 → schema 缓存 → 点击表触发 rows 查询 → 分页组件 → CSV 导出按钮
            - data.css：sidebar 表选中高亮 + 表格 zebra 条纹 + 外键列 border-left 强调色
            - common.js renderHeader() 追加 { key: 'data', href: 'data.html', icon: 'fa-database', text: '业务数据' }
              （先所有登录用户可见，权限后续由用户自行收紧）
      │
      验证步骤（合并前）：
        ① 导航栏出现"业务数据"入口
        ② GET /data/tables → 返回 15 张表
        ③ GET /data/film/schema → 返回列元数据
        ④ GET /data/film/rows?keyword=ACADEMY → WHERE 正确执行，返回 ACADEMY DINOSAUR
        ⑤ GET /data/unknown_table/rows → 403 Forbidden（白名单拦截）
        ⑥ GET /data/film/export → 下载 CSV，Excel 打开无乱码，行数 ≤50000
        ⑦ 翻页测试：page=1/size=20 → page=2 → 数据不重复
        ⑧ 前端页面：左侧点 film → 右侧表格加载 → zebra 条纹正常
        ⑨ 前端关键字搜索 → 实时过滤 + 总数更新
        ⑩ mvn clean compile 零错误
      │
      合并：
        git checkout main && git pull && git merge --no-ff feature/phase4-data-table-admin -m "Merge Phase4: 业务数据表后台"
        git push origin main ✅ 已完成

  └── [Phase 5] feature/phase5-data-permission ──── 业务数据表权限分层 ✅ 已完成
      │
      └── commit: feat(phase5): SaTokenConfig export admin + sys_data_table_permission 缓存 + 前端 v-if canExport ✅ a221971
          验证: admin export=200 CSV | analyst/employee export=403 ✅

      合并：
        git merge --no-ff feature/phase5-data-permission -m "Merge Phase5: 权限分层"
        git push origin main ✅ 已完成

  └── [Phase 6] feature/phase6-bugfix-session-isolation ──── Bug 修复（30 min，3 commit，no-ff merge）
      │
      ├── commit 1: fix(session): SaTokenConfig /session/** 拆分 + SessionService admin 豁免 + userId 归属校验
      ├── commit 2: fix(session): ConversationUserIdBridge 注入 Agent conversation.userId
      └── commit 3: fix(frontend): data.html 返回聊天按钮 + data.js 空表友好提示

      合并：
        git checkout main && git merge --no-ff feature/phase6-bugfix-session-isolation -m "Merge Phase6: Bug 修复"
        git push origin main
```

### 19.4 合并策略

| 分支 | 合并方式 | 原因 |
|------|---------|------|
| feature/phase3-permission-tighten | **merge commit（--no-ff）** | 跟之前 Phase 1-5 保持一致，保留合并记录便于回溯 |
| feature/phase4-data-table-admin | **merge commit（--no-ff）** | 新功能模块，commit 粒度（Service → Controller → 前端）清晰，no-ff 保留完整合并链 |

```bash
# 标准合并流程（每次都走一遍）
git checkout main
git pull origin main
git merge --no-ff <branch-name> -m "Merge Phase X: <描述>"
git push origin main

# 合并后必做验证
mvn clean compile -q
```

### 19.5 回滚预案

| 场景 | 操作 |
|------|------|
| Phase 3 合并后非 admin 登录报 403 太多 | `git revert <phase3-merge-commit>` → 回滚后调整导航逻辑（可能是 SaTokenConfig 守卫范围过宽） |
| Phase 4 合并后 TableQueryController 注入失败 | `git revert <phase4-merge-commit>` → 检查 @RestController 注解 + Service Bean 扫描 |
| Phase 4 前端 data.html 白屏 | 纯前端改动，不影响后端安全。`git revert <phase4-merge-commit>` 后单独修复（大概率是 Vue 未正确引入或 setup 作用域问题） |
| 白名单校验被绕过（发现新 SQL 注入） | 立即 `git revert` + 在 Service 层加更严格的标识符正则校验 |

**原则：main 永远可部署，任何有问题的合并立即 revert，修复后重走分支流程。**

### 19.6 每步合并后的必做动作

```bash
# 1. 拉最新 + 合并
git checkout main && git pull origin main && git merge --no-ff <branch> -m "..."

# 2. 全量编译
mvn clean compile -q

# 3. 全量测试
mvn test -q

# 4. 启动服务手工冒烟

# 5. 推送远程
git push origin main

# 6. 通知下一步可以开始（或部署到生产环境）
```

### 19.7 Commit 消息规范

| 前缀 | 说明 | 示例 |
|------|------|------|
| `feat(guard):` | 后端路由守卫 / 权限规则 | `feat(guard): SaTokenConfig /audit 整体强制 admin` |
| `feat(nav):` | 前端导航 / 鉴权守卫 | `feat(nav): audit/conversations/files 仅 admin 可见` |
| `feat(data):` | 业务数据表后台相关 | `feat(data): TableQueryService 白名单 + 动态SQL` |
| `fix(js):` | 前端 JS bug 修复 | `fix(js): data.js setup 作用域错误` |
| `docs:` | 文档更新 | `docs: 计划书 Phase3/4 补充` |

**commit 消息格式**：`<type>(<scope>): <中文描述>`，scope 小写，描述具体到改动内容。

### 19.8 执行顺序

| 顺序 | 阶段 | 分支 | 预估耗时 | 依赖 |
|------|------|------|---------|------|
| **先** | Phase 3 权限收紧 | `feature/phase3-permission-tighten` | 15 分钟 | 无（纯配置 + 前端改动） |
| **后** | Phase 4 业务数据表后台 | `feature/phase4-data-table-admin` | 2-3 小时 | Phase 3 完成（保证导航栏干净） |

### 19.9 验收清单

**Phase 3 验收**：
- [ ] 非 admin 登录后，导航栏看不到"审计日志 / 对话轮次 / 文件管理 / 用户管理"
- [ ] 非 admin 手动访问 `/audit/page` → 403 Forbidden
- [ ] 非 admin 手动访问 `/conversations/page` → 403 Forbidden
- [ ] 非 admin 手动输入 audit.html URL → 被 requireAdmin 跳回 index.html
- [ ] 非 admin 访问 role.html / dept.html → 能看到表格数据，但新增/编辑/删除按钮隐藏
- [ ] admin 访问所有页面 → 全部正常
- [ ] `mvn clean compile` 零错误

**Phase 4 验收**：
- [ ] 导航栏出现"业务数据"入口（所有登录用户可见）
- [ ] `GET /data/tables` → 返回 15 张 Sakila 业务表
- [ ] `GET /data/film/schema` → 返回列元数据（列名/类型/可空/主键）
- [ ] `GET /data/film/rows?keyword=ACADEMY` → WHERE 正确执行，返回 ACADEMY DINOSAUR
- [ ] `GET /data/unknown_table/rows` → 403 Forbidden（白名单拦截）
- [ ] `GET /data/film/export` → 下载 CSV，UTF-8 BOM，Excel 打开无乱码
- [ ] 分页翻页：`page=1/size=20` → `page=2` → 数据不重复
- [ ] 前端 data.html：左侧点 film → 右侧表格加载 → zebra 条纹正常
- [ ] 前端关键字搜索 → 实时过滤 + 总数更新
- [ ] `mvn clean compile` 零错误

---

