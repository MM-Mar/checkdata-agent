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
check("分公司下挂销售部", all(len(c.get("children", [])) == 3 for c in d["children"]), f"{kids}")

print("\n== M1/M3 总览（华东大区） ==")
st, r = req("GET", "/data/biz/manager/overview", mgr)
d = r["data"]
print(f"   scope={d['scopeName']} depts={d['scopeDepts']}")
print(f"   kpi={d['kpi']}")
print(f"   trend14d first/last={d['trend14d'][:2] if d['trend14d'] else None} ... {d['trend14d'][-1] if d['trend14d'] else None}")
print(f"   hotFilms={d['hotFilms']}")
print(f"   staffRank={d['staffRank']}")
check("KPI 本月租赁≈432（163+141+128）", 380 <= num(d["kpi"]["rentals"]) <= 500, f"got {d['kpi']['rentals']}")
check("KPI 营收≈1272", 1000 < float(d["kpi"]["revenue"]) < 1600, f"got {d['kpi']['revenue']}")
check("环比为负（本月 < 上月同期）", float(d["kpi"]["revenueMom"]) < 0, f"mom={d['kpi']['revenueMom']}")
check("14 天趋势非空", len(d["trend14d"]) > 5, f"len={len(d['trend14d'])}")
check("热门影片 TOP5 有分类与营收", len(d["hotFilms"]) == 5 and d["hotFilms"][0]["category_name"] and float(d["hotFilms"][0]["rev"]) > 0)
check("员工排行第一名=上海销售员", d["staffRank"][0]["nickname"] == "上海销售员" or d["staffRank"][0]["username"] == "sh_sales",
      f"first={d['staffRank'][0]['nickname'] if d['staffRank'] else '?'}")

print("\n== M1 scope 切换（上海销售部 211） ==")
st, r = req("GET", "/data/biz/manager/overview?deptId=211", mgr)
d = r["data"]
print(f"   scope={d['scopeName']} kpi={d['kpi']}")
check("上海销售部本月≈163 笔", 120 <= num(d["kpi"]["rentals"]) <= 220, f"got {d['kpi']['rentals']}")
check("scopeDepts 只含 211", d["scopeDepts"] == ["211"] or d["scopeDepts"] == [211], f"{d['scopeDepts']}")

print("\n== M4 部门订单/客户 ==")
st, r = req("GET", "/data/biz/manager/orders", mgr)
orders = r["data"]["orders"]
print(f"   orders first={orders[0] if orders else None}")
check("订单金额全部脱敏 ****", len(orders) > 0 and all(o["amount"] == "****" for o in orders))

st, r = req("GET", "/data/biz/manager/customers", mgr)
d = r["data"]
print(f"   customers total={d['total']} first={d['customers'][0] if d['customers'] else None}")
check("部门客户非空且邮箱脱敏", num(d["total"]) > 0 and all("*" in c["email"] for c in d["customers"] if c["email"]))

print("\n== 越权 ==")
st, r = req("GET", "/data/biz/manager/overview", emp)
check("员工不可访问经理经营台", r.get("code") != 200, f"{r}")

print(f"\n==== 分支2验收: PASS={ok} FAIL={fail} ====")
