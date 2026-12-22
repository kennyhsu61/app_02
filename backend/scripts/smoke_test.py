"""
後端整合測試：註冊兩個帳號 → QR 加好友 → 建群組 → 共享物品(含照片) → 傳訊息 → 停止共享
用法：python scripts/smoke_test.py [http://127.0.0.1:8081]
（只用標準函式庫；會在 MySQL 建立 2 個測試帳號 t_xxxxxx_a / t_xxxxxx_b）
"""
import base64, hashlib, json, os, random, string, subprocess, sys, urllib.request, urllib.error, uuid

BASE = (sys.argv[1] if len(sys.argv) > 1 else "http://127.0.0.1:8081").rstrip("/")


def call(method, path, body=None, token=None, raw=False):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(BASE + path, data=data, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            b = r.read()
            return b if raw else json.loads(b)
    except urllib.error.HTTPError as e:
        return json.loads(e.read())


def lzb(h):
    n = 0
    for x in h:
        if x == 0:
            n += 8
            continue
        n += 8 - x.bit_length()
        break
    return n


def solve(nonce, d):
    i = 0
    p = (nonce + ":").encode()
    while True:
        if lzb(hashlib.sha256(p + str(i).encode()).digest()) >= d:
            return str(i)
        i += 1


def register(acct, email):
    ch = call("POST", "/api/v1/auth/pow-challenge", {"purpose": "register", "account": acct})["data"]
    sol = solve(ch["nonce"], ch["difficulty"])
    r = call("POST", "/api/v1/auth/register", {
        "account": acct, "password": "Passw0rd123", "email": email, "phone": "0912-345678",
        "nickname": acct[-1].upper() + "君", "device_id": str(uuid.uuid4()),
        "pow_id": ch["challenge_id"], "pow_solution": sol, "terms_version": 1})
    assert r["code"] == 0, r
    return r["data"]["access_token"], r["data"]["user"]["id"]


def login(acct, pw="Passw0rd123"):
    ch = call("POST", "/api/v1/auth/pow-challenge", {"purpose": "login", "account": acct})["data"]
    return call("POST", "/api/v1/auth/login", {"account": acct, "password": pw, "device_id": str(uuid.uuid4()),
                                               "pow_id": ch["challenge_id"], "pow_solution": solve(ch["nonce"], ch["difficulty"])})


def admin_cli(*a):
    here = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    out = subprocess.run(["go", "run", "./cmd/admin", "-config", "config.yaml", *a], cwd=here, capture_output=True, text=True, encoding="utf-8")
    assert out.returncode == 0, out.stderr
    return out.stdout


def ok(r, what):
    assert r.get("code") == 0, (what, r)
    print("  OK", what)
    return r.get("data")


tag = "".join(random.choices(string.ascii_lowercase + string.digits, k=6))
print("health", call("GET", "/healthz"))
ta, ida = register(f"t_{tag}_a", f"t_{tag}_a@example.com")
tb, idb = register(f"t_{tag}_b", f"t_{tag}_b@example.com")
print("registered", ida, idb)

dup = call("POST", "/api/v1/auth/pow-challenge", {"purpose": "register", "account": f"t_{tag}_c"})["data"]
r = call("POST", "/api/v1/auth/register", {"account": f"t_{tag}_c", "password": "Passw0rd123", "email": f"t_{tag}_a@example.com",
                                           "device_id": str(uuid.uuid4()), "pow_id": dup["challenge_id"],
                                           "pow_solution": solve(dup["nonce"], dup["difficulty"]), "terms_version": 1})
assert r["code"] == 40902, r
print("  OK duplicate email rejected")
r = call("POST", "/api/v1/auth/register", {"account": f"t_{tag}_d", "password": "Passw0rd123", "email": f"t_{tag}_d@example.com",
                                           "device_id": str(uuid.uuid4()), "pow_id": "x", "pow_solution": "0"})
assert r["code"] == 40000 and "服務條款" in r["message"], r
print("  OK register without accepting terms rejected")

me = ok(call("GET", "/api/v1/me", token=ta), "me")
assert me["email"] == f"t_{tag}_a@example.com" and me["phone"] == "0912-345678"
assert me["terms_version"] == me["terms_current"] == 1 and me["vip"] is False and me["vip_pending"] is False, me
ok(call("PATCH", "/api/v1/me", {"phone": ""}, token=ta), "update me")

inv = ok(call("POST", "/api/v1/friends/invite", {}, token=ta), "create invite")
acc = ok(call("POST", "/api/v1/friends/invite/accept", {"code": inv["qr_content"]}, token=tb), "accept invite")
assert acc["friend"]["id"] == ida
fl = ok(call("GET", "/api/v1/friends", token=ta), "friends")
assert [f["id"] for f in fl["items"]] == [idb]

g = ok(call("POST", "/api/v1/groups", {"name": "我的家庭", "kind": "family", "member_ids": [idb]}, token=ta), "create group")
assert g["member_count"] == 2
gid = g["id"]

# 1x1 JPEG
jpeg = base64.b64decode("/9j/4AAQSkZJRgABAQEASABIAAD/2wBDAP//////////////////////////////////////////////////////////////////////////////////////2wBDAf//////////////////////////////////////////////////////////////////////////////////////wAARCAABAAEDASIAAhEBAxEB/8QAFQABAQAAAAAAAAAAAAAAAAAAAAP/xAAUEAEAAAAAAAAAAAAAAAAAAAAA/8QAFAEBAAAAAAAAAAAAAAAAAAAAAP/EABQRAQAAAAAAAAAAAAAAAAAAAAD/2gAMAwEAAhEDEQA/AKAP/9k=")
iu = str(uuid.uuid4())
ok(call("PUT", f"/api/v1/shares/{iu}", {"name": "奶粉", "category": "FOOD", "sub_category": "乳製品",
                                         "payload": {"brand": "雪印", "quantity": 2, "expiry_date": "2027-01-01"},
                                         "group_ids": [gid], "photo": base64.b64encode(jpeg).decode()}, token=ta), "share item")
sl = ok(call("GET", f"/api/v1/shares?group_id={gid}", token=tb), "list shares as member")
assert len(sl["items"]) == 1 and sl["items"][0]["payload"]["brand"] == "雪印" and sl["items"][0]["has_photo"]
photo = call("GET", f"/api/v1/shares/{sl['items'][0]['id']}/photo", token=tb, raw=True)
assert photo == jpeg
print("  OK photo download")

# 個人資料與頭像
pr = ok(call("PUT", "/api/v1/me/profile", {"birthday": "1990-05-20", "gender": "male", "height_cm": 175.5, "weight_kg": 68,
                                          "education": "bachelor", "occupation": "工程師", "blood_type": "o", "bio": "你好"}, token=ta), "update profile")
assert pr["birthday"] == "1990-05-20" and pr["blood_type"] == "O" and pr["height_cm"] == 175.5 and pr["avatar_at"] == 0, pr
me = ok(call("GET", "/api/v1/me", token=ta), "me with profile")
assert me["profile"]["occupation"] == "工程師", me
r = call("PUT", "/api/v1/me/profile", {"birthday": "2999-01-01"}, token=ta)
assert r["code"] == 40000, r
r = call("PUT", "/api/v1/me/profile", {"height_cm": 999}, token=ta)
assert r["code"] == 40000, r
r = call("PUT", "/api/v1/me/profile", {"gender": "robot"}, token=ta)
assert r["code"] == 40000, r
print("  OK invalid profile rejected")
assert call("GET", f"/api/v1/users/{ida}/avatar", token=tb)["code"] == 40400
print("  OK no avatar yet")
r = call("PUT", "/api/v1/me/avatar", {"photo": base64.b64encode(b"\xff\xd8\xff\xe0<script>").decode()}, token=ta)
assert r["code"] == 40000, r
print("  OK fake avatar rejected")
av = ok(call("PUT", "/api/v1/me/avatar", {"photo": base64.b64encode(jpeg).decode()}, token=ta), "set avatar")
assert av["avatar_at"] > 0
assert call("GET", f"/api/v1/users/{ida}/avatar", token=tb, raw=True) == jpeg
print("  OK friend sees avatar")
assert call("GET", f"/api/v1/users/{ida}/avatar", token=ta, raw=True) == jpeg
print("  OK own avatar")

# --- 共享成員增減（B 是成員，A 是擁有者）---
sid = sl["items"][0]["id"]
r = ok(call("POST", f"/api/v1/shares/{sid}/logs", {"action": "use", "amount": 1, "note": "早餐"}, token=tb), "member use")
assert r["payload"]["quantity"] == 1, r
r = ok(call("POST", f"/api/v1/shares/{sid}/logs", {"action": "restock", "amount": 3, "expiry_date": "2026-12-20"}, token=tb), "member restock")
assert r["payload"]["quantity"] == 4 and r["payload"]["expiry_date"] == "2026-12-20", r
r = call("POST", f"/api/v1/shares/{sid}/logs", {"action": "use", "amount": 0}, token=tb)
assert r["code"] == 40000, r
print("  OK invalid amount rejected")
pend = ok(call("GET", "/api/v1/shares/pending", token=ta), "owner pending")["items"]
assert [p["user"]["id"] for p in pend] == [idb, idb] and pend[0]["item_uuid"] == iu, pend
# 擁有者手機還沒套用就上傳舊快照：伺服器要把成員的增減疊加上去
ok(call("PUT", f"/api/v1/shares/{iu}", {"name": "奶粉", "category": "FOOD", "sub_category": "乳製品",
                                         "payload": {"brand": "雪印", "quantity": 2, "expiry_date": "2027-01-01"},
                                         "group_ids": [gid]}, token=ta), "owner re-upload stale snapshot")
q = ok(call("GET", f"/api/v1/shares?group_id={gid}", token=tb), "list after re-upload")["items"][0]["payload"]
assert q["quantity"] == 4, q
ok(call("POST", "/api/v1/shares/pending/ack", {"ids": [p["id"] for p in pend]}, token=ta), "owner ack")
assert ok(call("GET", "/api/v1/shares/pending", token=ta), "pending empty")["items"] == []
ok(call("POST", f"/api/v1/shares/{iu}/logs", {"action": "use", "amount": 1}, token=ta), "owner log by uuid")
logs = ok(call("GET", f"/api/v1/shares/{sid}/logs", token=tb), "share logs")["items"]
assert [l["user"]["id"] for l in logs] == [ida, idb, idb] and logs[0]["applied"], logs

# --- 群組共用行事曆 ---
import time as _t
now = int(_t.time() * 1000)
ev = ok(call("POST", "/api/v1/group-events", {"group_id": gid, "title": "家庭聚餐", "kind": "EVENT", "start_at": now + 86400000,
                                              "end_at": now + 90000000, "remind_min": 60, "location": "老家"}, token=ta), "create group event")
evs = ok(call("GET", f"/api/v1/group-events?from={now}&to={now + 7 * 86400000}", token=tb), "member lists group events")["items"]
assert len(evs) == 1 and evs[0]["group_name"] == "我的家庭" and not evs[0]["can_edit"] and evs[0]["creator"]["id"] == ida, evs
r = call("PATCH", f"/api/v1/group-events/{ev['id']}", {"title": "改名"}, token=tb)
assert r["code"] == 40310, r
print("  OK member cannot edit others' event")
task = ok(call("POST", "/api/v1/group-events", {"group_id": gid, "title": "買菜", "kind": "TASK", "start_at": now + 3600000}, token=tb), "member creates task")
assert ok(call("PATCH", f"/api/v1/group-events/{task['id']}", {"done": True}, token=ta), "owner marks done")["done"]
ok(call("DELETE", f"/api/v1/group-events/{ev['id']}", token=ta), "delete group event")

ok(call("POST", "/api/v1/messages", {"conv": f"g:{gid}", "content": "大家好"}, token=ta), "group message")
ok(call("POST", "/api/v1/messages", {"peer_id": ida, "content": "嗨 A"}, token=tb), "direct message")
un = ok(call("GET", "/api/v1/unread", token=ta), "unread")
assert un["total"] == 1, un
cv = ok(call("GET", "/api/v1/conversations", token=tb), "conversations")
assert {c["kind"] for c in cv["items"]} == {"group", "direct"}
ms = ok(call("GET", f"/api/v1/messages?conv=g:{gid}", token=tb), "list messages")
assert ms["items"][0]["content"] == "大家好"
ok(call("POST", "/api/v1/conversations/read", {"conv": f"g:{gid}", "last_id": ms["items"][-1]["id"]}, token=tb), "mark read")

ok(call("DELETE", f"/api/v1/shares/{iu}", token=ta), "stop sharing")
sl = ok(call("GET", "/api/v1/shares", token=tb), "list after stop")
assert len(sl["items"]) == 0

r = call("DELETE", f"/api/v1/groups/{gid}/members/{ida}", token=tb)
assert r["code"] == 40000, r
print("  OK owner cannot be removed")
ok(call("DELETE", f"/api/v1/groups/{gid}/members/{idb}", token=tb), "member leaves")
ok(call("DELETE", f"/api/v1/groups/{gid}", token=ta), "dissolve group")
ok(call("DELETE", f"/api/v1/friends/{idb}", token=ta), "delete friend")
r = call("POST", "/api/v1/messages", {"peer_id": ida, "content": "還在嗎"}, token=tb)
assert r["code"] == 40042, r
print("  OK cannot DM non-friend")
assert call("GET", f"/api/v1/users/{ida}/avatar", token=tb)["code"] == 40400
print("  OK non-friend cannot see avatar")
ok(call("DELETE", "/api/v1/me/avatar", token=ta), "delete avatar")
assert call("GET", f"/api/v1/users/{ida}/avatar", token=ta)["code"] == 40400
print("  OK avatar removed")
q = ok(call("GET", "/api/v1/outfit/tryon/quota", token=ta), "tryon quota")
assert q["limit"] >= 1 and q["vip"] is False, q
bad = call("POST", "/api/v1/outfit/tryon", {"items": []}, token=ta)["code"]
if q["enabled"]:
    assert bad == 40000, bad
    assert call("POST", "/api/v1/outfit/tryon", {"items": [{"slot": "XX", "desc": "a"}]}, token=ta)["code"] == 40000
    print("  OK tryon enabled, invalid input rejected (no real generation in smoke test)")
else:
    assert bad == 50300, bad
    print("  OK tryon disabled without API key")

# ---- VIP 申請 → 管理工具核准 ----
ok(call("POST", "/api/v1/me/vip-request", {"note": "想用 AI 穿搭"}, token=ta), "vip request")
assert call("POST", "/api/v1/me/vip-request", {"note": "again"}, token=ta)["code"] == 40000
assert ok(call("GET", "/api/v1/me", token=ta), "me pending")["vip_pending"] is True
here = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
out = subprocess.run(["go", "run", "./cmd/admin", "-config", "config.yaml", "vip-approve", f"t_{tag}_a", "30"],
                     cwd=here, capture_output=True, text=True, encoding="utf-8")
assert out.returncode == 0, out.stderr
me = ok(call("GET", "/api/v1/me", token=ta), "me after approve")
assert me["vip"] is True and me["vip_pending"] is False and me["vip_until"], me
assert ok(call("GET", "/api/v1/outfit/tryon/quota", token=ta), "quota vip")["vip"] is True
print("  OK VIP approved by admin tool")

# ---- 服務條款 / 檢舉 ----
ok(call("POST", "/api/v1/me/terms", {"version": 1}, token=ta), "accept terms")
assert call("POST", "/api/v1/me/terms", {"version": 99}, token=ta)["code"] == 40000
ok(call("POST", "/api/v1/reports", {"kind": "report", "target_type": "user", "target": f"t_{tag}_b",
                                     "reason": "harass", "detail": "測試檢舉內容"}, token=ta), "report")
assert call("POST", "/api/v1/reports", {"kind": "report", "target_type": "user", "target": "x",
                                         "reason": "bogus", "detail": "測試檢舉內容"}, token=ta)["code"] == 40000
assert call("POST", "/api/v1/reports", {"kind": "appeal", "target_type": "other", "target": "",
                                         "reason": "other", "detail": "短"}, token=ta)["code"] == 40000
print("  OK invalid reports rejected")

# ---- 管理後台 ----
assert call("GET", "/api/v1/admin/overview", token=tb)["code"] == 40310
print("  OK non-admin cannot use admin API")
ok(call("POST", "/api/v1/me/stats", {"items": 12}, token=tb), "report item count")
admin_cli("admin-grant", f"t_{tag}_a")
am = ok(call("GET", "/api/v1/admin/me", token=ta), "admin me")
assert am["role"] == "admin", am
ov = ok(call("GET", "/api/v1/admin/overview", token=ta), "admin overview")
assert ov["users_total"] >= 2 and ov["items_total"] >= 12 and ov["active_today"] >= 1 and ov["reports_pending"] >= 1, ov
ul = ok(call("GET", f"/api/v1/admin/users?q=t_{tag}", token=ta), "admin user search")
assert ul["total"] == 2, ul
ud = ok(call("GET", f"/api/v1/admin/users/{idb}", token=ta), "admin user detail")
assert ud["item_count"] == 12 and ud["user"]["account"] == f"t_{tag}_b" and ud["reports_against"] >= 1, ud
ok(call("PUT", f"/api/v1/admin/users/{idb}/note", {"note": "測試註記"}, token=ta), "admin note")
# VIP 申請審核
ok(call("POST", "/api/v1/me/vip-request", {"note": "B 想要 VIP"}, token=tb), "B vip request")
vr = ok(call("GET", "/api/v1/admin/vip-requests", token=ta), "admin vip requests")
rid = next(v["id"] for v in vr["items"] if v["user_id"] == idb)
ok(call("POST", f"/api/v1/admin/vip-requests/{rid}", {"approve": True, "days": 7, "note": "ok"}, token=ta), "admin approve vip")
assert call("POST", f"/api/v1/admin/vip-requests/{rid}", {"approve": True, "days": 7}, token=ta)["code"] == 40000
assert ok(call("GET", "/api/v1/me", token=tb), "B me vip")["vip"] is True
ok(call("POST", f"/api/v1/admin/users/{idb}/vip", {"revoke": True}, token=ta), "admin revoke vip")
assert ok(call("GET", "/api/v1/me", token=tb), "B me no vip")["vip"] is False
# 封鎖 / 解除
assert call("POST", f"/api/v1/admin/users/{idb}/block", {"blocked": True, "reason": ""}, token=ta)["code"] == 40000
assert call("POST", f"/api/v1/admin/users/{ida}/block", {"blocked": True, "reason": "x"}, token=ta)["code"] == 40000
ok(call("POST", f"/api/v1/admin/users/{idb}/block", {"blocked": True, "reason": "測試封鎖"}, token=ta), "admin block")
assert call("GET", "/api/v1/me", token=tb)["code"] == 40103
assert login(f"t_{tag}_b")["code"] == 40300
print("  OK blocked user signed out and cannot log in")
ok(call("POST", f"/api/v1/admin/users/{idb}/block", {"blocked": False, "reason": ""}, token=ta), "admin unblock")
r = login(f"t_{tag}_b")
assert r["code"] == 0, r
tb = r["data"]["access_token"]
print("  OK unblocked user can log in again")
# 管理員修改會員密碼
assert call("POST", f"/api/v1/admin/users/{idb}/password", {"password": "short1"}, token=ta)["code"] != 0
assert call("POST", f"/api/v1/admin/users/{idb}/password", {"password": f"X9t_{tag}_b"}, token=ta)["code"] != 0  # 含帳號
assert call("POST", f"/api/v1/admin/users/{ida}/password", {"password": "NewPassw0rd9"}, token=ta)["code"] == 40310  # 非 super 不能改管理員
assert call("POST", "/api/v1/admin/users/999999999/password", {"password": "NewPassw0rd9"}, token=ta)["code"] != 0
pr = ok(call("POST", f"/api/v1/admin/users/{idb}/password", {"password": "NewPassw0rd9"}, token=ta), "admin reset password")
assert pr["revoked_sessions"] >= 1, pr
assert call("GET", "/api/v1/me", token=tb)["code"] == 40103
assert login(f"t_{tag}_b")["code"] != 0
r = login(f"t_{tag}_b", "NewPassw0rd9")
assert r["code"] == 0, r
print("  OK reset password: old sessions revoked, old password rejected, new password works")
ok(call("POST", f"/api/v1/admin/users/{idb}/password", {"password": "Passw0rd123"}, token=ta), "admin reset password back")
r = login(f"t_{tag}_b")
assert r["code"] == 0, r
tb = r["data"]["access_token"]
# 群組、統計、檢舉處理、操作紀錄
ok(call("GET", "/api/v1/admin/groups", token=ta), "admin groups")
for per in ("day", "week", "month"):
    st = ok(call("GET", f"/api/v1/admin/stats?period={per}", token=ta), f"admin stats {per}")
    last = st["buckets"][-1]
    assert last["new_users"] >= 2 and last["logins"] >= 1 and last["active"] >= 1, (per, last)
    assert last["new_vip"] >= 1, (per, last)
rp = ok(call("GET", "/api/v1/admin/reports", token=ta), "admin reports")
mine = next(x for x in rp["items"] if x["reporter_id"] == ida)
assert mine["target_user_id"] == idb, mine
ok(call("POST", f"/api/v1/admin/reports/{mine['id']}", {"status": "resolved", "reply": "已警告對方"}, token=ta), "admin handle report")
my = ok(call("GET", "/api/v1/reports/mine", token=ta), "my reports")
assert my["items"][0]["status"] == "resolved" and my["items"][0]["reply"] == "已警告對方", my
au = ok(call("GET", "/api/v1/admin/audit", token=ta), "admin audit")
assert any(a["action"] == "block" and a["target_id"] == idb for a in au["items"]), au
pa = next(a for a in au["items"] if a["action"] == "password_reset" and a["target_id"] == idb)
assert "Passw0rd" not in pa["detail"], pa
admin_cli("admin-revoke", f"t_{tag}_a")
assert call("GET", "/api/v1/admin/me", token=ta)["code"] == 40310
print("  OK admin API")

# ---- 刪除帳號（B）----
assert call("DELETE", "/api/v1/me", {"password": "WrongPass999"}, token=tb)["code"] == 40106
print("  OK delete account wrong password rejected")
ok(call("DELETE", "/api/v1/me", {"password": "Passw0rd123"}, token=tb), "delete account")
assert call("GET", "/api/v1/me", token=tb)["code"] == 40103
fr = ok(call("GET", "/api/v1/friends", token=ta), "friends after delete")
assert all(f["id"] != idb for f in fr["items"]), fr
assert call("GET", f"/api/v1/messages?conv=u:{min(ida, idb)}:{max(ida, idb)}", token=ta).get("code") != 0 or \
    not ok(call("GET", f"/api/v1/messages?conv=u:{min(ida, idb)}:{max(ida, idb)}", token=ta), "dm gone").get("items")
print("  OK deleted account: session revoked, friendship and DMs removed")

ok(call("POST", "/api/v1/auth/logout", {}, token=ta), "logout")
assert call("GET", "/api/v1/me", token=ta)["code"] == 40103
print("ALL PASSED")
