# 企业级数据管理台 + RBAC 精细化方案（安全升级版）

> 日期：2026-12-05
> 目标：工程落地最高、安全系数最高，所有层面不留死角

---

## 一、安全分层总览

```
┌─────────────────────────────────────────────────────────┐
│ L8  传输层  HTTPS (Nginx 处理) + CORS 白名单           │  ← 已有
├─────────────────────────────────────────────────────────┤
│ L7  认证层  Sa-Token + Redis Session + 登录限流         │  ← 已有（Phase 5）
├─────────────────────────────────────────────────────────┤
│ L6  功能权限  角色 + HTTP 方法粒度守卫                  │  ← Phase 1（RBAC 只读）
├─────────────────────────────────────────────────────────┤
│ L5  数据权限  基于 sys_role.data_scope + dept_id/user_id │  ← 新增（MyBatis 拦截器自动过滤）
├─────────────────────────────────────────────────────────┤
│ L4  参数校验  @Valid + 正则约束 + 枚举白名单             │  ← 新增
├─────────────────────────────────────────────────────────┤
│ L3  敏感脱敏  查询返回时自动脱敏 id_card/password/email  │  ← 新增
├─────────────────────────────────────────────────────────┤
│ L2  审计日志  AOP 切面自动记录 CRUD（谁/何时/变更内容）  │  ← 新增
├─────────────────────────────────────────────────────────┤
│ L1  资源防护  分页上限 100 / SQL 超时 / 慢查询拦截       │  ← 新增
└─────────────────────────────────────────────────────────┘
```

---

## 二、Phase 1 — RBAC 只读改造（不变，直接执行）

详见原计划书第一~六节，方案不变。改动 8 个文件。

---

## 三、Phase 2 — 数据权限基础设施（最核心的底座）

### 3.1 新建 sys_audit_log 审计表

```sql
CREATE TABLE sys_audit_log (
    id BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
    module VARCHAR(64) NOT NULL COMMENT '模块，如 customer / agentx_skill',
    action VARCHAR(16) NOT NULL COMMENT '操作类型 CREATE/UPDATE/DELETE/LOGIN',
    target_id VARCHAR(64) COMMENT '操作目标主键值',
    target_snapshot JSON COMMENT '变更后完整快照（CREATE 存新值 / UPDATE 存新值 / DELETE 存原值）',
    diff_json JSON COMMENT '变更字段 diff（仅 UPDATE 填充）',
    operator_id BIGINT NOT NULL COMMENT '操作人 sys_user.id',
    operator_username VARCHAR(64) NOT NULL COMMENT '操作人用户名',
    operator_role VARCHAR(64) NOT NULL COMMENT '操作人主要角色 code',
    client_ip VARCHAR(64) COMMENT '客户端 IP',
    user_agent VARCHAR(512) COMMENT '浏览器 UA',
    success TINYINT(1) NOT NULL DEFAULT 1 COMMENT '操作是否成功',
    error_msg VARCHAR(512) COMMENT '失败原因（success=0 时）',
    duration_ms INT COMMENT '接口耗时',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    INDEX idx_module (module),
    INDEX idx_operator (operator_id),
    INDEX idx_created (created_at)
) COMMENT='全局操作审计日志';
```

### 3.2 数据权限枚举 + MyBatis 拦截器（最关键的安全底座）

**sys_role.data_scope 语义落地：**

| data_scope | 语义 | 实现 |
|------------|------|------|
| `ALL` | 看全部数据 | admin，不加过滤 |
| `DEPT` | 看本部门 + 子部门数据 | manager/analyst，自动追加 `WHERE dept_id IN (...)` |
| `SELF` | 只看自己的数据 | employee，自动追加 `WHERE user_id = #{currentUserId}` |
| `DEPT_AND_SELF` | 本部门 + 本人 | （预留） |

**MyBatis 拦截器 DataScopeInterceptor：**
```java
// 原理：拦截所有 SELECT / UPDATE / DELETE
// 1. 从 Sa-Token 拿当前用户 → 查其主角色 → 拿 data_scope
// 2. 从 ThreadLocal 或 Controller 层的 @DataScope 注解拿到该表需要过滤的字段名
// 3. 拼接 SQL 追加 WHERE 条件
// 4. 对 INSERT 自动注入 user_id / dept_id（如果表有这些字段）
```

**需要数据权限拦截的表（有 dept_id 或 user_id 字段的）：**
| 表 | 过滤字段 | 说明 |
|----|---------|------|
| payment | dept_id + user_id | 高敏感 |
| rental | dept_id + user_id | 高敏感 |
| agentx_conversation | user_id | 运行时 |
| agentx_trace | （通过 session_id 关联 user_id） | 运行时 |
| agentx_file | （通过 conversation_id 关联 user_id） | 运行时 |
| agentx_memory | user_id | 运行时 |

**没有 dept_id/user_id 的表，按 data_scope 处理策略：**
| data_scope | 处理 |
|------------|------|
| ALL / DEPT | 放行（这些是主数据表，如 customer/film/actor，部门经理以上需要全量查询） |
| SELF | 拒绝访问（employee 不应该看全量业务主数据） |

### 3.3 审计切面 AuditLogAspect

```java
@Aspect
@Component
public class AuditLogAspect {

    @Around("@annotation(auditLog)")
    public Object around(ProceedingJoinPoint pjp, AuditLog auditLog) throws Throwable {
        // 1. 记录操作前状态（DELETE/UPDATE 时 SELECT 原记录）
        // 2. 执行目标方法
        // 3. 记录操作后状态（CREATE/UPDATE 时拿返回值或再 SELECT）
        // 4. 构造 diff_json（用 Javers 或简单 JSON diff）
        // 5. 异步存入 sys_audit_log
    }
}
```

**自定义注解 @AuditLog：**
```java
@AuditLog(module = "customer", action = ActionType.UPDATE)
@PutMapping("/{id}")
public Result<Void> update(@PathVariable Long id, @Valid @RequestBody CustomerUpdateDTO dto) { ... }
```

### 3.4 统一响应封装 + 全局异常处理

**现状摸底：** 当前 Controller 直接返回 DTO/Map，无统一包装。需要补：

```java
public record Result<T>(int code, String msg, T data, long timestamp) {
    public static <T> Result<T> ok(T data) { return new Result<>(0, "ok", data, System.currentTimeMillis()); }
    public static <T> Result<T> fail(int code, String msg) { return new Result<>(code, msg, null, System.currentTimeMillis()); }
}

@RestControllerAdvice
public class GlobalExceptionHandler {
    @ExceptionHandler(SaTokenException.class)    // → 401/403 + Result.fail
    @ExceptionHandler(MethodArgumentNotValidException.class) // → 400 + 第一个校验错误
    @ExceptionHandler(BusinessException.class)    // → 业务错误码 + Result.fail
    @ExceptionHandler(Exception.class)            // → 500 + 通用消息（不暴露堆栈）
}
```

### 3.5 分页上限 + 查询保护

```java
@Configuration
public class MybatisPlusConfig {
    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        // 分页参数校验拦截：pageSize > 100 → 拒绝
        interceptor.addInnerInterceptor(new PageSizeLimitInterceptor(100));
        return interceptor;
    }
}
```

---

## 四、Phase 3 — 业务表完整三层（按安全等级分层）

### 4.1 表分级策略

| 等级 | 表 | Service 实现 | 是否脱敏 | 是否审计 | 数据权限 |
|------|----|-------------|---------|---------|---------|
| **S 级（系统）** | sys_user / user_profile | 已有 | ✅ password/id_card | ✅ 全量 | ✅ data_scope |
| **A 级（业务主数据）** | customer / film / actor / category / language / city / country / inventory / film_actor / film_category / film_text / address | 新建 | ✅ email/address | ✅ 写操作 | DEPT 以上全量 |
| **B 级（敏感业务）** | payment / rental | 新建 | ✅ amount 关联 dept | ✅ 全量 | ✅ data_scope |
| **C 级（运行时）** | agentx_session / agentx_conversation / agentx_skill / agentx_trace | 部分已有 | ❌ | ✅ 写操作 | ✅ data_scope（按 user_id） |
| **X 级（内部）** | agentx_memory / agentx_pause_state / agentx_file | 不对外 | — | — | 不开放 |

### 4.2 每类表的三层代码结构

以 **customer（A 级业务主数据）** 为例：

```java
// Entity — MyBatis-Plus 注解 + 字段校验注解
@Data
@TableName("customer")
public class Customer {
    @TableId(type = IdType.AUTO)
    private Long customerId;

    @NotBlank @Size(max = 45)
    private String firstName;

    @NotBlank @Size(max = 45)
    private String lastName;

    @Email @Size(max = 50)
    private String email;

    @NotNull
    private Short addressId;

    private Integer active;

    private LocalDateTime createDate;
    private LocalDateTime lastUpdate;
}

// VO — 查询返回专用（脱敏在这里做）
@Data
public class CustomerVO {
    private Long customerId;
    private String firstName;
    private String lastName;
    @JsonSerialize(using = MaskEmailSerializer.class)  // 自动脱敏
    private String email;
    private String address;
    private String city;
    private String country;
    private Integer active;
    private LocalDateTime createDate;
}

// Mapper — 继承 BaseMapper
public interface CustomerMapper extends BaseMapper<Customer> { }

// Service — 继承抽象基类
public interface CustomerService extends IService<Customer> {
    PageResult<CustomerVO> pageQuery(int page, int size, String keyword);
    CustomerVO getDetail(Long id);
    void create(CustomerCreateDTO dto);
    void update(Long id, CustomerUpdateDTO dto);
    void delete(Long id);
}

// ServiceImpl — 继承通用基类，注入 DataScopeInterceptor
@Service
public class CustomerServiceImpl extends AbstractDataService<Customer, CustomerVO> 
        implements CustomerService { ... }

// Controller — 严格校验 + 审计
@RestController
@RequestMapping("/api/customer")
@Validated
public class CustomerController {
    @GetMapping("/page")
    public Result<PageResult<CustomerVO>> page(
            @Min(1) int page, @Min(1) @Max(100) int size,
            @Size(max = 50) String keyword) { ... }

    @GetMapping("/{id}")
    public Result<CustomerVO> detail(@PathVariable @NotNull Long id) { ... }

    @AuditLog(module = "customer", action = ActionType.CREATE)
    @PostMapping
    public Result<Long> create(@Valid @RequestBody CustomerCreateDTO dto) { ... }

    @AuditLog(module = "customer", action = ActionType.UPDATE)
    @PutMapping("/{id}")
    public Result<Void> update(@PathVariable Long id, @Valid @RequestBody CustomerUpdateDTO dto) { ... }

    @AuditLog(module = "customer", action = ActionType.DELETE)
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) { ... }
}
```

### 4.3 所有表的三层代码清单

#### S 级（已有）
- sys_user / sys_role / sys_dept → 已有完整三层，补：@AuditLog 注解 + 脱敏 + DataScope

#### A 级业务主数据（10 张表）
| Entity | Mapper | Service | Controller |
|--------|--------|---------|------------|
| Customer | CustomerMapper | CustomerService | CustomerController |
| Film | FilmMapper | FilmService | FilmController |
| Actor | ActorMapper | ActorService | ActorController |
| Category | CategoryMapper | CategoryService | CategoryController |
| Language | LanguageMapper | LanguageService | LanguageController |
| City | CityMapper | CityService | CityController |
| Country | CountryMapper | CountryService | CountryController |
| Inventory | InventoryMapper | InventoryService | InventoryController |
| FilmActor / FilmCategory / FilmText | 复用 Film | 复用 Film | 复用 FilmController |
| Address | AddressMapper | AddressService | （合并到 CustomerController） |

#### B 级敏感业务（2 张表，有 dept_id）
| Entity | Mapper | Service | Controller |
|--------|--------|---------|------------|
| Payment | PaymentMapper | PaymentService | PaymentController |
| Rental | RentalMapper | RentalService | RentalController |

#### C 级运行时（4 张表，部分已有）
| Entity | Mapper | Service | Controller |
|--------|--------|---------|------------|
| AgentxSession | CheckdataSessionMapper（已有） | SessionService（已有） | SessionController（已有）→ 升级 |
| AgentxConversation | CheckdataConversationMapper（已有） | ConversationService（新建） | ConversationController（新建） |
| AgentxSkill | CheckdataSkillMapper（已有） | 已有 | SkillController（已有）→ 升级 |
| AgentxTrace | 新建 Mapper | TraceService（新建） | TraceController（新建） |

#### 抽象基类（减少重复）
```java
// 通用 Service 基类：封装分页/详情/CRUD 模板方法
public abstract class AbstractDataService<E, V> {
    protected abstract BaseMapper<E> getMapper();
    protected abstract V toVO(E entity);
    protected abstract E toEntity(CreateDTO dto);     // DTO → Entity
    protected abstract void mergeUpdate(E entity, UpdateDTO dto); // 合并更新字段

    public PageResult<V> pageQuery(int page, int size, String keyword) { ... }
    public V getDetail(Long id) { ... }
    public void create(CreateDTO dto) { ... }
    public void update(Long id, UpdateDTO dto) { ... }
    public void delete(Long id) { ... }
}
```

---

## 五、Phase 4 — 前端数据管理台

### 5.1 页面形态

一个**统一 data.html**，左侧表分组树 + 右侧数据表格。

```
┌────────────────────────────────────────────────────┐
│ 导航: chat | Skills | 角色 | 部门 | 数据管理 | 用户 │
├──────────────┬─────────────────────────────────────┤
│ 📊 数据管理   │  [搜索全部] [刷新] [列选择]          │
│              │ ┌───────────────────────────────────┐ │
│ ▼ 业务主数据  │ │ # │ name │ email │ address │ ... │ │
│   customer   │ ├───┼──────┼───────┼─────────┼───┤ │
│   film       │ │ 1 │ Axx  │a*@.com│ ...     │   │ │
│   actor      │ │ 2 │ Bxx  │b*@.com│ ...     │   │ │
│   category   │ └───┴──────┴───────┴─────────┴───┘ │
│   city       │ [+ 新增] [批量删除]  1-20/599  < >  │
│   country    │                                     │
│   inventory  │ （行内操作：编辑 | 删除）            │
│              │                                     │
│ ▼ 敏感业务    │                                     │
│   payment    │ （仅 admin 可见增删改）              │
│   rental     │                                     │
│              │                                     │
│ ▼ AgentX     │                                     │
│   session    │                                     │
│   trace      │                                     │
│   skill      │                                     │
│              │                                     │
│ ▼ 系统       │                                     │
│   role       │                                     │
│   dept       │                                     │
└──────────────┴─────────────────────────────────────┘
```

### 5.2 权限动态控制（前端）

| 角色 | 左侧表树可见范围 | 增删改按钮 |
|------|----------------|-----------|
| admin | 全部表（X 级内部也不显示） | 所有表 |
| manager | 业务主数据 + 敏感业务 + AgentX runtime | 业务主数据 ✏️；敏感业务 ❌；AgentX runtime ❌ |
| analyst | 业务主数据 + 敏感业务 + AgentX runtime | 全部只读 |
| employee | 业务主数据（隐藏敏感业务 + AgentX runtime） | 全部只读 |

### 5.3 前端文件清单
```
新增:
  src/main/resources/static/data.html        — 数据管理台主页面
  src/main/resources/static/js/data.js       — 前端逻辑（表树 + 表格 + 行内编辑）

修改（Phase 1 已覆盖）:
  src/main/resources/static/js/common.js     — 加 data.html 导航入口
```

---

## 六、完整改动文件清单

### Phase 0（安全基础设施 — 新建 8 个文件）
```
后端新建:
  controller/data/ 目录下 或 直接放 config/ 目录:
  ├── config/audit/AuditLogAspect.java           — AOP 审计切面
  ├── config/audit/AuditLog.java                 — 自定义注解
  ├── config/datascope/DataScopeInterceptor.java  — MyBatis 数据权限拦截器
  ├── config/datascope/DataScope.java            — 自定义注解
  ├── config/web/GlobalExceptionHandler.java     — 全局异常
  ├── config/web/Result.java                     — 统一响应封装
  ├── config/web/PageSizeLimitInterceptor.java   — 分页上限
  └── mapper/SysAuditLogMapper.java              — 审计日志 Mapper + Entity
```

### Phase 1（RBAC 只读 — 8 文件）
```
后端（1）: SaTokenConfig.java
前端（7）: common.js / role.js / dept.js / skills.js / role.html / dept.html / skills.html
```

### Phase 2（业务三层 — 约 45~50 个新文件）
```
Entity（14）: Customer / Film / Actor / Category / Language / City / Country / Inventory / Address / Payment / Rental / AgentxSession / AgentxConversation / AgentxTrace
VO（约 14）: 对应 Entity 的脱敏返回对象
CreateDTO + UpdateDTO（约 28）: 每个表 2 个 DTO
Mapper（10 新建 + 4 已有）
Service 接口 + Impl（约 14 对）
Controller（约 12 个）：CustomerController / FilmController / ... / PaymentController / RentalController / ConversationController / TraceController
```

### Phase 3（前端 — 2 新增 + 2 修改）
```
新增: data.html / js/data.js
修改: common.js（导航入口） + 复用 Phase 1 已改的其他文件
```

---

## 七、分支策略

```
main ───────────────────────────────────────────────────── (stable)
  │
  └── feature/rbac-and-data-admin ──────────────────────────
         │
         ├── Phase 1: RBAC 只读改造（8 文件）
         │   └── commit 1-3
         │
         ├── Phase 2: 安全基础设施（8 新文件 + init.sql 改）
         │   └── commit 4-5
         │
         ├── Phase 3: 业务三层（45~50 新文件）
         │   └── commit 6-10（分批，按表类）
         │
         ├── Phase 4: 前端数据管理台（2 新文件）
         │   └── commit 11-12
         │
         验证全量 → PR → 合入 main
```

---

## 八、验证清单（全量）

### Phase 1 验证（RBAC 只读，同前）
### Phase 2 验证（安全基础设施）

| # | 验证项 | 预期 |
|:-:|--------|------|
| 1 | 写一张记录 → 查 sys_audit_log | ✅ 有 CREATE 记录 |
| 2 | 更新 → 审计 diff_json 有变更字段 | ✅ |
| 3 | 删除 → 审计有 DELETE 记录 | ✅ |
| 4 | manager 查 payment | ✅ 只看到本部门数据（DataScope 自动过滤） |
| 5 | employee 直接 API 查 payment | ❌ 403（SELF 级别无权访问业务敏感表） |
| 6 | employee 查自己的 agentx_conversation | ✅ 只能看 user_id=自己的 |
| 7 | 分页 pageSize=500 | ❌ 拒绝（PageSizeLimitInterceptor 拦截） |
| 8 | 创建 customer email 格式错误 | ❌ 400 + 校验错误信息 |
| 9 | customer 列表返回的 email | ✅ 脱敏（a*@example.com） |
| 10 | 未登录访问 /api/customer/page | ❌ 401 |

### Phase 3-4 验证（业务三层 + 前端）

| # | 验证项 | 预期 |
|:-:|--------|------|
| 1 | admin 登录 → data.html | 全部表可见，全部按钮可用 |
| 2 | manager 登录 | 业务主数据可增删改；payment/rental/agentx 只读 |
| 3 | analyst 登录 | 全部只读 |
| 4 | employee 登录 | 仅业务主数据 + AgentX session 可见，全只读 |
| 5 | data.html 分页/搜索 | 正常 |
| 6 | data.html 行内编辑保存 | 正常，审计日志记录变更 |
| 7 | data.html 删除一行 | 正常，审计日志记录 |

---

## 九、实施优先级建议

虽然以上是完整方案，但实际开发**按这个顺序**最稳：

```
Step 1: Phase 1 RBAC 只读           ← 最快见效，8 个文件
Step 2: Phase 2 安全基础设施底座      ← 不做这个后面全白搭
Step 3: Phase 3 A 级业务主数据三层    ← customer/film/actor 最先（数据量最大、查询最频繁）
Step 4: Phase 3 B 级敏感业务三层      ← payment/rental（有 dept_id，数据权限最关键）
Step 5: Phase 3 C 级 AgentX runtime   ← session/conversation/trace/skill
Step 6: Phase 4 前端 data.html       ← 后端全部就绪后再做前端
Step 7: 补 S 级（已有 sys_*）的审计 + 脱敏 + 数据权限  ← 最后加固已有的
```

---

## 十、风险提示

| 风险 | 概率 | 缓解 |
|------|:----:|------|
| DataScopeInterceptor 对某些表过滤逻辑复杂 | 中 | 先从 payment/rental/agentx_conversation 三张有明确 dept_id/user_id 的表做起，其他表按 ALL/DEPT 放行 |
| sys_role.data_scope 当前值全是 DEPT，admin 也是 | 高 | 先把 admin 的 data_scope 更新为 ALL（SQL patch），否则 admin 自己也会被 DEPT 过滤挡住 |
| 通用基类 AbstractDataService 在某些特殊场景不够灵活 | 低 | 基类提供 hook 方法（beforeSave/afterSave），特殊表 override |
| 前端 data.html 复杂度高（动态权限 + 表结构感知） | 中 | 后端先做 `/api/data/tables` 接口返回表结构，前端根据返回动态生成，不硬编码列 |
---

## 十一、Phase 5 — 业务数据表权限分层收紧 ✅ 已完成

> 完成时间：2026-12-06
> Commit： c58b4a（merge） / 221971（feat） / 9ad434d（fix）

### 完成内容

| 项 | 改动 |
|----|------|
| SaTokenConfig | /data/** 查询登录放行；/data/*/export 仅 admin |
| TableQueryService | 读取 sys_data_table_permission（
ole_code, table_name, can_query, can_export）缓存校验 |
| 前端 data.html | 导出按钮 -if="canExport"（后端按角色返回） |
| JdbcTemplate 修复 | 原来注入了 PostgreSQL 的 JdbcTemplate 导致所有表白名单 skip，修正为 MySQL 的 |

### 遗留问题（→ Phase 7 继续）

- ❌ 业务数据表目前只有**查询**能力，没有 CRUD
- ❌ 没有**字段级**敏感权限（整表放行后所有列裸奔）
- ❌ 没有 Excel **导入导出**
- ❌ 前端 data.html 导航栏 bug（data.js 调 
enderHeader 方式错了，Phase 6 已修）

---

## 十二、Phase 6 — Bug 修复（会话隔离 + 前端布局） ✅ 已完成

> 完成时间：2026-12-06
> Commits：657db86 / 9381a82 / 9ae146b / 9ad630 / merge 3749e9

### 修复清单

| Bug | 根因 | 修复 |
|-----|------|------|
| /session/** GET 被 admin-only 挡住 | SaTokenConfig 整体 admin 守卫 | GET → checkLogin；写操作 → admin |
| 历史对话所有人共享 | agentx 写 conversation 时 user_id=NULL | 新增 ConversationUserIdBridge + AgentController.doFinally() 桥补写 |
| SessionService admin 看不了所有人 | 强制 userId 过滤 | admin 豁免逻辑 |
| data.html 无返回按钮 | 独立 sidebar 风格断裂 | 去掉 sidebar，改为顶部卡片网格（和 role.html 统一） |
| data.html 导航栏消失 | data.js 调 DA.renderHeader(el, user, 'key') 错误 | 改为 innerHTML = DA.renderHeader({ active: 'data', user }) + indHeaderEvents() |

### 历史数据补救（一次性 SQL）

`sql
-- 文件：src/main/resources/db/phase6_backfill_user_id.sql
-- 说明：agentx_conversation 已有脏数据（user_id IS NULL）
-- 策略三选一：
--   A. 全部归属 admin（先查 admin 的 user_id，再 UPDATE）
--   B. 全部标记 -1（只有 admin 能看到）
--   C. 不处理（SessionService admin 已豁免，后续 bridge 自动补新数据）
`

---

## 十三、Phase 7 — 业务数据增强（CRUD + 敏感字段 + Excel）

> 新需求来源：2026-12-06 用户提出
> 状态：📋 计划书已写入，等待用户确认关键决策点

### 🔴 待用户确认的决策点

| # | 决策 | 选项 | 默认建议 |
|---|------|------|----------|
| Q1 | 展示什么数据？ | [A] Sakila 15 张示例库表 / [B] 真实业务表（先扫描 DB）/ [C] 混合 | [A] Sakila（已有白名单，payment 表做财务展示很合适） |
| Q2 | 敏感字段策略？ | [1] 返回脱敏值（email→a\*\*\@\*\*\*）/ [2] 直接返回 null / [3] 脱敏 + 可点开查看详情 | [1] 脱敏（通用做法，审计可追溯） |
| Q3 | Excel 导入？ | [Y] 需要 / [N] 先不做 | [Y] 需要（管理员批量导入业务数据） |

### 3.1 现状快照（设计基础）

`
┌─ 白名单 15 张 Sakila 表 ─────────────────────────────┐
│ actor(200) | address | category | city | country   │
│ customer | film | film_actor | film_category        │
│ film_text | inventory | language | payment(16k+)    │
│ rental | store                                       │
└────────────────────────────────────────────────────┘

┌─ 已有接口 ──────────────────────────────────────────┐
│ GET  /data/tables          → 表列表 + 行数 + 权限   │
│ GET  /data/{table}/schema  → 列信息                 │
│ GET  /data/{table}/rows    → 分页查询 + keyword     │
│ GET  /data/{table}/export  → CSV 导出（admin-only） │
└────────────────────────────────────────────────────┘

┌─ 已有权限模型 ──────────────────────────────────────┐
│ 路由层：GET checkLogin / 写操作 admin                │
│ 数据层：sys_data_table_permission (role, table,       │
│         can_query, can_export)                        │
└────────────────────────────────────────────────────┘

┌─ 缺失 ──────────────────────────────────────────────┐
│ ❌ POST /data/{table}/rows   新增                    │
│ ❌ PUT  /data/{table}/rows   修改                    │
│ ❌ DELETE /data/{table}/rows 删除                    │
│ ❌ 字段级权限（敏感字段脱敏/隐藏）                    │
│ ❌ Excel 导入（EasyExcel）                            │
│ ❌ 前端 CRUD UI（新增/编辑/删除按钮 + 弹窗）          │
└────────────────────────────────────────────────────┘
`

### 3.2 Commit 粒度计划（4 个 commit）

#### Commit 1：后端 CRUD + 权限双层守卫

`
改动文件：
├─ SaTokenConfig.java
│   + /data/** POST/PUT/DELETE → 强制 admin（新增路由守卫）
│   当前：
│     GET  /data/**     → checkLogin
│     GET  /data/*/export → admin
│   新增：
│     POST /data/**     → admin
│     PUT  /data/**     → admin
│     DELETE /data/**   → admin
│
├─ TableQueryService.java
│   + 新增 insertRow(table, data)
│       校验：表在白名单 / 字段名白名单（防 SQL 注入）
│       跳过自增主键列（由 DB 生成）
│       执行 INSERT INTO {table} ({cols}) VALUES ({?}...)
│       返回新行（重查一次）
│
│   + 新增 updateRow(table, pkValue, data)
│       校验：表 + 字段白名单 + 必须提供主键值
│       执行 UPDATE {table} SET col1=?, col2=? WHERE {pk}=?
│       返回更新后行
│
│   + 新增 deleteRow(table, pkValue)
│       校验：表 + 主键存在
│       执行 DELETE FROM {table} WHERE {pk}=?
│       返回影响行数
│
└─ TableQueryController.java
    + POST   /data/{table}/rows        → insertRow
    + PUT    /data/{table}/rows/{pk}   → updateRow
    + DELETE /data/{table}/rows/{pk}   → deleteRow
`

#### Commit 2：前端 CRUD UI

`
改动文件：
├─ data.html
│   + 表格每行操作列：[✏️ 编辑] [🗑️ 删除]（admin 可见）
│   + 顶部操作栏：[➕ 新增]（admin 可见）
│   + 新增/编辑弹窗组件（动态表单，从 schema 生成）
│
├─ data.js
│   + openCreate(table)         → 生成空白表单（从 schema 动态生成）
│   + openEdit(table, row)      → 填入当前行值
│   + submitCreate/update       → POST/PUT 调用 + 刷新
│   + confirmDelete             → DELETE + 刷新
│   + 非 admin 用户隐藏增删改按钮（从后端 canCreate/canUpdate/canDelete 控制）
│
└─ data.css
    + 弹窗遮罩 + 弹窗容器 + 表单样式
    + 操作列按钮样式
`

#### Commit 3：敏感字段权限分层

`
新增文件：
├─ src/main/resources/db/sys_data_column_permission.sql  → DDL

改动文件：
├─ TableQueryService.java
│   + 新增 columnPermCache（按 role + table + column 缓存）
│   + pageQuery / export 返回前：
│       对非 admin 用户，检查每列的 is_sensitive
│       敏感列 → 返回脱敏值（email→a***@*** / amount→*** / NULL→null）
│       admin 查看完整值
│   + schema() 返回追加 is_sensitive 字段（前端显示 🔒 标识）
│
├─ TableQueryController.java
│   无需改 — pageQuery 内部已处理
│
├─ data.html / data.js
│   + schema 标签显示 🔒 小锁图标（管理员可见，普通用户看到脱敏值）
│   + 行内编辑弹窗：敏感字段用 type=password 或灰显（仅 admin 可编辑）
│
└─ 敏感字段预置规则（Phase 7 结束后手动执行）：
    customer.email              → 脱敏
    payment.amount              → 脱敏
    staff.email / staff.password → 脱敏
    film.description            → 否（非敏感）
    actor.first_name/last_name → 否（公开身份）
    address.phone               → 脱敏
    address.district            → 否（公开地址片段）
    country/city                → 否（公开地理位置）
`

#### Commit 4：Excel 导入导出（EasyExcel）

`
改动文件：
├─ pom.xml
│   + 新增 easyexcel 依赖（com.alibaba:easyexcel:3.3.4）
│
├─ TableQueryService.java
│   + exportExcel(table, limit) → EasyExcel 写 .xlsx
│       敏感字段脱敏（复用 export() 的脱敏逻辑）
│       表头用中文列名（TABLE_LABELS 或新 COLUMN_LABELS）
│
│   + importExcel(table, inputStream) → EasyExcel 读 .xlsx
│       校验：文件头列名和 schema 匹配
│       跳过主键列（自增）和敏感列（admin 手动补）
│       批量 INSERT（分批 100 行/批）
│       返回导入结果（成功 N 行 + 失败行明细）
│
├─ TableQueryController.java
│   + GET  /data/{table}/export-excel  → 下载 .xlsx
│   + POST /data/{table}/import-excel → multipart/form-data
│
├─ SaTokenConfig.java
│   + GET  /data/*/export-excel → admin（已有 export admin 逻辑，新路径追加）
│   + POST /data/*/import-excel → admin（新增）
│
├─ data.html / data.js
│   + 顶部 [📤 导出Excel] [📥 导入Excel] 按钮（admin-only 显示）
│   + 导入：文件选择 + 预览前 5 行 + 确认导入 + 结果 Toast
│   + 导出：直接下载（带当前 keyword 过滤条件）
│
└─ 可选：导入前模板下载
    GET /data/{table}/template-excel → 只有表头的空 xlsx
`

### 3.3 权限分层矩阵（Phase 7 完成后）

| 操作 | 路由 | admin | 其他登录用户 | 匿名 |
|------|------|:-----:|:----------:|:----:|
| 表列表 | GET /data/tables | ✅ | ✅（按 can_query） | ❌ 401 |
| Schema | GET /data/{t}/schema | ✅ 含敏感标 | ✅ 不含敏感列 | ❌ 401 |
| 分页查询 | GET /data/{t}/rows | ✅ 完整值 | ✅ 敏感列脱敏 | ❌ 401 |
| CSV 导出 | GET /data/{t}/export | ✅ 完整值 | ❌ 403 | ❌ 403 |
| Excel 导出 | GET /data/{t}/export-excel | ✅ 完整值 | ❌ 403 | ❌ 403 |
| Excel 导入 | POST /data/{t}/import-excel | ✅ | ❌ 403 | ❌ 403 |
| 新增行 | POST /data/{t}/rows | ✅ | ❌ 403 | ❌ 403 |
| 修改行 | PUT /data/{t}/rows/{pk} | ✅ | ❌ 403 | ❌ 403 |
| 删除行 | DELETE /data/{t}/rows/{pk} | ✅ | ❌ 403 | ❌ 403 |

### 3.4 敏感字段预置清单（Sakila 15 表版）

| 表 | 敏感字段 | 脱敏规则 | 说明 |
|----|---------|---------|------|
| customer | email | a***@*** | 个人邮箱 |
| customer | address_id | 不脱敏 | 关联键，非隐私 |
| customer | last_update | 不脱敏 | 时间戳 |
| payment | amount | **** | 金额（高敏感） |
| payment | customer_id / staff_id / rental_id | 不脱敏 | 关联键 |
| address | phone | ***-**** | 电话号码 |
| staff | email | a***@*** | 邮箱 |
| staff | password | ❌ 不可查 | 密码哈希绝不能导出 |
| staff | picture | 不脱敏 | 二进制头像 |
| actor | first_name / last_name | 不脱敏 | 演员公开身份 |
| film | description | 不脱敏 | 影片描述 |
| payment 以外所有金额字段 | — | 不脱敏 | 只有 payment.amount 敏感 |

### 3.5 新增/修改文件汇总

`
Commit 1（CRUD 后端）:
  修改: SaTokenConfig.java                      — /data/** POST/PUT/DELETE → admin
  修改: TableQueryService.java                  — + insertRow / updateRow / deleteRow
  修改: TableQueryController.java               — + 3 个路由

Commit 2（前端 CRUD UI）:
  修改: data.html                               — 行操作列 + 新增/编辑弹窗
  修改: data.js                                 — CRUD 事件处理 + 弹窗逻辑
  修改: data.css                                — 弹窗 + 操作列样式

Commit 3（敏感字段）:
  新增: src/main/resources/db/sys_data_column_permission.sql — DDL
  修改: TableQueryService.java                  — 字段级脱敏 + schema 加敏感标记
  可能改: data.html / data.js                   — 敏感列 🔒 图标（如需要）

Commit 4（Excel 导入导出）:
  修改: pom.xml                                 — + easyexcel 依赖
  修改: TableQueryService.java                  — + exportExcel / importExcel
  修改: TableQueryController.java               — + export-excel / import-excel
  修改: SaTokenConfig.java                      — + import-excel → admin
  修改: data.html / data.js                     — 导入导出按钮 + 文件选择 UI
`

### 3.6 验证清单（Phase 7 全量）

| # | 验证 | 预期 |
|:-:|------|------|
| 1 | admin 新增 customer（POST /data/customer/rows） | ✅ 成功，返回新行 |
| 2 | admin 修改 payment.amount | ✅ 成功 |
| 3 | admin 删除 actor | ✅ 成功 |
| 4 | 非 admin 用户直接 POST /data/customer/rows | ❌ 403 Sa-Token 拦截 |
| 5 | admin API 传不存在的表名 | ❌ 400 "table not in whitelist" |
| 6 | admin API 传不存在的列名 | ❌ SQL 执行失败 + 友好错误 |
| 7 | 普通用户查 customer → email 列 | ✅ 脱敏显示 a***@*** |
| 8 | admin 查 customer → email 列 | ✅ 完整值 |
| 9 | 普通用户导出 CSV | ❌ 403（Phase 5 已有） |
| 10 | admin 导出 CSV → email 列 | ✅ 完整值（CSV 也是 admin-only） |
| 11 | admin 导出 Excel → email 列 | ✅ 完整值 |
| 12 | admin 导入 Excel 模板（空表头） | ✅ 可下载 |
| 13 | admin 导入正常 Excel → payment.amount | ✅ 成功入库 |
| 14 | admin 导入 Excel → staff.password 列 | ✅ 自动跳过（敏感字段） |
| 15 | 非 admin 导入 Excel | ❌ 403 |
| 16 | 前端 data.html（admin） | 每行有编辑/删除按钮，顶部有新增/导入/导出 |
| 17 | 前端 data.html（普通用户） | 无增删改按钮，表格只读，敏感列已脱敏 |

### 3.7 风险 & 缓解

| 风险 | 概率 | 缓解 |
|------|:----:|------|
| 通用 CRUD 接口被用来刷数据（攻击者拿到 admin） | 中 | write 操作统一走审计日志（Phase 2 @AuditLog 切面），慢查询拦截（Phase 2 PageSizeLimitInterceptor 类似的写入次数限制） |
| Excel 导入文件过大撑爆内存 | 高 | EasyExcel sax 模式流式读，分批 100 行/批 DB insert，上限 100MB |
| sensitive 判断需要手动维护 | 低 | sys_data_column_permission 表 DDL 提供初始化脚本，SQL 可反复执行 |
| 导入时 Excel 列名和 schema 不匹配 | 中 | 严格校验文件头，返回"第几列不匹配"的详细错误提示 |
| 用户通过"先导出→改值→再导入"绕行权限 | 低 | admin-only 才能 export+import，本身就有审计 |

---

## 十四、Phase 7 — 业务数据增强（CRUD + 敏感字段 + Excel） ✅ 已完成

> 完成时间：2026-12-16
> Commits：fa6a83b / d537740 / 77d2bf4

### 完成内容

| 项 | 改动 |
|----|------|
| 后端 CRUD | TableQueryService.insertRow / updateRow / deleteRow，带表名白名单 + 字段白名单 + 主键跳过 |
| 路由守卫 | SaTokenConfig：POST/PUT/DELETE /data/** 强制 admin；export-excel 加入 requireAdminOnWrite |
| 敏感字段脱敏 | SENSITIVE_COLUMNS 硬编码映射（email→a***@*** / amount→****），非 admin 自动脱敏 |
| Excel 导出 | POI SXSSF 流式写 .xlsx，上限 50 万行，admin-only |
| Excel 导入 | POI XSSF 读 .xlsx，列名严格校验 schema，分批 INSERT |
| GlobalExceptionHandler | 强制 `produces = "application/json"` 防止 HttpMediaTypeNotAcceptableException 死循环 |

---

## 十五、Phase 8 — 业务数据入口解锁 + 完整端到端验证 ✅ 已完成

> 完成时间：2026-12-16
> Commit：38d545d（merge） / 646308c（feat）

### 目标解决的问题

业务人员（analyst/employee）登录后**无法进入 data.html 业务数据模块**——前端守卫锁死非 admin 用户，导致 Phase 7 实现的脱敏查询能力前端无法使用。

### 根因

| # | 根因 | 位置 | 修复 |
|---|------|------|------|
| 1 | 前端 `data.js` `onMounted` 调用 `DA.requireAdmin()`，非 admin 直接跳首页 | `js/data.js:325` | 改为 `DA.requireAuth()`，保留 `isAdmin` 变量控制按钮显隐 |
| 2 | 导航栏 data.html 入口被 `if (isAdminUser)` 包裹，非 admin 看不到 | `js/common.js` | 移出 admin 判断块，对所有登录用户可见 |
| 3 | Spring Boot 3 PathPatternParser 不允许 `/**` 后有路径片段，SaInterceptor 初始化失败，所有静态资源 400 | `SaTokenConfig.java` | 删除非法 pattern `/data/**/export`，合并进 `requireAdminOnWrite` 用 `uri.contains("/export")` 判断 |

### 端到端验证清单（Phase 8 全部通过）

| # | 场景 | 预期 | 实测 |
|:-:|------|------|------|
| 1 | analyst_test 登录 → 访问 /data.html | 可进入，看数据看板 | ✅ 200 |
| 2 | mgr_test 登录 → 看 payment.amount | 脱敏 **** | ✅ **** |
| 3 | analyst_test 导出 CSV | 403 被拦截 | ✅ 403 |
| 4 | analyst_test POST /data/language/rows | 403 被拦截 | ✅ 403 |
| 5 | admin 导出 CSV | 下载完整值 | ✅ 61KB |
| 6 | admin 导出 Excel | 下载完整值 | ✅ 31KB |
| 7 | admin POST language | 新增成功 language_id=8 | ✅ 200 |
| 8 | admin PUT language/8 | 更新成功 name=P8Updated | ✅ 200 |
| 9 | admin DELETE language/8 | 删除成功 | ✅ 200 |

### 权限分层确认（Phase 8 完成后最终态）

| 操作 | admin | manager | analyst/employee | 匿名 |
|------|:-----:|:-------:|:---------------:|:----:|
| GET  /data/tables | ✅ 全表 | ✅ 按 can_query | ✅ 按 can_query | ❌ 401 |
| GET  /data/{t}/schema | ✅ 含敏感标 | ✅ | ✅ | ❌ 401 |
| GET  /data/{t}/rows | ✅ 完整值 | ✅ 敏感列脱敏 | ✅ 敏感列脱敏 | ❌ 401 |
| POST /data/{t}/rows | ✅ | ❌ 403 | ❌ 403 | ❌ 403 |
| PUT  /data/{t}/rows/{pk} | ✅ | ❌ 403 | ❌ 403 | ❌ 403 |
| DELETE /data/{t}/rows/{pk} | ✅ | ❌ 403 | ❌ 403 | ❌ 403 |
| GET  /data/{t}/export | ✅ 完整值 | ❌ 403 | ❌ 403 | ❌ 403 |
| GET  /data/{t}/export-excel | ✅ 完整值 | ❌ 403 | ❌ 403 | ❌ 403 |
| POST /data/{t}/import-excel | ✅ | ❌ 403 | ❌ 403 | ❌ 403 |
| 前端 data.html 入口 | ✅ | ✅ | ✅ | ❌ 跳登录 |
| 前端增删改/导入/导出按钮 | ✅ 全部 | ❌ 隐藏 | ❌ 隐藏 | — |

---

## 十六、全局状态速查表（到 Phase 8 为止）

| Phase | 内容 | 状态 |
|:-----:|------|:----:|
| 1 | RBAC 只读改造（role/dept/skills GET 放行，写操作 admin） | ✅ |
| 2 | 安全基础设施（Sa-Token 拦截器 + 静态资源白名单） | ✅ |
| 3 | 权限收紧（审计/对话/文件 admin-only；SessionService admin 豁免） | ✅ |
| 4 | 业务数据表后台（data.html/data.js/data.css 左右两栏 + 15 表白名单） | ✅ |
| 5 | 数据表权限分层（sys_data_table_permission + SaTokenConfig export admin + JdbcTemplate 修复） | ✅ |
| 6 | Bug 修复（会话隔离双根因 + data.html 统一布局 + renderHeader 调用方式） | ✅ |
| 7 | 业务数据增强（CRUD + 敏感字段脱敏 + POI Excel 导入导出） | ✅ |
| **8** | **业务数据入口解锁（前端 requireAdmin→requireAuth + SaTokenConfig PathPatternParser 修复）+ 完整端到端验证** | **✅** |