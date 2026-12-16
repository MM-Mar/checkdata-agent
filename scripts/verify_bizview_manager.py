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

print(f"\n==== 分支2验收: PASS={ok} FAIL={fail} ====")
