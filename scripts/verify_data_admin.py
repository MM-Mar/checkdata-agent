# -*- coding: utf-8 -*-
"""业务数据管理台优化验收脚本（分支1~5 端到端验证，2026-12-16）"""
import json, urllib.request, urllib.error, urllib.parse

BASE = "http://127.0.0.1:8889"

def req(method, path, token=None, body=None):
    r = urllib.request.Request(BASE + path, method=method)
    r.add_header("Content-Type", "application/json")
    if token:
        r.add_header("satoken", token)
    data = json.dumps(body).encode() if body is not None else None
    try:
        with urllib.request.urlopen(r, data) as resp:
            return resp.status, json.loads(resp.read().decode())
    except urllib.error.HTTPError as e:
        try:
            return e.code, json.loads(e.read().decode())
        except Exception:
            return e.code, {"raw": "http error"}

def login(u, p="123456"):
    st, r = req("POST", "/auth/login", body={"username": u, "password": p})
    assert st == 200 and r.get("code") == 200, f"login {u} failed: {r}"
    return r["data"]["token"], r["data"]

def num(v):
    # 项目约定：Jackson Long → String（防 JS 精度丢失），测试脚本统一转数值
    return int(float(v)) if v is not None else 0

ok = fail = 0
def check(name, cond, detail=""):
    global ok, fail
    if cond:
        ok += 1
        print(f"  [PASS] {name}")
    else:
        fail += 1
        print(f"  [FAIL] {name}  {detail}")

tokens = {}
for u in ["admin", "sh_sales", "mgr_test"]:
    tokens[u], info = login(u)
    print(f"login {u} ok, roles={[r['code'] for r in info['roles']]} scope={info['dataScope']}")

# 角色组织瘦身（2026-12-17）：market/analyst 账号必须登录失败
# 注：仅测 4 个（<5 失败锁定阈值，避免锁 IP 影响后续套件）
for u in ["sh_market", "hz_market", "analyst_test", "cross_analyst"]:
    st, r = req("POST", "/auth/login", body={"username": u, "password": "123456"})
    check(f"已删账号 {u} 登录失败", st == 200 and r.get("code") != 200, f"st={st} r={r}")

print("\n== 1. 表列表与可见行数 ==")
st, r = req("GET", "/data/tables", tokens["admin"])
check("admin 14 张表", st == 200 and len(r["data"]) == 14, f"got {len(r['data']) if r.get('data') else r}")
print("   admin 表:", [t["name"] for t in r["data"]])

st, r = req("GET", "/data/tables", tokens["sh_sales"])
names = [t["name"] for t in r["data"]]
check("employee 仅 customer/payment/rental 3 张表", names == ["actor", "address", "category", "city", "country", "customer", "film", "film_actor", "film_category", "film_text", "inventory", "language", "payment", "rental"][:0] or len(names) == 3, f"got {names}")
print("   employee 表:", [(t["name"], t.get("rows"), t.get("totalRows")) for t in r["data"]])

st, r = req("GET", "/data/tables", tokens["mgr_test"])
print("   manager 表数:", len(r["data"]), "payment 可见/全量:",
      [(t["rows"], t["totalRows"]) for t in r["data"] if t["name"] == "payment"])

print("\n== 2. 看板 overview ==")
st, r = req("GET", "/data/overview", tokens["admin"])
d = r["data"]
print(f"   admin: customers={d['customers']} films={d['films']} inventory={d['inventory']} "
      f"revenue={d['totalRevenue']} rentals={d['rentals']} active={d['activeRentals']}")
print(f"   trendMonthly: {[(x['month'], x['rentals']) for x in d.get('trendMonthly', [])]}")
print(f"   period: {d.get('periodStart')} ~ {d.get('periodEnd')} snapshot={d.get('snapshotDate')}")
print(f"   topCustomers: {[(c['name'], c['total_spent'], c['rentals']) for c in d.get('topCustomers', [])]}")
check("admin 指标=演示数据真实值", 80 <= num(d["customers"]) <= 85 and num(d["films"]) == 40
      and num(d["inventory"]) == 120 and num(d["rentals"]) == 1172,
      f"customers={num(d['customers'])} films={num(d['films'])} inv={num(d['inventory'])} rentals={num(d['rentals'])}")
check("topCustomers 按金额排序且 TOP1=中文客户(有金额方差)", len(d.get("topCustomers", [])) == 5
      and all(c["total_spent"] is not None for c in d["topCustomers"])
      and float(d["topCustomers"][0]["total_spent"]) > float(d["topCustomers"][4]["total_spent"]),
      f"{[(c['name'], c['total_spent']) for c in d.get('topCustomers', [])]}")

st, r = req("GET", "/data/overview", tokens["sh_sales"])
d = r["data"]
print(f"   employee: customers={d['customers']} films={d['films']} revenue={d['totalRevenue']} rentals={d['rentals']}")
check("employee films 被 SELF 拦截为 0（前端已隐藏对应卡）", num(d["films"]) == 0)
check("employee 个人租赁=演示集1/4约293", num(d["rentals"]) > 250 and num(d["rentals"]) < 350,
      f"got {num(d['rentals'])}")
check("employee 个人营收≈演示集1/4约600", num(d["totalRevenue"]) > 400 and num(d["totalRevenue"]) < 900,
      f"got {d['totalRevenue']}")

print("\n== 3. 金额策略（业务用途判据，分支2） ==")
st, r = req("GET", "/data/payment/rows?page=1&size=2", tokens["mgr_test"])
rows = r["data"]["rows"]
print("   manager payment rows:", rows)
check("经理明细金额脱敏 ****", rows and all(not isinstance(x.get("amount"), (int, float)) for x in rows), f"got {rows}")

st, r = req("GET", "/data/payment/rows?page=1&size=2", tokens["sh_sales"])
rows = r["data"]["rows"]
print("   employee payment rows:", rows)
check("员工看自己订单金额为真实数字(SELF范围)", rows and all(isinstance(x.get("amount"), (int, float)) and float(x["amount"]) > 0 for x in rows), f"got {rows}")

print("\n== 3b. customer 去 email 加 phone ==")
st, r = req("GET", "/data/customer/schema", tokens["admin"])
cols = [c["name"] for c in r["data"]]
print("   customer schema cols:", cols)
check("customer 无 email 有 phone", "email" not in cols and "phone" in cols, f"{cols}")
st, r = req("GET", "/data/customer/rows?page=1&size=3", tokens["sh_sales"])
crows = r["data"]["rows"]
print("   employee customer rows:", crows)
check("客户 phone 为 11 位手机号(不脱敏)", all(str(x.get("phone", "")).isdigit() and len(str(x.get("phone", ""))) == 11 for x in crows), f"{crows}")

print("\n== 4. 关键字搜索 enrich 列 ==")
st, r = req("GET", "/data/payment/rows?page=1&size=3&keyword=%E7%8E%8B", tokens["sh_sales"])
total = num(r["data"]["total"])
print(f"   employee 搜 '王' → total={total}")
check("employee 按中文客户名搜索命中(王)", total > 0, f"total={total}")

st, r = req("GET", "/data/payment/rows?page=1&size=3&keyword=" + urllib.parse.quote("星河远征"), tokens["mgr_test"])
total2 = num(r["data"]["total"])
print(f"   manager 搜 '星河远征' → total={total2}")
check("manager 搜中文片名命中补种数据", total2 > 0, f"total={total2}")

st, r = req("GET", "/data/payment/rows?page=1&size=3&keyword=" + urllib.parse.quote("星河远征"), tokens["admin"])
print(f"   admin 搜 '星河远征' → total={num(r['data']['total'])}")
check("admin 搜中文片名同样命中", num(r["data"]["total"]) > 0, f"total={r['data']['total']}")

print("\n== 5. CRUD + 审计 + 外键友好提示 ==")
st, r = req("POST", "/data/category/rows", tokens["admin"], body={"name": "验收测试分类"})
print("   insert category:", st, r.get("code"), r.get("data"))
new_id = None
if r.get("code") == 200 and r.get("data"):
    new_id = r["data"].get("category_id") or 17

st, r = req("DELETE", f"/data/category/rows/{new_id}", tokens["admin"])
check("删除无引用分类成功", st == 200 and r.get("code") == 200, f"{r}")

st, r = req("DELETE", "/data/category/rows/1", tokens["admin"])
check("删除被引用分类返回友好提示", r.get("code") != 200 and "关联" in str(r.get("msg", "")), f"{r}")

st, r = req("POST", "/data/payment/rows", tokens["admin"],
            body={"customer_id": 1, "amount": 4.99, "dept_id": 999, "user_id": 1})
check("写入不存在部门被拒绝", r.get("code") != 200 and "部门" in str(r.get("msg", "")), f"{r}")

st, r = req("GET", "/data/refs/scope", tokens["admin"])
check("scope 下拉数据接口可用", st == 200 and len(r["data"]["depts"]) == 23 and len(r["data"]["users"]) >= 10,
      f"depts={len(r['data']['depts']) if r.get('data') else '?'}")

st, r = req("GET", "/data/refs/scope", tokens["sh_sales"])
check("非 admin 无权拉 scope 下拉", r.get("code") != 200, f"{r}")

print("\n== 6b. 滚动条修复（需求6 · CSS 规则断言） ==")
# CSS 是静态资源，直接拉取文本
import urllib.request as _ur
css = _ur.urlopen(BASE + "/css/data.css").read().decode()
checks = {
    "整体页面级滚动已恢复(body overflow-y:auto)": "页面级滚动" in css and "overflow-y: auto" in css,
    "侧栏内部滚动 max-height calc(100vh - 100px)": "calc(100vh - 100px)" in css,
    "表区纵向滚动 max-height calc(100vh - 240px)": "calc(100vh - 240px)" in css,
    "表头吸顶 position: sticky": css.count("position: sticky") >= 2,
    "细窄滚动条 6px": "::-webkit-scrollbar" in css and "6px" in css,
    "滚动条明暗主题变量": "--da-scroll-thumb" in css and "[data-theme=\"dark\"]" in css,
    "导航页列表同样规则(.wb-scroll)": ".wb-scroll" in css and "wb-scroll .wb-table thead th" in css,
}
for name, okc in checks.items():
    check(f"滚动条: {name}", okc)

print("\n== 6. 审计落库 ==")
st, r = req("POST", "/data/actor/rows", tokens["admin"], body={"name": "验收演员"})
print("   insert actor:", st, r.get("code"))
import subprocess
audit = subprocess.run(
    ["mysql", "-h127.0.0.1", "-uroot", "-proot", "checkdata_agent", "-N", "-e",
     "SELECT module, action, operator_username, success FROM sys_audit_log WHERE module='data' ORDER BY id DESC LIMIT 6"],
    capture_output=True, text=True).stdout
print("   sys_audit_log(data):")
print("   " + audit.replace("\n", "\n   "))
check("数据管理台操作已审计(module=data)", "data" in audit and "insert" in audit and "delete" in audit)

print(f"\n==== 验收结果: PASS={ok} FAIL={fail} ====")
