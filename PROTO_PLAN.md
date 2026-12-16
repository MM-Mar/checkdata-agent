# Phase 8.5 Proto 修复计划

## 基线

- `main @ d63d5d6`：v3 原型 + P0 可信度修复已合并
- 单文件交付：`checkdata-agent/proto_permission.html`
- 本地预览：`http://localhost:8099/proto_permission.html`
- 计划生成日：2026-12-16

---

## 分支 1：`feature/proto-P1-consistency-fixes`

### P1-4 · Analyst KPI 全量值 vs 6 部门 scope

| 项 | 内容 |
|----|------|
| **优先级** | P1 |
| **问题** | `anlayHome()` KPI 卡写死全量 599/$67,406/16,044，但 scope-bar 显示 cross_analyst 范围是 `dept_id IN (211,212,213,221,222,223)` 6 个部门。上面说过滤了，下面数字没过滤。 |
| **改什么** | KPI 数字改 6 部门估算值：客户 ~240、租赁 ~6,400、营收 ~$27,000、活跃部门 6 个。每张 KPI 卡底部加小字标注 `scope: dept_id IN (...)`。 |
| **交付标准** | 点开 Analyst 首页，KPI 数字约为全量的 2/5（6 部门 / ~15 业务部门），与 scope-bar 范围一致，不再是全集团数。 |

### P1-5 · anlayQuery dept_id 可编辑绕过行级权限

| 项 | 内容 |
|----|------|
| **优先级** | P1 |
| **问题** | 聚合查询构建器里 `<input value="2" style="width:60px">` 是可编辑输入框，cross_analyst 的 deptIds 是 `[211,212,213,221,222,223]`，用户可以手动改成任意 dept_id 绕过权限。 |
| **改什么** | 删除 `<input>`，改成只读 chip 展示：`dept_id IN (211,212,213,221,222,223) 🔒 后端强制注入`，不可编辑。 |
| **交付标准** | 查询构建器不再有可编辑 dept_id 字段，前端提示"范围由后端注入"。 |

### P1-6 · Manager 三层切换时 trend/hot/staff 不联动

| 项 | 内容 |
|----|------|
| **优先级** | P1 |
| **问题** | `mgrKpi()` 读 `scopeLevels[scopeSelIdx]`，KPI 数字随范围变 ✅；但 `mgrTrend()` 的 days 数组、`mgrHot()` 的 TOP5、`mgrStaff()` 的员工列表都是写死的——切到"上海销售部（2 人）"仍显示 5 个员工、趋势图不变。 |
| **改什么** | `scopeLevels` 每档加 `trends[]`、`hot[]`、`staff` 子数据结构；`mgrTrend/mgrHot/mgrStaff` 三个函数改为从 `scopeLevels[scopeSelIdx]` 读取数据渲染。 |
| **交付标准** | 切 Manager scope：华东大区 → 上海分公司 → 上海销售部，KPI/trend 图/热门影片/员工排行全部同步变成对应层级的量级。"上海销售部"档只渲染 2 个员工。 |

### P1-7 · mgrKpi dept_id IN 表达与 scope-bar 不一致

| 项 | 内容 |
|----|------|
| **优先级** | P1 |
| **问题** | `mgrKpi()` 内文写 `DEPT_AND_SUB 视角 · 数据来自 subtree dept_id IN (201 的所有子节点)`，而 scope-bar 同一页面显示 `dept_id IN (201,210,211,212,213,220,221,222,223,230,231,232,233)`——同一过滤条件两处表达不一致。 |
| **改什么** | mgrKpi 内文也复用 `deptSubtree(curScope.rootId).join(',')`，与 scope-bar 完全一致。 |
| **交付标准** | 同一页 scope-bar 和 KPI 内文的 IN 括号内容一字不差。 |

**P1 分支 Commit 信息**：
```
fix(proto-P1): 数据一致性 - Analyst KPI改6部门值 / QueryBuilder dept_id改只读chip / Manager三层trend+hot+staff联动 / mgrKpi dept_id IN统一
```

---

## 分支 2：`feature/proto-P2-polish`

### P2-8 · 排名 charAt 逻辑脆弱

| 项 | 内容 |
|----|------|
| **优先级** | P2 |
| **问题** | `'🥇🥈🥉'.charAt(i) || (i+1).toString()`——第 4 名 `charAt(3)` 返回空字符串，靠 `||` fallback，逻辑脆弱且可读性差。 |
| **改什么** | 改：`const medals = ['🥇','🥈','🥉']; const rank = medals[i] || (i+1);` |
| **交付标准** | 第 4/5 名稳定显示数字"4"/"5"，前 3 名显示奖牌 emoji。 |

### P2-9 · market_staff 金额规则未入库

| 项 | 内容 |
|----|------|
| **优先级** | P2 |
| **问题** | Market staff 看到 payment.amount=$4.99 完整金额（选品定价需要，合理），但 `adminPermConfig()` 权限配置表里只有 `manager/analyst/employee → replace_with_asterisks` 这条规则，market_staff 没被列进任何规则——权限配置查不到，属于"靠前端硬编码"的规则。 |
| **改什么** | adminPermConfig 加一行：`payment.amount → market_staff → visible（选品定价需要）`；marketMask 页面标注"此规则不在 sys_data_table_permission 表，靠 roleCode=market_staff 在前端放行"。 |
| **交付标准** | Admin 权限配置表能查到 market_staff 的金额可见规则，Market 用户范围页提示架构限制。 |

### P2-10 · Employee 邮箱脱敏格式两处不一致

| 项 | 内容 |
|----|------|
| **优先级** | P2 |
| **问题** | Employee 角色内，`empCustomers()` 显示 `mary***@...`（丢域名），`empTable('customer')` 显示 `M***@sakila.org`（保留域名），同一角色两处脱敏格式不同。 |
| **改什么** | 统一成 `mary***@sakila.org`（首字母 + *** + 完整域名）。 |
| **交付标准** | Employee 所有页面的邮箱脱敏格式一致：小写首字母 + *** + @sakila.org 完整域名。 |

### P2-11 · Admin 部门管理页是空壳

| 项 | 内容 |
|----|------|
| **优先级** | P2 |
| **问题** | v3 主打 DEPT_TREE 是核心建模，但 Admin 侧边栏点"部门管理"（`adminDepts()`）显示"（略）"，最该展示真实部门树的地方是空的。 |
| **改什么** | 把 `DEPT_TREE` 渲染成缩进树形表格，列：节点名、层级、parent、sub 数、挂载用户数、data_scope 分布。 |
| **交付标准** | Admin 侧边栏点"部门管理"看到 36 个节点的层级树，能看到每个节点挂了几个用户、都是什么 role。 |

### P2-12 · Employee 业绩排名泄露聚合信息

| 项 | 内容 |
|----|------|
| **优先级** | P2 |
| **问题** | `empPerf()` 显示"部门排名 第 5/5 名"——dataScope=SELF 的用户不应该看到"部门 5 人里我排第几"这种聚合信息，既是权限泄露又是负向激励。 |
| **改什么** | 改成纯个人指标：本月目标完成率 72%、本月完成租赁 47 笔、本月营收 $188.53，去掉任何排名/部门对比。 |
| **交付标准** | Employee 业绩页没有任何"排名""最高""平均"等聚合信息，全部是个人绝对值。 |

**P2 分支 Commit 信息**：
```
fix(proto-P2): 设计细节 - 排名charAt改数组 / adminPermConfig补market_staff金额规则 / Employee邮箱脱敏统一 / Admin部门树渲染 / Employee排名改个人目标
```

---

## 合并顺序

```
main@d63d5d6
  │
  ├─ git checkout -b feature/proto-P1-consistency-fixes
  ├─ 完成 P1-4 / P1-5 / P1-6 / P1-7
  ├─ git commit -m "fix(proto-P1): 数据一致性 - Analyst KPI改6部门值 / QueryBuilder dept_id改只读chip / Manager三层trend+hot+staff联动 / mgrKpi dept_id IN统一"
  ├─ git checkout main
  ├─ git merge --no-ff feature/proto-P1-consistency-fixes -m "merge: proto P1数据一致性修复"
  │
  └─ git checkout -b feature/proto-P2-polish
     ├─ 完成 P2-8 / P2-9 / P2-10 / P2-11 / P2-12
     ├─ git commit -m "fix(proto-P2): 设计细节 - 排名charAt改数组 / adminPermConfig补market_staff金额规则 / Employee邮箱脱敏统一 / Admin部门树渲染 / Employee排名改个人目标"
     ├─ git checkout main
     └─ git merge --no-ff feature/proto-P2-polish -m "merge: proto P2设计细节修复"
```

---

## 验收 Checklist

### 按角色验

| 角色 | 点开首页 | scope-bar 显示 | KPI 数字 | 行数据 |
|------|---------|---------------|---------|--------|
| **Admin** | 运维台 | 🌐 全集团 | 全量 46K 行 | 全字段完整，含 email/password |
| **Manager (华东)** | 经营视图 | 🌳 IN(201,210,...,233) · 9部门 | 6,421/$27,078/238/12 | 上海+杭州+南京 合并数据 |
| **Manager (上海)** | 经营视图 | 🌳 IN(210,211,212,213) · 3部门 | 2,358/$9,971/86/5 | 仅上海数据 |
| **Manager (销售部)** | 经营视图 | 🌳 IN(211) · 0子部门 | 921/$3,890/34/2 | 仅上海销售部，只 2 个员工 |
| **Analyst** | 分析看板 | 📂 IN(211..223) · 6部门 | ~240/~6,400/~$27K | 聚合表，无可编辑 dept_id 字段 |
| **Market** | 明细视图 | 📂 IN(211,212,213) · 3部门 | 无 KPI 卡 | 明细行、脱敏 phone/email、无导出按钮 |
| **Employee** | 工作台 | 👤 WHERE user_id=20 | 个人 47/$188，无排名 | 仅自己经手的行，email=首字母***@sakila.org |

### 按权限验

| 维度 | Admin | Manager | Analyst | Market | Employee |
|------|-------|---------|---------|--------|----------|
| data_scope | ALL | DEPT_AND_SUB | DEPT | DEPT | SELF |
| 15 表可查 | ✅ | ✅ | ✅ | ✅ | ✅（强制 SELF 过滤） |
| 可导出 | ✅ | ❌ | ❌ | ❌ | ❌ |
| CRUD | ✅ | ❌ | ❌ | ❌ | ❌ |
| email 脱敏 | 完整 | M***@... | SHA256(...) | mary***@... | mary***@sakila.org |
| amount 脱敏 | $4.99 | **** | SUM/AVG 聚合 | $4.99（规则标注） | $4.99 |
| dept_id 技术列 | 可见 | 可见 | 可见 | 隐藏 | 隐藏 |

### 按架构验

- [ ] Manager scopeSelIdx 三层切换，KPI + trend + hot + staff 全部联动
- [ ] Analyst 首页 KPI ≈ 6 部门量，非全量
- [ ] QueryBuilder dept_id 只读 chip，无 input
- [ ] scope-bar 和 KPI 内文的 IN 括号内容一字不差
- [ ] 无编造数据残留（中关村店/五道口店/望京店/赵小明/张经理）
- [ ] Employee 无排名/聚合泄露

---

## 历史

| 版本 | 日期 | 说明 |
|------|------|------|
| v1 | - | 单页 22 表树，所有角色共享同页 → 三层错误 |
| v2 | - | 四产品分叉原型（Admin/Manager/Analyst/Employee） |
| v3 | 2026-12-16 | 基于真实 sys_role/sys_dept 重写：5 角色、DEPT_TREE、Manager 三层、cross_analyst |
| v3-P0 | 2026-12-16 | P0 可信度修复：customer WHERE 字段、userId 统一、demo 数据 |
| v3-P1 | TBD | 数据一致性（本计划第一分支） |
| v3-P2 | TBD | 设计细节（本计划第二分支） |