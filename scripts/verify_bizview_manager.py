# -*- coding: utf-8 -*-
"""业务化优化 分支2（经理经营台）端到端验收 2026-12-16"""
import json, urllib.request, urllib.error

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

mgr = login("mgr_test")
emp = login("sh_sales")

print("\n== M1 三层 scope 树 ==")
st, r = req("GET", "/data/biz/manager/scopes", mgr)
d = r["data"]
root_name = d["root"]["name"]
kids = [(c["name"], [g["name"] for g in c.get("children", [])]) for c in d["children"]]
print(f"   root={root_name} children={kids}")
check("根=华东大区", root_name == "华东大区", root_name)
check("3 个分公司", len(d["children"]) == 3)
check("分公司下挂销售部（瘦身后各 1 个）", all(len(c.get("children", [])) == 1 for c in d["children"]), f"{kids}")

print("\n== M1/M3 总览（华东大区） ==")
st, r = req("GET", "/data/biz/manager/overview", mgr)
d = r["data"]
print(f"   scope={d['scopeName']} depts={d['scopeDepts']}")
print(f"   kpi={d['kpi']}")
print(f"   trend14d first/last={d['trend14d'][:2] if d['trend14d'] else None} ... {d['trend14d'][-1] if d['trend14d'] else None}")
print(f"   hotFilms={d['hotFilms']}")
print(f"   staffRank={d['staffRank']}")
check("KPI 本月租赁≈240（80x3部）", 200 <= num(d["kpi"]["rentals"]) <= 300, f"got {d['kpi']['rentals']}")
check("KPI 营收≈500", 400 < float(d["kpi"]["revenue"]) < 700, f"got {d['kpi']['revenue']}")
check("环比为正（演示集逐月增长+25%）", float(d["kpi"]["revenueMom"]) > 0, f"mom={d['kpi']['revenueMom']}")
check("14 天趋势非空", len(d["trend14d"]) > 5, f"len={len(d['trend14d'])}")
check("热门影片 TOP5 有分类与营收", len(d["hotFilms"]) == 5 and d["hotFilms"][0]["category_name"] and float(d["hotFilms"][0]["rev"]) > 0)
check("员工排行有金额(前三>0)", len(d["staffRank"]) >= 3 and all(float(x["rev"]) > 0 for x in d["staffRank"][:3]),
      f"top3={[(x['nickname'], x['rev']) for x in d['staffRank'][:3]]}")

print("\n== M1 scope 切换（上海销售部 211） ==")
st, r = req("GET", "/data/biz/manager/overview?deptId=211", mgr)
d = r["data"]
print(f"   scope={d['scopeName']} kpi={d['kpi']}")
check("上海销售部本月≈80 笔", 60 <= num(d["kpi"]["rentals"]) <= 110, f"got {d['kpi']['rentals']}")
check("scopeDepts 只含 211", d["scopeDepts"] == ["211"] or d["scopeDepts"] == [211], f"{d['scopeDepts']}")

print("\n== M4 部门订单/客户 ==")
st, r = req("GET", "/data/biz/manager/orders", mgr)
orders = r["data"]["orders"]
print(f"   orders first={orders[0] if orders else None}")
check("订单金额全部脱敏 ****", len(orders) > 0 and all(o["amount"] == "****" for o in orders))

st, r = req("GET", "/data/biz/manager/customers", mgr)
d = r["data"]
print(f"   customers total={d['total']} first={d['customers'][0] if d['customers'] else None}")
check("部门客户非空且电话完整", num(d["total"]) > 0 and all(str(c.get("phone", "")).isdigit() and len(str(c.get("phone", ""))) >= 7 for c in d["customers"] if c.get("phone")))

print("\n== 越权 ==")
st, r = req("GET", "/data/biz/manager/overview", emp)
check("员工不可访问经理经营台", r.get("code") != 200, f"{r}")

print("\n== 华南大区经理（新增 huanan_mgr，需求 3） ==")
hn = login("huanan_mgr")
st, r = req("GET", "/data/biz/manager/scopes", hn)
d = r["data"]
kids = [(c["name"], [g["name"] for g in c.get("children", [])]) for c in d["children"]]
print(f"   root={d['root']['name']} children={kids}")
check("根=华南大区", d["root"]["name"] == "华南大区", d["root"]["name"])
check("2 个分公司（广州/深圳）", len(d["children"]) == 2, f"{kids}")
check("广州分公司下挂广州销售部", any(c["name"] == "广州分公司" and [g["name"] for g in c.get("children", [])] == ["广州销售部"] for c in d["children"]), f"{kids}")

st, r = req("GET", "/data/biz/manager/overview", hn)
d = r["data"]
print(f"   overview scope={d['scopeName']} depts={d['scopeDepts']}")
check("默认 scope=华南大区（6 部门）", d["scopeName"] == "华南大区" and len(d["scopeDepts"]) == 6, f"{d['scopeName']}/{d['scopeDepts']}")
check("华南 KPI 本月约 80 笔（1 销售部）", 50 <= num(d["kpi"]["rentals"]) <= 110, f"got {d['kpi']['rentals']}")

st, r = req("GET", "/data/biz/manager/overview?deptId=310", hn)
d = r["data"]
print(f"   广州分公司 scope={d['scopeName']} depts={d['scopeDepts']}")
check("切广州分公司：scopeDepts 只含 310/311", set(str(x) for x in d["scopeDepts"]) == {"310", "311"}, f"{d['scopeDepts']}")

st, r = req("GET", "/data/biz/manager/overview?deptId=211", hn)
check("华南经理不可看华东（越界被拒）", r.get("code") != 200, f"{r}")
st, r = req("GET", "/data/biz/manager/orders?deptId=211", hn)
check("华南经理订单页同样越界被拒", r.get("code") != 200, f"{r}")
st, r = req("GET", "/data/biz/manager/overview?deptId=310", mgr)
check("华东经理不可看华南（越界被拒）", r.get("code") != 200, f"{r}")

print("\n== 经理台 6 导航页（分支4） ==")
st, r = req("GET", "/data/biz/manager/overview", mgr)
d = r["data"]
tb = d.get("todayBrief") or {}
print(f"   todayBrief={tb}")
check("今日快报 4 卡(开单/收款/超期/在租)", all(k in tb for k in ("todayOrders", "todayRevenue", "overdue", "activeRentals")), f"{tb}")
print(f"   categoryRank={d.get('categoryRank', [])[:3]}")
check("T1 分类排行带占比", len(d.get("categoryRank", [])) >= 10 and all(0 < float(c["share"]) <= 100 for c in d["categoryRank"]), f"len={len(d.get('categoryRank', []))}")
sh = d.get("stockHealth", [])
print(f"   stockHealth first={sh[0] if sh else None} flags={ {f['flag'] for f in sh} }")
check("T1 库存健康有标记", len(sh) == 40 and {f["flag"] for f in sh}.issubset({"热销", "滞销", "缺货", "正常"}), f"flags={ {f['flag'] for f in sh} }")

print("\n== T2 下属对比 ==")
st, r = req("GET", "/data/biz/manager/subordinate-compare", mgr)
d = r["data"]
print(f"   华东: {[(x['deptName'], x['rentals'], x['overdue']) for x in d['departments']]}")
check("大区 scope 三列对比(3 分公司)", len(d["departments"]) == 3 and all("avgAmount" in x and "overdue" in x for x in d["departments"]), f"{d['departments']}")
st, r = req("GET", "/data/biz/manager/subordinate-compare?deptId=210", mgr)
d = r["data"]
print(f"   上海分公司: {[(x['deptName'], x['rentals']) for x in d['departments']]}")
check("分公司 scope 对比销售部(1 个)", len(d["departments"]) == 1 and d["departments"][0]["deptName"] == "上海销售部", f"{d['departments']}")
lead = login("sh_sales_lead")
st, r = req("GET", "/data/biz/manager/subordinate-compare", lead)
d = r["data"]
check("销售部主管无下属对比(空列表→前端隐藏T2)", r.get("code") == 200 and len(d["departments"]) == 0, f"{d}")

print("\n== T3 员工表现 ==")
st, r = req("GET", "/data/biz/manager/staff-rank", mgr)
d = r["data"]
print(f"   top3={[(s['rank'], s['nickname'], s['rentals'], s['avgAmount'], s['mom']) for s in d['staff'][:3]]}")
check("排行带名次/客单价/环比", len(d["staff"]) >= 3 and all("rank" in s and "avgAmount" in s and "mom" in s for s in d["staff"]))
first_staff = d["staff"][0]["userId"] if d["staff"] else None
if first_staff:
    st, r = req("GET", f"/data/biz/manager/staff/{first_staff}/detail", mgr)
    sd = r["data"]
    print(f"   staff detail: user={sd.get('user')} trend_len={len(sd.get('trend14d', []))} overdue={sd.get('overdueCount')} active={sd.get('activeCount')}")
    check("员工明细带日趋势+经手超期数", r.get("code") == 200 and "trend14d" in sd and "overdueCount" in sd and "activeCount" in sd, f"{sd}")
    st, r2 = req("GET", f"/data/biz/manager/staff/{first_staff}/detail", hn)
    check("华南经理看华东员工明细越界被拒", r2.get("code") != 200, f"{r2}")

print("\n== T4 订单页（日期筛选+状态筛选+当日合计） ==")
st, r = req("GET", "/data/biz/manager/orders?page=1&size=5&status=overdue", mgr)
d = r["data"]
print(f"   overdue orders total={d['total']} first={d['orders'][0] if d['orders'] else None}")
check("状态筛选=超期全部带超期状态", num(d["total"]) > 0 and all(o["status"].startswith("超期") for o in d["orders"]), f"{d['orders'][:2]}")
check("经理明细金额仍为 ****", all(o["amount"] == "****" for o in d["orders"]))

st, r = req("GET", "/data/biz/manager/orders?status=cancelled", mgr)
d = r["data"]
print(f"   cancelled orders total={d['total']}")
check("已作废状态筛选可用(员工作废单留痕可见)", num(d["total"]) >= 1 and all(o["status"] == "已作废" for o in d["orders"]), f"total={d['total']}")

st, r = req("GET", "/data/biz/manager/orders/daily?date=2026-12-16", mgr)
d = r["data"]
print(f"   12-16 当日: summary={d['summary']} byStaff={[(s['nickname'], s['n']) for s in d['byStaff']]}")
check("选日流水+当日合计卡+按员工小计", r.get("code") == 200 and num(d["summary"]["orders"]) > 0 and len(d["byStaff"]) >= 1, f"{d['summary']}")

st, r = req("GET", "/data/biz/manager/orders?date=2026-12-16", mgr)
d = r["data"]
check("订单页日期筛选返回当日流水", num(d["total"]) > 0 and all(str(o["rental_date"]).startswith("2026-12-16") for o in d["orders"]), f"total={d['total']}")

print("\n== 经理兜底作废（不限天+原因必填） ==")
cancel_target = None
st, r = req("GET", "/data/biz/manager/orders?status=overdue&page=1&size=3", mgr)
target = r["data"]["orders"][0] if r["data"]["orders"] else None
if target:
    rid = num(target["rental_id"])
    st, r2 = req("PUT", f"/data/biz/manager/orders/{rid}/cancel", mgr, body={})
    check("不填原因作废被拒", r2.get("code") != 200 and "原因" in str(r2.get("msg", "")), f"{r2}")
    st, r2 = req("PUT", f"/data/biz/manager/orders/{rid}/cancel", mgr, body={"reason": "重复开单"})
    print(f"   cancel with reason: {r2}")
    check("经理作废隔天错单成功(填原因)", r2.get("code") == 200 and r2["data"].get("cancelled") is True, f"{r2}")
    if r2.get("code") == 200:
        cancel_target = rid
        st, r3 = req("GET", "/data/biz/manager/orders?status=cancelled", mgr)
        check("作废单进入已作废筛选", any(num(o["rental_id"]) == rid for o in r3["data"]["orders"]), f"{r3['data']['total']}")
        st, r2 = req("PUT", f"/data/biz/manager/orders/{rid}/cancel", hn, body={"reason": "其他"})
        check("华南经理作废华东单越界被拒", r2.get("code") != 200, f"{r2}")
        st, r2 = req("PUT", f"/data/biz/manager/orders/{rid}/cancel", mgr, body={"reason": "其他"})
        check("重复作废被拒", r2.get("code") != 200, f"{r2}")
else:
    check("不填原因作废被拒", False, "无超期单")
    check("经理作废隔天错单成功(填原因)", False, "无超期单")

# 还原本测试作废的种子订单（保持 1172 演示基线；员工作废测试的作废单保留作为演示留痕）
if cancel_target:
    import subprocess as _sp
    _sp.run(["mysql", "-h127.0.0.1", "-uroot", "-proot", "checkdata_agent", "-e",
             f"UPDATE rental SET cancelled=0 WHERE rental_id={cancel_target}; UPDATE payment SET cancelled=0 WHERE rental_id={cancel_target}"],
            capture_output=True, text=True)
    print(f"   (已还原测试作废的种子订单 {cancel_target}，审计记录保留)")

print("\n== T5 客户价值 / T6 影片目录 ==")
st, r = req("GET", "/data/biz/manager/customers?page=1&size=5", mgr)
d = r["data"]
cid = num(d["customers"][0]["customer_id"]) if d["customers"] else None
if cid:
    st, r = req("GET", f"/data/biz/manager/customers/{cid}/detail", mgr)
    print(f"   customer detail: {r.get('data', {}).get('customer')}")
    check("客户详情(scope口径)含标签/累计消费/常用分类", r.get("code") == 200 and "fav_categories" in r["data"]["customer"] and "total_spent" in r["data"]["customer"])
    east_total = num(r["data"]["customer"]["total_rentals"]) if r.get("code") == 200 else 0
    # 客户可跨区消费：华南经理查同一客户 → 聚合口径必须按华南 scope 过滤（无华东数据泄露）
    st, r2 = req("GET", f"/data/biz/manager/customers/{cid}/detail", hn)
    south_total = num(r2["data"]["customer"]["total_rentals"]) if r2.get("code") == 200 else 0
    print(f"   华南口径 same customer: code={r2.get('code')} total_rentals={south_total} (华东={east_total})")
    check("跨区客户详情按 scope 口径过滤", r2.get("code") == 200 and south_total <= east_total, f"east={east_total} south={south_total}")
st, r = req("GET", "/data/biz/manager/films/catalog?page=1&size=5", mgr)
d = r["data"]
print(f"   films first={d['films'][0] if d['films'] else None}")
check("影片目录带热销标记", len(d["films"]) == 5 and all("hot" in f and "category" in f for f in d["films"]))
fid = num(d["films"][0]["film_id"]) if d["films"] else None
if fid:
    st, r = req("GET", f"/data/biz/manager/films/{fid}/card", mgr)
    check("经理影片卡片可用", r.get("code") == 200 and r["data"]["description"] and r["data"]["actors"])

print(f"\n==== 分支2验收: PASS={ok} FAIL={fail} ====")
