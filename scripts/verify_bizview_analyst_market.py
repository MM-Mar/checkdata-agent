# -*- coding: utf-8 -*-
"""业务化优化 分支3+4（分析师分析台 + 市场选品台）端到端验收 2026-12-16"""
import json, urllib.request, urllib.error

BASE = "http://127.0.0.1:8889"

def req(method, path, token=None):
    r = urllib.request.Request(BASE + path, method=method)
    r.add_header("Content-Type", "application/json")
    if token:
        r.add_header("satoken", token)
    try:
        with urllib.request.urlopen(r) as resp:
            return resp.status, json.loads(resp.read().decode())
    except urllib.error.HTTPError as e:
        try:
            return e.code, json.loads(e.read().decode())
        except Exception:
            return e.code, {"raw": "http error"}

def login(u, p="123456"):
    st, r = req("POST", "/auth/login", body=None) if False else (None, None)
    import urllib.request as ur
    rr = ur.Request(BASE + "/auth/login", method="POST")
    rr.add_header("Content-Type", "application/json")
    with ur.urlopen(rr, json.dumps({"username": u, "password": p}).encode()) as resp:
        d = json.loads(resp.read().decode())
    assert d.get("code") == 200, f"login {u} failed: {d}"
    return d["data"]["token"]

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

anl = login("cross_analyst")
mkt = login("sh_market")
emp = login("sh_sales")

print("\n== A1 跨部门对比（cross_analyst: 6 部门） ==")
st, r = req("GET", "/data/biz/analyst/compare", anl)
d = r["data"]
print(f"   scope={d['scopeDepts']} depts={[(x['deptName'], x['rentals'], str(x['revenue'])) for x in d['departments']]}")
check("6 个部门对比", len(d["departments"]) == 6, f"got {len(d['departments'])}")
check("有数据部门含客单价", any(num(x["rentals"]) > 0 and float(x["avgAmount"]) > 1.5 for x in d["departments"]),
      f"{[(x['deptName'], x['avgAmount']) for x in d['departments']]}")

print("\n== A2 分类维度 ==")
st, r = req("GET", "/data/biz/analyst/categories", anl)
cats = r["data"]["categories"]
print(f"   top3={[(c['category'], c['revenue'], c['share']) for c in cats[:3]]} total={len(cats)}")
check("分类排行有占比", len(cats) >= 10 and all(0 < float(c["share"]) <= 100 for c in cats), f"len={len(cats)}")

print("\n== A3 价格带 ==")
st, r = req("GET", "/data/biz/analyst/pricebands", anl)
bands = r["data"]["bands"]
print(f"   bands={[(b['band'], b['films'], b['rentals']) for b in bands]}")
check("5 档价格带", len(bands) == 5, f"got {len(bands)}")

print("\n== 越权（员工不可用分析台） ==")
st, r = req("GET", "/data/biz/analyst/compare", emp)
check("员工不可访问分析台", r.get("code") != 200, f"{r}")

print("\n== K1 热映 TOP20 ==")
st, r = req("GET", "/data/biz/market/hot", mkt)
hot = r["data"]["hotFilms"]
print(f"   top3={[(h['title'], h['n'], h['release_year']) for h in hot[:3]]}")
check("TOP20 中文新片", len(hot) == 20 and all(num(h["n"]) > 0 for h in hot))

print("\n== K2 库存健康度 ==")
st, r = req("GET", "/data/biz/market/stock?page=1&size=20", mkt)
d = r["data"]
print(f"   total={d['total']} first={d['films'][0] if d['films'] else None}")
flags = {f["flag"] for f in d["films"]}
check("库存健康有标记", len(d["films"]) == 20 and flags.issubset({"热销", "滞销", "缺货", "正常"}), f"{flags}")

print("\n== K3 新片 vs 老片 ==")
st, r = req("GET", "/data/biz/market/era", mkt)
eras = r["data"]["eras"]
print(f"   eras={eras}")
check("新片主导近12月", any("新片" in e["era"] and num(e["n"]) > 1000 for e in eras), f"{eras}")

print("\n== 市场价格带（全司口径） ==")
st, r = req("GET", "/data/biz/analyst/pricebands", mkt)
check("市场可看价格带(全司)", r.get("code") == 200 and len(r["data"]["bands"]) == 5)

print("\n== 越权（员工不可用选品台） ==")
st, r = req("GET", "/data/biz/market/hot", emp)
check("员工不可访问选品台", r.get("code") != 200, f"{r}")

print(f"\n==== 分支3+4验收: PASS={ok} FAIL={fail} ====")
