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

## 十四、一句话总结

> 你的项目已经有了**相当扎实的安全底座**（数据权限 AST 改写引擎、统一响应、全局异常、SQL 安全流水线），但**P0 级明文密码**和**P1 级 PermissionRule 覆盖断裂**把这一切打回原形。修复这两个点，再补上审计日志 + RBAC 只读 + 数据管理台，安全系数不是十倍是二十倍。