# 📋 Checkdata Agent 项目完善方案

> 生成日期：2026-12-04
> 项目现状：112 个 Java 文件 · ~8,009 行后端 · ~2,103 行前端 JS · 5 个测试文件 · 单人开发 · 6 次 Git 提交

---

## 📑 目录

- [一、现状诊断](#一现状诊断)
- [二、优先级排序](#二优先级排序)
- [三、Phase 1 — 质量加固（建议立即开始）](#三phase-1--质量加固建议立即开始)
- [四、Phase 2 — 管理后台补全](#四phase-2--管理后台补全)
- [五、Phase 3 — 工程化 & 部署](#五phase-3--工程化--部署)
- [六、Phase 4 — 架构优化](#六phase-4--架构优化)
- [七、Phase 5 — 安全加固](#七phase-5--安全加固)
- [八、验收标准](#八验收标准)

---

## 一、现状诊断

### ✅ 做得好的地方

| 方面 | 详情 |
|------|------|
| **代码风格** | 无 TODO/FIXME 遗留，注释完整，命名统一 |
| **前端 API 设计** | `BACKEND_URL = window.location.origin` 动态获取，无硬编码 localhost |
| **日志规范** | 统一前缀 `[checkdata-agent]`，INFO/WARN/ERROR 分级清晰 |
| **权限控制** | Sa-Token 注解 `@SaCheckRole("admin")` 贯穿 Controller 层 |
| **主题系统** | 亮/暗双主题 + localStorage 持久化 |
| **后端日志** | `@Scheduled` 定时刷新 + MySQL/Redis/MinIO/pgvector 全链路集成 |

### ⚠️ 需要完善的地方

| # | 问题 | 严重度 | 影响范围 |
|---|------|:------:|---------|
| 1 | 测试覆盖极低（5/112 文件有测试，覆盖率估计 < 10%） | 🔴 | 全部核心逻辑 |
| 2 | 角色/部门只有只读接口，没有 CRUD 和前端管理页 | 🟡 | 运维效率 |
| 3 | 9 个 Java 文件超过 200 行（最大 477 行），单体职责过重 | 🟡 | 可维护性 |
| 4 | 没有 Dockerfile 和 docker-compose.yml | 🟡 | 部署门槛 |
| 5 | 没有 CI/CD 流水线 | 🟡 | 发布效率 |
| 6 | `init.sql` 48k 行（含大量 Sakila 示例数据），版本管理困难 | 🟠 | 新人上手 |
| 7 | 没有 @ConfigurationProperties，自定义配置散落在 yml 中无类型安全 | 🟠 | 重构风险 |
| 8 | `sql/old/` 和 `sql/Finance/` 目录是老项目遗留 | 🟢 | 项目整洁度 |
| 9 | 缺少 Spring Boot Actuator 健康检查端点 | 🟢 | 运维监控 |
| 10 | 只有 6 次 Git 提交，缺少 commit convention | 🟢 | 协作成本 |

---

## 二、优先级排序

```
影响大 + 紧急  →  Phase 1 质量加固（立即做）
影响大 + 不紧急 →  Phase 2 功能补全 + Phase 3 工程化
影响小 + 紧急  →  Phase 5 安全加固（并行做）
影响小 + 不紧急 →  Phase 4 架构优化 + 收尾清理
```

---

## 三、Phase 1 — 质量加固（建议立即开始）

### 目标：让核心逻辑有测试保护，重构时不慌

#### 任务 1.1 — 补充核心单元测试

**现状：** 只有 5 个测试文件，集中在 `service/` 层的安全/权限相关。

**需要补充的测试目标：**

| 模块 | 文件 | 测试重点 | 预估用例数 |
|------|------|---------|:----------:|
| Tools | `ExecuteSqlTool.java` | SQL 执行成功/失败/权限改写/超时 | 8 |
| Tools | `ValidateSqlTool.java` | 各类 SQL 语法校验 | 6 |
| Tools | `CalculateTool.java` | 环比/占比/贡献度计算 | 5 |
| Tools | `DescribeTablesTool.java` | Schema 描述逻辑 | 3 |
| Service | `MinioService.java` | 上传/下载/删除 mock 测试 | 4 |
| Service | `SessionService.java` | 会话创建/消息流转 | 5 |
| Service | `FileManageService.java` | 文件解析/向量化 | 6 |
| Config | 所有 `*Config.java` | 配置类 Bean 加载验证 | 8 |
| Auth | `AuthServiceImpl.java` | 登录/登出/Token 验证 | 6 |
| Skill | `SkillManager.java` | Skill 加载/启停/删除 | 5 |

**验收标准：**
- `mvn test` 全部通过
- 测试覆盖 `service/` 和 `tools/` 两个核心包
- Mock 外部依赖（MySQL/Redis/MinIO/LLM API），单元测试不依赖真实服务

---

#### 任务 1.2 — 拆分超大文件

**超过 200 行的 Java 文件（9 个）：**

| 文件 | 当前行数 | 建议 |
|------|:--------:|------|
| `UserService.java` | 477 | 拆为 UserCrudService + UserPermissionService + UserValidationService |
| `CheckdataAgent.java` | 444 | 拆为 AgentConfig + AgentBuilder + AgentPromptLoader（或保持不动，作为 Agent 编排主类） |
| `SqlSafetyGuard.java` | 326 | 拆为 SqlReadOnlyChecker + SqlLimitEnforcer + SqlExplainRunner |
| `FileManageService.java` | 312 | 拆为 FileParseService + FileEmbeddingService + FileStorageService |
| `SessionService.java` | 303 | 拆为 ConversationService + SessionMessageService |
| `SkillManager.java` | 306 | 拆为 SkillLoader + SkillStore + SkillValidator |
| `AuthServiceImpl.java` | 254 | 保持不动（职责单一，只是流程长） |
| `ExplainPrecheckService.java` | 226 | 保持不动（单一职责） |
| `MschemaIntrospector.java` | 208 | 保持不动（单一职责） |

**拆分原则：**
- 每个 Service 类只负责一个领域
- 被拆出的子 Service 用构造器注入
- 先写测试 → 再重构 → 确保行为不变（测试驱动重构）

---

#### 任务 1.3 — 清理 sql 目录

**现状：**
```
sql/
├── init.sql          ← 48,306 行（大文件，含表结构 + Sakila 完整数据）
├── fix_agentx_session.sql
├── Finance/          ← 老项目遗留的 Indexes_20260817.sql、System_Tables_Full_Schema.sql 等
├── png/              ← 实习评定表截图 + OCR 结果
├── 量化数据/          ← gen_big_table.sql + run_all_tests.ps1
└── old/              ← 2 个 legacy 备份
```

**建议调整：**
```
sql/
├── README.md              ← 说明各 SQL 文件用途
├── schema/
│   ├── 01-agentx.sql      ← AgentX 框架表（约 150 行）
│   ├── 02-user-system.sql ← 用户/角色/部门表
│   └── 03-business.sql    ← orders/order_detail 等业务表
├── seed/
│   ├── sakila-data.sql    ← 单独存放 Sakila 示例数据（可选导入）
│   └── demo-users.sql     ← admin/mgr_test/analyst_test 等演示账号
└── scripts/
    ├── fix_agentx_session.sql
    └── gen_big_table.sql
```

**好处：**
- 新人可以只导入表结构（schema），按需导入数据（seed）
- 表结构变更可以按文件版本化（01/02/03 顺序执行）
- Sakila 大数据不再阻塞 CI 中的轻量测试

---

## 四、Phase 2 — 管理后台补全

### 目标：让 Role 和 Dept 也有完整的管理页面

**现状：**
- `RoleController` 只有 `GET /sys/role/list`（只读，给用户编辑弹窗选）
- `DeptController` 只有 `GET /sys/dept/tree`（只读，给用户编辑弹窗选）
- `RoleService` / `DeptService` 注释明确写着「只读，不做 CRUD」

### 任务 2.1 — 后端补齐 CRUD

#### RoleController 扩展

```
现有：GET  /sys/role/list
新增：POST /sys/role          ← 创建角色
      PUT  /sys/role/{id}    ← 编辑角色（名称、权限码、dataScope、sort、状态）
      DELETE /sys/role/{id}  ← 删除角色（如果没有用户在使用）
      PUT  /sys/role/{id}/permissions  ← 分配权限（当前项目无权限表，可能不需要）
```

**Role DTO 建议：**
```java
public record RoleCreateDTO(
    String name,        // 角色名称
    String code,        // 角色编码（admin/mgr/analyst/staff）
    DataScope dataScope, // ALL/DEPT_AND_SUB/DEPT/SELF
    Integer sort,       // 排序
    String description, // 描述
    String status       // ACTIVE/DISABLED
) {}
```

#### DeptController 扩展

```
现有：GET  /sys/dept/tree
新增：POST /sys/dept                ← 创建部门
      PUT  /sys/dept/{id}          ← 编辑部门
      DELETE /sys/dept/{id}        ← 删除部门（递归删除子部门 或 有员工则拒绝）
      PUT  /sys/dept/{id}/move     ← 调整部门父级（拖拽排序用）
```

**Dept 删除约束：** 如果部门下还有用户，禁止删除。

---

### 任务 2.2 — 前端新建 role.html + dept.html

#### 页面设计

**Role 管理页 `role.html`：**
```
┌─────────────────────────────────────────────────────┐
│ 顶栏（common.js renderHeader 自动渲染）              │
├─────────────────────────────────────────────────────┤
│ 🔒 角色管理                     [+ 新增角色]         │
├──────┬──────┬──────────┬──────┬──────┬──────────────┤
│ 名称  │ 编码  │ 数据范围   │ 排序  │ 状态  │ 操作         │
├──────┼──────┼──────────┼──────┼──────┼──────────────┤
│ 管理员│ admin │ ALL      │ 1   │ ✅   │ 编辑  删除     │
│ 经理  │ mgr   │DEPT_AND..│ 2   │ ✅   │ 编辑  删除     │
│ 分析师│ an..  │ DEPT     │ 3   │ ✅   │ 编辑  删除     │
└──────┴──────┴──────────┴──────┴──────┴──────────────┘
```

**Dept 管理页 `dept.html`：**
```
┌─────────────────────────────────────────────────────┐
│ 顶栏                                                 │
├─────────────────────────────────────────────────────┤
│ 🏢 部门管理                     [+ 新增部门]         │
├─────────────────────────────────────────────────────┤
│ ▼ 总部                          [编辑] [删除]       │
│   │ ▼ 技术部                    [编辑] [删除]       │
│   │   ├── 前端组                [编辑] [删除]       │
│   │   └── 后端组                [编辑] [删除]       │
│   ├── 销售部                    [编辑] [删除]       │
│   └── 人事部                    [编辑] [删除]       │
└─────────────────────────────────────────────────────┘
```

#### 导航入口（common.js renderHeader）

在 `common.js` 的 navItems 中，管理员多显示两项：
```javascript
navItems.push({ key: 'role', href: 'role.html', icon: 'fa-user-shield', text: '角色' });
navItems.push({ key: 'dept', href: 'dept.html', icon: 'fa-sitemap', text: '部门' });
```

#### 新增文件清单

```
src/main/resources/static/
├── role.html          ← 角色管理页面
├── dept.html          ← 部门管理页面
├── js/
│   ├── role.js        ← 角色 Vue 逻辑
│   └── dept.js        ← 部门 Vue 逻辑
└── css/
    ├── role.css       ← 角色样式（可复用 users.css 风格）
    └── dept.css       ← 部门树样式
```

#### 开发顺序

```
Step 1 — 后端 RoleService 补 CRUD 方法 + RoleController 补接口
Step 2 — 后端 DeptService 补 CRUD 方法 + DeptController 补接口
Step 3 — 编写 role.html + role.js + role.css（可复制 users.html 改）
Step 4 — 编写 dept.html + dept.js + dept.css
Step 5 — common.js renderHeader 加 role/dept 导航项
Step 6 — 测试 CRUD 全流程
```

---

## 五、Phase 3 — 工程化 & 部署

### 目标：让部署变成一条命令

### 任务 3.1 — Dockerfile + docker-compose.yml

#### Dockerfile

```dockerfile
# 多阶段构建：Maven 编译 → JDK 运行
FROM maven:3.9-eclipse-temurin-21 AS builder
WORKDIR /app
COPY pom.xml .
RUN mvn dependency:go-offline -B
COPY src ./src
RUN mvn clean package -DskipTests -B

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
ENV JAVA_OPTS="-Xms256m -Xmx512m"
COPY --from=builder /app/target/checkdata-agent-1.0.0-SNAPSHOT.jar app.jar
COPY skills ./skills
EXPOSE 8889
ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar app.jar"]
```

#### docker-compose.yml（本地一键起全套）

```yaml
version: "3.9"
services:
  mysql:
    image: mysql:8.0
    environment:
      MYSQL_ROOT_PASSWORD: rootpass
      MYSQL_DATABASE: checkdata_agent
    ports: ["3306:3306"]
    volumes:
      - mysql-data:/var/lib/mysql
      - ./sql/schema:/docker-entrypoint-initdb.d  # 首次启动自动导入
    healthcheck:
      test: ["CMD", "mysqladmin", "ping", "-h", "localhost"]
      interval: 10s
      timeout: 5s
      retries: 5

  postgres:
    image: pgvector/pgvector:pg16
    environment:
      POSTGRES_PASSWORD: postgres
      POSTGRES_DB: vector_store
    ports: ["5432:5432"]
    volumes:
      - pg-data:/var/lib/postgresql/data

  redis:
    image: redis:7-alpine
    ports: ["6379:6379"]

  minio:
    image: minio/minio
    environment:
      MINIO_ROOT_USER: root
      MINIO_ROOT_PASSWORD: minio12345
    command: server /data --console-address ":9001"
    ports: ["9000:9000", "9001:9001"]
    volumes:
      - minio-data:/data

  app:
    build: .
    depends_on:
      mysql: { condition: service_healthy }
      redis: { condition: service_started }
      postgres: { condition: service_started }
      minio: { condition: service_started }
    environment:
      SPRING_DATASOURCE_URL: jdbc:mysql://mysql:3306/checkdata_agent?useUnicode=true&characterEncoding=utf8&useSSL=false&allowPublicKeyRetrieval=true
      SPRING_DATASOURCE_USERNAME: root
      SPRING_DATASOURCE_PASSWORD: rootpass
      SPRING_DATA_REDIS_HOST: redis
      SPRING_DATA_REDIS_PORT: 6379
      EMBEDDINGS_STORE_HOST: postgres
      EMBEDDINGS_STORE_PORT: 5432
      EMBEDDINGS_STORE_USER: postgres
      EMBEDDINGS_STORE_PASSWORD: postgres
      MINIO_ENDPOINT: http://minio:9000/
      MINIO_ACCESS_KEY: root
      MINIO_SECRET_KEY: minio12345
      SKILLS_DIRECTORY: /app/skills
      # 以下三个必填，请在 .env 文件中配置
      SPRING_AI_DEEPSEEK_API_KEY: ${DEEPSEEK_API_KEY}
      SPRING_AI_OPENAI_API_KEY: ${DASHSCOPE_API_KEY}
    ports: ["8889:8889"]
    volumes:
      - ./skills:/app/skills
    restart: unless-stopped

volumes:
  mysql-data:
  pg-data:
  minio-data:
```

#### .env.example

```
# 复制为 .env 后填写真实值
DEEPSEEK_API_KEY=sk-xxxxxxxxxxxxxxxxxxxxxxxx
DASHSCOPE_API_KEY=sk-xxxxxxxxxxxxxxxxxxxxxxxx
```

**验收标准：** `docker compose up -d` 一条命令起全套（MySQL、PG、Redis、MinIO、Spring Boot）。

---

### 任务 3.2 — 加 Spring Boot Actuator + 健康检查

**pom.xml 新增依赖：**
```xml
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-actuator</artifactId>
</dependency>
```

**application.yml 新增：**
```yaml
management:
  endpoints:
    web:
      exposure:
        include: health,info,metrics,prometheus
  endpoint:
    health:
      show-details: always
  health:
    redis:
      enabled: true
    db:
      enabled: true
```

**效果：** 访问 `http://localhost:8889/actuator/health` 可以看到 MySQL、Redis、PGVector 连接状态。

---

### 任务 3.3 — CI/CD（GitHub Actions）

**新增 `.github/workflows/ci.yml`：**

```yaml
name: CI
on:
  push:
    branches: [main]
  pull_request:

jobs:
  test:
    runs-on: ubuntu-latest
    services:
      mysql:
        image: mysql:8.0
        env:
          MYSQL_ROOT_PASSWORD: rootpass
          MYSQL_DATABASE: checkdata_agent
        ports: ["3306:3306"]
        options: >-
          --health-cmd="mysqladmin ping"
          --health-interval=10s --health-timeout=5s --health-retries=5
      redis:
        image: redis:7-alpine
        ports: ["6379:6379"]
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: "21"
          cache: maven
      - run: mvn clean test -B -Xms512m
```

**新增 `.github/workflows/deploy.yml`（可选，部署到 Railway/Render）：**
```yaml
name: Deploy
on:
  push:
    branches: [main]
jobs:
  deploy:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: railwayapp/setup-railway-action@v1
      - run: railway up
        env:
          RAILWAY_TOKEN: ${{ secrets.RAILWAY_TOKEN }}
```

---

## 六、Phase 4 — 架构优化

### 任务 4.1 — 引入 @ConfigurationProperties

**现状：** 所有自定义配置散落在 yml 字符串里，没有类型安全。

**示例：** `embeddings.store.*` → `EmbeddingStoreProperties`

```java
@ConfigurationProperties(prefix = "embeddings.store")
public record EmbeddingStoreProperties(
    String host,
    int port,
    String database,
    String user,
    String password
) {}
```

然后在主类或 Configuration 上加 `@EnableConfigurationProperties(EmbeddingStoreProperties.class)`。

**需要改造的配置组：**
```
embeddings.store.*     → EmbeddingStoreProperties
minio.*                → MinioProperties  （已有 MinioConfig，但可能可以用 @ConfigurationProperties 替换）
data-agent.*           → DataAgentProperties（嵌套 chart、safety、schema、data-permission、sensitive-filter）
file.*                 → FileProperties
multimodal.*           → MultimodalProperties
tavily.*               → TavilyProperties
skills.*               → SkillsProperties
```

---

### 任务 4.2 — 清理遗留文件

```
删除或归档：
  sql/old/              ← legacy 备份已无意义
  sql/Finance/          ← 老项目遗留
  sql/png/              ← 实习评定表截图不属于代码库（可以放 docs/ 或 Git LFS）
  sql/量化数据/run_all_tests.ps1  ← 放到 scripts/
  target/               ← .gitignore 已包含，确认不要提交
  fix-chat.js           ← 根目录的临时修复脚本
```

---

### 任务 4.3 — 前端代码组织

**现状：** 5 个 JS 文件，全局变量，没有模块化。

**建议（渐进式，可选）：**
- 短期：保持现状（Vue 3 CDN + 原生 JS 对这个体量够用）
- 中期：考虑把 `common.js` 的全局函数挂载到 `window.DA = {...}` 命名空间下，避免污染全局
- 长期：如果功能持续增长，考虑引入 Vite + Vue SFC（单文件组件）

---

## 七、Phase 5 — 安全加固

| # | 任务 | 说明 |
|---|------|------|
| 1 | 生产环境强制 HTTPS | Spring Boot 配置 `server.ssl.*` 或反向代理处理 |
| 2 | Sa-Token 关闭 debug 模式 | `sa-token.debug=false` |
| 3 | CORS 白名单化 | 不建议用 `allowedOrigins("*")`，生产环境锁定 Vercel 域名 |
| 4 | SQL 注入防护 | 确认所有数据库操作走 MyBatis-Plus 参数化查询（排查是否有字符串拼接 SQL） |
| 5 | 文件上传类型校验 | 确认 MinIO 上传前有类型白名单校验（防止上传 .html 木马） |
| 6 | Rate Limiting | 对 `/auth/login` 和 Agent SSE 接口加限流（防刷） |
| 7 | 敏感配置不落日志 | 确认 `application.yml` 中的密码/API Key 不会被日志打印（常见坑：Jackson 序列化 YAML 时泄露） |
| 8 | 定时刷新密码 token 策略 | Sa-Token 的 `timeout` / `active-timeout` 是否合理 |

---

## 八、验收标准

每个 Phase 完成后，对照以下标准检查：

### Phase 1 验收
- [ ] 核心 service + tools 包测试用例 ≥ 50 个且全部通过
- [ ] 超大文件（UserService、SqlSafetyGuard 等）已拆分为单一职责类
- [ ] `sql/` 目录重构为 schema + seed + scripts 三层

### Phase 2 验收
- [ ] `GET/POST/PUT/DELETE /sys/role/*` 全部实现
- [ ] `GET/POST/PUT/DELETE /sys/dept/*` 全部实现
- [ ] `role.html` 和 `dept.html` 可访问且功能完整
- [ ] 顶部导航根据权限正确显示「角色」「部门」入口

### Phase 3 验收
- [ ] `docker compose up -d` 一键起全套
- [ ] `/actuator/health` 返回 MySQL + Redis + PGVector 状态
- [ ] Push 到 main 自动跑 `mvn test`

### Phase 4 验收
- [ ] 自定义配置全部用 `@ConfigurationProperties` 类型安全访问
- [ ] `sql/old/`、`sql/Finance/` 等遗留目录已清理

### Phase 5 验收
- [ ] CORS 白名单不包含 `*`
- [ ] `/auth/login` 有防暴力破解限流
- [ ] 敏感字段（API Key、数据库密码）不会出现在任何日志输出中

---

## 📌 推荐执行顺序

```
Week 1: Phase 1（测试 + 拆分 + SQL 重构）
Week 2: Phase 2（Role/Dept 后端 CRUD + 前端页面）
Week 3: Phase 3（Docker + Actuator + CI/CD）
Week 4: Phase 4 + Phase 5（配置优化 + 安全加固 + 清理）
```

> 每周结束后跑一次全链路回归：登录 → 聊天 → 文件上传 → 图表生成 → 用户管理。