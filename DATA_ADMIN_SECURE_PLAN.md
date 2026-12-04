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