# 管理台精修开发计划书（基于 ISSUES_BACKLOG 六条定稿）

> 日期：2026-12-17
> 需求来源：ISSUES_BACKLOG.md（用户口述 6 条，已逐条评估确认）
> 目标：角色组织瘦身（3 角色）+ 员工台/经理台业务化重构（导航页+详情弹窗+零技术字段）+ 开错单作废闭环 + 滚动条修复

---

## 一、基线

| 项 | 值 |
|----|-----|
| 代码基线 | `main @ 9182f6c`（已推送 origin） |
| 数据基线 | 紧凑演示集：40 影片 / 80 客户（name 单字段）/ 1,172 租赁+支付 1:1 / 4 销售部 |
| 依赖文档 | ISSUES_BACKLOG.md（定稿结论）|
| 工作方式 | 分支开发 → 验收 → `--no-ff` 合入 main，全程保留运行可演示状态 |

---

## 二、分支规划（5 分支串行）

### 分支 1：`feature/rbac-slim`（角色组织瘦身 · 需求 1+2+3）

**数据迁移**（scripts/sql/rbac_slim.sql，执行前 mysqldump 备份）：
1. 删 market_staff 角色（sys_role）+ 2 个市场用户（33/42）+ 2 个售后用户（32/41）的 sys_user/sys_user_dept/sys_user_role 行
2. 删 8 个市场/售后部门（212/213/222/223/232/233/312/313）；分析员/售后员的挂载收缩（11→211、24→221、25→231、26→311）
3. 删 analyst 角色 + 5 个分析员账号（11/24/25/26/27）及 sys_user_role/sys_data_table_permission 对应行
4. 删 market_staff 的 6 条表权限行；employee 角色改名"销售员工"
5. 新增华南大区经理演示账号（huanan_mgr，manager，挂 301）

**代码清理**：
- BizViewService/BizViewController：删 market 三接口（hot/stock/era）与 analyst 三接口（compare/categories/pricebands）及对应方法、isMarket/isAnalyst 分支
- 前端 data.js/data.html：删 isMarket、isAnalyst 模板与加载逻辑
- TableQueryService：删 market_staff 的 payment.amount 放行逻辑
- 验收脚本：删 market/analyst 用例，新增华南经理用例

**交付标准**：角色表 3 行（admin/manager/employee）；部门树 23 个节点（31-8）；登录 huanan_mgr 成功且只见广州；market/analyst 账号登录失败；旧验收脚本（改后）全过。

---

### 分支 2：`feature/customer-model`（客户模型与金额策略 · 需求 4 数据部分）

1. **customer 去 email、加 phone**（scripts/sql/migrate_customer_phone.sql + demo_data_reset.sql 同步）：
   - `ALTER TABLE customer DROP COLUMN email, ADD COLUMN phone VARCHAR(20) NOT NULL COMMENT '联系电话' AFTER name`
   - 重置脚本客户数据补中文手机号；展示字段=登记字段（姓名/电话/城市）
2. **金额策略落地**：员工看 payment/rental 金额完整（修掉旧表格接口里员工自己订单被 **** 的残留矛盾）；经理明细 ****、聚合完整（现有逻辑核对）；admin 完整
3. **脱敏清理**：SENSITIVE_COLUMNS 删 customer.email 条目；maskEmail 仅保留内部使用或无引用则删
4. 全部代码引用改造：BizViewService/TableQueryService 的 email 查询与列、前端展示列、验收脚本

**交付标准**：DESC customer 无 email 有 phone；员工工作台/开单核对显示完整电话；旧表格接口员工看自己订单金额为真实数字；演示重置脚本可重跑。

---

### 分支 3：`feature/workbench-redesign`（员工台 5 导航页 · 需求 4 员工部分 + 需求 5 员工侧）

**页面结构**（普通用户无"数据管理"tab，仅 admin 保留）：
1. 常驻区：问候条（[发起租赁]主按钮）→ 今日快报（**纯展示** 4 卡：今日开单/收款/应还/超期）→ 本月业绩（进度条+环比）
2. 五个导航页（默认"待办催还"，带实时计数徽章）：
   - 待办催还：客户｜影片｜**电话完整**｜借出日｜超期天数（红徽章）｜[登记归还]
   - 在租清单：客户｜影片｜借出日｜应还日｜剩余天数｜[登记归还]
   - 我的订单：客户｜影片｜金额｜时间｜状态徽章 → 详情弹窗（含该客户历史租赁 + [作废]）
   - 我的客户：头像｜姓名｜标签｜累计单量｜最近到店｜电话｜城市 → 客户详情（标签/累计消费/常用分类/电话/最近租赁）
   - 影片目录：片名｜分类｜评级｜费率｜在架库存｜[租给客户]（预选开单）→ 影片卡片
3. **开单弹窗增强**：客户选择带电话+城市+标签+累计单量核对卡；搜不到 → [登记新客户]（姓名/电话/城市下拉 → 自动建地址，保存后自动选中继续开单，入审计）
4. **员工作废**：订单详情 [作废]——当天+本人+未归还；软作废（灰显+已作废徽章）
5. **数据层**：rental/payment 加 `cancelled TINYINT NOT NULL DEFAULT 0` 列（迁移 SQL）；作废=两表同事务置 1 + 审计 `biz.cancel`（操作人+原因）；统计口径排除作废单；后端新增/改造：workbench 五页接口（含详情弹窗数据）、registerCustomer、cancelOrder（员工级）、films 目录增强（分类/评级/库存/热度）

**交付标准**：sh_sales 登录即工作台（无数据管理 tab）；五个导航页切换流畅、徽章实时；登记新客户→立即开单成功（审计有记录）；错单当天可作废（灰显）；昨日错单作废被拒（提示找经理）。

---

### 分支 4：`feature/manager-console-redesign`（经理台 6 导航页 · 需求 4 经理部分 + 需求 5 经理侧）

1. 常驻区：经营条（scope 三层切换 + 本月/上月/累计）→ 今日快报（纯展示 4 卡）→ KPI 4 卡+环比 → 近 14 天趋势
2. 六个导航页：
   - T1 经营总览（默认）：热门 TOP5 + 分类排行条 + 库存健康（热销/滞销/缺货）——原分析台/选品台能力并入
   - T2 下属对比：大区→分公司三列对比（笔数/营收/客单价/超期数）；分公司→销售部；销售部 scope 隐藏
   - T3 员工表现：名次/姓名/单量/营收/客单价/环比 → 员工明细弹窗（日趋势+经手超期数）
   - T4 订单：**日期筛选**（选日→流水+当日合计卡+按员工小计）+ 全部订单分页 + 状态筛选（全部/超期/在租/已归还/已作废）+ [作废]
   - T5 客户价值：姓名/电话/标签/累计单量/最近到店 → 客户详情
   - T6 影片目录：片名/分类/评级/费率/在架库存/热销标记 → 影片卡片
3. **经理兜底作废**：本 scope + 未归还（不限天）+ 原因下拉（选错客户/选错影片/重复开单/金额错误/其他）必填 + 审计
4. 后端：managerOverview 扩展下属对比、员工明细、订单日期聚合、作废（经理级）等接口；前端按 T1-T6 重构

**交付标准**：mgr_test（华东）与 huanan_mgr（华南）各自登录见对应区域；三层切换+T2 联动；订单页选 12-16 见当日流水与合计；经理作废隔天错单成功（填原因）；销售部主管（31）登录无 T2 页。

---

### 分支 5：`feature/scrollbars`（滚动条修复 · 需求 6）

1. 数据管理侧边栏：`max-height: calc(100vh - 100px); overflow-y: auto`
2. 数据表区域：容器纵向滚动（`max-height: calc(100vh - 240px); overflow-y: auto`）+ 表头吸顶固定；横向滚动保留
3. 细窄自定义滚动条样式（明暗主题适配）
4. 员工台/经理台导航页列表同样规则（内部滚动+固定表头）

**交付标准**：14 表侧栏可完整滚动；表格行多时列名固定可见；滚动条样式与主题一致。

---

## 三、合并顺序

```
main@9182f6c
  │
  ├─ feature/rbac-slim              ← 分支1（数据迁移前先 mysqldump 备份）
  ├─ feature/customer-model         ← 分支2
  ├─ feature/workbench-redesign     ← 分支3（cancelled 列迁移在此分支）
  ├─ feature/manager-console-redesign ← 分支4
  └─ feature/scrollbars             ← 分支5
```
每分支：开发 → 自测 → `git commit` → `git checkout main` → `git merge --no-ff`；完成后统一跑全套验收脚本 + 推送。

---

## 四、验收 Checklist

### 按角色（演示数据）

| 账号 | 期望 |
|------|------|
| admin | 完整数据管理（CRUD/导入导出/14 表浏览+滚动条）；审计可查 biz.cancel |
| mgr_test（华东经理） | 经营台 6 导航页；三层切换；日期对账；隔天错单作废（填原因） |
| huanan_mgr（华南经理，新增） | 只看广州；scope 只有华南一层 |
| sh_sales_lead（销售部主管） | 无 T2 下属对比页；只看上海销售部 |
| sh_sales（销售员） | 工作台 5 导航页；开单（含登记新客户）；当天作废；无数据管理 tab |

### 按需求条

- [x] 1：market_staff/analyst 角色消失；市场/售后部消失；选品台/分析台代码删除；4 个演示账号删除
- [x] 2：对比矩阵+分类排行出现在经理台 T1/T2；价格带无入口
- [x] 3：角色表 3 行；employee 名"销售员工"；huanan_mgr 可登录
- [x] 4：普通用户无数据管理 tab；员工台/经理台导航页按定稿字段展示；客户无 email 有 phone；电话完整；经理明细金额 ****
- [x] 5：员工当天可作废本人未归还单（灰显留痕）；经理可作废本 scope 未归还单（必填原因）；已归还单不可作废；订单页日期筛选+当日合计+员工小计；审计 biz.cancel
- [x] 6：侧栏与表区内部滚动、表头固定、滚动条样式适配主题

### 回归

- [x] 更新后的验收脚本全套通过（删 market/analyst 用例、加华南经理/作废/滚动相关用例）
- [x] 演示数据重置脚本可一键重跑，重跑后全部功能正常

---

## 五、风险与回滚

| 风险 | 缓解 |
|------|------|
| 删角色/部门/账号不可逆 | 每个数据迁移分支动库前 mysqldump 备份；迁移脚本独立成文件可审计 |
| 前端重构量大（两个工作台） | 分支 3/4 各自独立、串行合并；每导航页完成即自测 |
| 作废影响统计口径 | cancelled 列默认 0；所有聚合 SQL 统一 `AND cancelled = 0`，验收核对总营收不因作废波动 |
| 旧验收脚本与新结构冲突 | 随各分支同步更新脚本；最终统一跑全套 |

---

## 六、历史

| 版本 | 日期 | 说明 |
|------|------|------|
| v1 | 2026-12-17 | 基于 ISSUES_BACKLOG 六条定稿产出 5 分支开发计划书（等待开工命令） |
| v2 | 2026-12-17 | 5 分支开发完成并全部合入 main：rbac-slim(3角色/23部门/华南经理) / customer-model(phone+金额策略) / workbench-redesign(员工台5导航页+作废) / manager-console-redesign(经理台6导航页+兜底作废) / scrollbars(内部滚动+吸顶表头)；三套验收 44+46+30 全过；重置脚本重跑验证通过 |
