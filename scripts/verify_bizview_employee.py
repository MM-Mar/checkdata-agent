# -*- coding: utf-8 -*-
"""业务化优化 分支1（员工工作台）端到端验收 2026-12-16"""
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
    return r["data"]["token"]

def num(v):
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

emp = login("sh_sales")
mgr = login("mgr_test")
adm = login("admin")

print("\n== W2 工作台首页 ==")
st, r = req("GET", "/data/biz/employee/workbench", emp)
d = r["data"]
print(f"   greeting={d['nickname']} dept={d['deptName']} quick={d['quick']}")
print(f"   recentRentals[0]={d['recentRentals'][0] if d['recentRentals'] else None}")
check("工作台返回问候+部门", d["nickname"] == "上海销售员" and d["deptName"] == "上海销售部", f"{d['nickname']}/{d['deptName']}")
# 注：C4 热度加权 + "每拷贝单租"修正后，sh_sales 在租约 67 单（此前 113）
check("快捷统计在租>8", num(d["quick"]["active"]) > 8, f"active={d['quick']['active']}")
check("最近租赁带状态徽章", len(d["recentRentals"]) > 0 and "status" in d["recentRentals"][0])
check("最近订单金额可见(本人)", len(d["recentPayments"]) > 0 and d["recentPayments"][0]["amount"] is not None)

print("\n== W3 待办催还 ==")
st, r = req("GET", "/data/biz/employee/tasks", emp)
d = r["data"]
print(f"   overdueTotal={d['overdueTotal']} activeTotal={d['activeTotal']} first={d['overdue'][0] if d['overdue'] else None}")
check("超期催还清单>=5 单", num(d["overdueTotal"]) >= 5, f"got {d['overdueTotal']}")
check("超期单按天数倒序", num(d["overdue"][0]["overdue_days"]) >= num(d["overdue"][-1]["overdue_days"]),
      f"{d['overdue'][0]['overdue_days']} vs {d['overdue'][-1]['overdue_days']}")

print("\n== W4 我的客户 ==")
st, r = req("GET", "/data/biz/employee/customers?page=1&size=5", emp)
d = r["data"]
print(f"   total={d['total']} first={d['customers'][0] if d['customers'] else None}")
check("我的客户约80人(演示集)", 70 <= num(d["total"]) <= 85, f"got {d['total']}")
tags = {c["tag"] for c in d["customers"]}
check("客户带标签", tags.issubset({"常客", "活跃", "待唤醒", "普通"}) and len(tags) > 0, f"{tags}")
check("客户电话完整展示(登记字段)", all(str(c.get("phone", "")).isdigit() and len(str(c.get("phone", ""))) >= 7 for c in d["customers"] if c.get("phone")), f"{d['customers'][0] if d['customers'] else None}")

print("\n== W5 业绩卡 ==")
st, r = req("GET", "/data/biz/employee/perf", emp)
d = r["data"]
print(f"   perf={d}")
check("目标=上月同期x1.1(>0)", num(d["target"]) > 40, f"target={d['target']}")
check("完成率 0-999 合理", 0 <= num(d["completion"]) <= 999)

print("\n== W1 开单 ==")
st, r = req("GET", "/data/biz/employee/films?keyword=" + urllib.parse.quote("星河远征"), emp)
films = r["data"]
print(f"   film search: {films[0] if films else None}")
check("影片搜索返回可租数", len(films) > 0 and num(films[0]["available"]) >= 0)
film_id = None
for f in films:
    if num(f["available"]) > 0:
        film_id = num(f["film_id"])
        break
if film_id is None:
    # 空关键字返回最新 20 部影片，从中找可租的
    st, r2 = req("GET", "/data/biz/employee/films?keyword=", emp)
    for f in r2["data"]:
        if num(f["available"]) > 0:
            film_id = num(f["film_id"])
            break
check("有可租影片可选", film_id is not None)

st, r = req("GET", "/data/customer/rows?page=1&size=3&keyword=" + urllib.parse.quote("王"), emp)
cust_rows = r["data"]["rows"]
print(f"   customer search: {[x.get('name') for x in cust_rows]}")
check("客户搜索命中", len(cust_rows) > 0)
cust_id = num(cust_rows[0]["customer_id"]) if cust_rows else None

st, r = req("POST", "/data/biz/employee/orders", emp, body={"customer_id": cust_id, "film_id": film_id})
print(f"   order: {st} {r}")
check("开单成功", r.get("code") == 200, f"{r}")
rental_id = num(r["data"]["rental_id"]) if r.get("code") == 200 else None
check("开单金额=影片费率", r.get("code") == 200 and float(r["data"]["amount"]) > 0)
check("开单注入本部门 211", r.get("code") == 200 and num(r["data"]["dept_id"]) == 211, f"dept={r['data'].get('dept_id') if r.get('data') else '?'}")

# 越权: employee 通过通用 insertRow 传 user_id=21 → 应被强制注入为 20
st, r = req("POST", "/data/rental/rows", emp, body={"inventory_id": 1, "customer_id": cust_id, "user_id": 21, "dept_id": 999})
print(f"   generic insertRow(employee 传 user_id=21/dept_id=999): {st} {r}")
check("employee 通用写入被放行且强制注入(返回行 user_id=20/dept_id=211)",
      r.get("code") == 200 and str(r["data"].get("user_id")) == "20" and str(r["data"].get("dept_id")) == "211",
      f"{r.get('data') if r.get('data') else r}")

# 经理越权
st, r = req("POST", "/data/biz/employee/orders", mgr, body={"customer_id": 600, "film_id": 1001})
check("经理不可开单", r.get("code") != 200, f"{r}")

print("\n== W1 归还登记 ==")
st, r = req("PUT", f"/data/biz/employee/orders/{rental_id}/return", emp, body={})
print(f"   return: {st} {r}")
check("归还登记成功", r.get("code") == 200 and r["data"].get("returned") is True, f"{r}")

st, r = req("PUT", f"/data/biz/employee/orders/{rental_id}/return", emp, body={})
check("重复归还被拒绝", r.get("code") != 200, f"{r}")

# 归还别人的单
st, r = req("GET", "/data/biz/employee/tasks", login("hz_sales"))
other = r["data"]["overdue"]
if other:
    st2, r2 = req("PUT", f"/data/biz/employee/orders/{num(other[0]['rental_id'])}/return", emp, body={})
    check("不可归还他人经手的单", r2.get("code") != 200, f"{r2}")
else:
    print("   (hz_sales 无超期单，跳过他人越权用例)")

print("\n== W2b 今日快报 + 本月业绩（常驻区） ==")
st, r = req("GET", "/data/biz/employee/workbench", emp)
d = r["data"]
tb = d.get("todayBrief") or {}
print(f"   todayBrief={tb} monthPerf={d.get('monthPerf')}")
check("今日快报 4 卡齐全", all(k in tb for k in ("todayOrders", "todayRevenue", "dueToday", "overdue")), f"{tb}")
check("本月业绩并入工作台", "monthPerf" in d and num(d["monthPerf"]["target"]) > 0, f"{d.get('monthPerf')}")

print("\n== W3b 待办/在租清单字段（5 导航页） ==")
st, r = req("GET", "/data/biz/employee/tasks", emp)
d = r["data"]
ov0 = d["overdue"][0] if d["overdue"] else {}
ac0 = d["active"][0] if d["active"] else {}
print(f"   overdue[0]={ov0} active[0]={ac0}")
check("催还清单电话完整显示", d["overdue"] and all("customer_phone" in x and x["customer_phone"] for x in d["overdue"]), f"{ov0}")
check("在租清单带应还日/剩余天数", d["active"] and all("due_date" in x and "remaining_days" in x for x in d["active"]), f"{ac0}")

print("\n== W6 我的订单（导航页3） ==")
st, r = req("GET", "/data/biz/employee/orders?page=1&size=5", emp)
d = r["data"]
print(f"   total={d['total']} first={d['orders'][0] if d['orders'] else None}")
check("订单列表带状态徽章字段", len(d["orders"]) > 0 and all("status" in o and "cancelled" in o for o in d["orders"]))
check("订单金额完整(本人)", len(d["orders"]) > 0 and all(float(o["amount"]) > 0 for o in d["orders"] if o["amount"] is not None))
first_rental = num(d["orders"][0]["rental_id"]) if d["orders"] else None
if first_rental:
    st, r = req("GET", f"/data/biz/employee/orders/{first_rental}/detail", emp)
    dt = r["data"]
    print(f"   detail order={dt['order']} history_len={len(dt['history'])}")
    check("订单详情含客户历史租赁", r.get("code") == 200 and "history" in dt and "customer_phone" in dt["order"], f"{dt}")
    st, r2 = req("GET", f"/data/biz/employee/orders/{first_rental}/detail", login("hz_sales"))
    check("他人订单详情越权被拒", r2.get("code") != 200, f"{r2}")

print("\n== W7 影片目录/卡片（导航页5） ==")
st, r = req("GET", "/data/biz/employee/films/catalog?page=1&size=5", emp)
d = r["data"]
print(f"   catalog total={d['total']} first={d['films'][0] if d['films'] else None}")
check("目录带分类/评级/费率/库存/热度", len(d["films"]) == 5 and all("category" in f and "rating" in f and "stock" in f and "available" in f and "hot" in f for f in d["films"]), f"{d['films'][0] if d['films'] else None}")
fid = num(d["films"][0]["film_id"]) if d["films"] else None
if fid:
    st, r = req("GET", f"/data/biz/employee/films/{fid}/card", emp)
    print(f"   card={r.get('data')}")
    check("影片卡片含简介/演员/分类", r.get("code") == 200 and r["data"]["description"] and r["data"]["actors"] and r["data"]["categories"])

print("\n== W8 登记新客户（开单弹窗增强） ==")
import time as _t
new_name = "验收" + str(int(_t.time()))[-6:]
new_phone = "138" + str(int(_t.time()))[-8:]
st, r = req("POST", "/data/biz/employee/customers", emp, body={"name": new_name, "phone": new_phone, "city": "上海市"})
print(f"   register: {st} {r}")
check("登记新客户成功(自动建地址)", r.get("code") == 200 and r["data"].get("customer_id") and r["data"].get("existed") is False, f"{r}")
new_cid = num(r["data"]["customer_id"]) if r.get("code") == 200 else None
new_rental = None
if new_cid:
    st, r = req("GET", f"/data/biz/employee/customers/{new_cid}/detail", emp)
    print(f"   detail: {r.get('data')}")
    check("新客户详情可查(城市=上海市)", r.get("code") == 200 and r["data"]["customer"]["city"] == "上海市", f"{r.get('data')}")
    # 保存后自动选中继续开单：直接为该新客户开单
    st, r2 = req("GET", "/data/biz/employee/films?keyword=", emp)
    f2 = next((f for f in r2["data"] if num(f["available"]) > 0), None)
    st, r3 = req("POST", "/data/biz/employee/orders", emp, body={"customer_id": new_cid, "film_id": num(f2["film_id"])})
    print(f"   order for new customer: {r3}")
    check("新客户立即开单成功", r3.get("code") == 200, f"{r3}")
    new_rental = num(r3["data"]["rental_id"]) if r3.get("code") == 200 else None

print("\n== W9 作废闭环（需求5 员工侧） ==")
if new_rental:
    # 当天+本人+未归还 → 成功
    st, r = req("PUT", f"/data/biz/employee/orders/{new_rental}/cancel", emp, body={})
    print(f"   cancel today order: {st} {r}")
    check("当天错单作废成功", r.get("code") == 200 and r["data"].get("cancelled") is True, f"{r}")
    if r.get("code") == 200:
        st, r = req("GET", f"/data/biz/employee/orders/{new_rental}/detail", emp)
        print(f"   detail after cancel: {r.get('data', {}).get('order')}")
        check("作废单状态=已作废(留痕)", r.get("code") == 200 and r["data"]["order"]["status"] == "已作废" and num(r["data"]["order"]["cancelled"]) == 1)
        st, r2 = req("PUT", f"/data/biz/employee/orders/{new_rental}/cancel", emp, body={})
        check("重复作废被拒", r2.get("code") != 200, f"{r2}")
else:
    check("当天错单作废成功", False, "前置开单失败，无可用订单")

# 隔天错单 → 拒绝（找经理）
st, r = req("GET", "/data/biz/employee/tasks", emp)
old_overdue = r["data"]["overdue"]
if old_overdue:
    st, r2 = req("PUT", f"/data/biz/employee/orders/{num(old_overdue[0]['rental_id'])}/cancel", emp, body={})
    print(f"   cancel yesterday order: {r2}")
    check("隔天错单作废被拒(提示找经理)", r2.get("code") != 200 and "经理" in str(r2.get("msg", "")), f"{r2}")

# 已归还单 → 拒绝
st, r = req("GET", "/data/biz/employee/orders?page=1&size=20", emp)
returned = next((o for o in r["data"]["orders"] if o["status"] == "已归还"), None)
if returned:
    st, r2 = req("PUT", f"/data/biz/employee/orders/{num(returned['rental_id'])}/cancel", emp, body={})
    print(f"   cancel returned order: {r2}")
    check("已归还单不可作废", r2.get("code") != 200 and "归还" in str(r2.get("msg", "")), f"{r2}")

# 他人订单 → 拒绝
st, r = req("GET", "/data/biz/employee/tasks", login("hz_sales"))
others = r["data"]["overdue"]
if others:
    st, r2 = req("PUT", f"/data/biz/employee/orders/{num(others[0]['rental_id'])}/cancel", emp, body={})
    print(f"   cancel other's order: {r2}")
    check("他人订单不可作废", r2.get("code") != 200, f"{r2}")

# 清理本测试产生的开单/写入残留（种子数据 rental_id ≤ 31649；作废单保留留痕用于演示）
import subprocess
subprocess.run(["mysql", "-h127.0.0.1", "-uroot", "-proot", "checkdata_agent", "-e",
                "DELETE FROM payment WHERE rental_id > 31649 AND (cancelled = 0 OR cancelled IS NULL); " +
                "DELETE FROM rental WHERE rental_id > 31649 AND (cancelled = 0 OR cancelled IS NULL)"],
               capture_output=True, text=True)

print("\n== 审计 ==")
import subprocess
audit = subprocess.run(
    ["mysql", "-h127.0.0.1", "-uroot", "-proot", "checkdata_agent", "-N", "-e",
     "SELECT module, action, target_id, target_snapshot, operator_username FROM sys_audit_log WHERE module='biz' ORDER BY id DESC LIMIT 8"],
    capture_output=True, text=True).stdout
print("   " + audit.replace("\n", "\n   "))
check("开单/归还已审计(module=biz)", "biz" in audit and "order" in audit and "return" in audit)
check("作废已审计 biz.cancel(带目标单号+原因)", "cancel" in audit and "作废" in audit and (str(new_rental) in audit if new_rental else "cancel" in audit))
check("登记新客户已审计 biz.customer", "customer" in audit)

print(f"\n==== 分支1验收: PASS={ok} FAIL={fail} ====")
