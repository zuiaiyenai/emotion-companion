
"""Measure real local-stack behavior with synthetic accounts on the dedicated Phase B lab."""
import json
import os
import re
import subprocess
import time
import uuid
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request, urlopen

import psycopg

from performance import percentiles
from smoke import Client

OUT = Path(__file__).resolve().parents[1] / ".artifacts/v20b"
BASE = "http://127.0.0.1:18091"
PROVIDER = "http://127.0.0.1:18071"
MARK = "折纸松鼠"
STYLE = dict(length="shortReply", tone="lively", humor="playful", emotion="expressive",
             comfort="listen", advice="onlyAsked", questions="rare", cadence="brisk",
             warmth="balanced", happy="celebrate", sad="giveSpace", expressions=["acknowledge"])


def pg():
    return psycopg.connect(host="127.0.0.1", port=55471, dbname="companion_v20b_demo", user="companion",
                           password=os.environ["POSTGRES_PASSWORD"])


def metrics():
    request = Request(PROVIDER + "/internal/metrics", headers={"Authorization": "Bearer " + os.environ["AGENT_TOKEN"]})
    with urlopen(request, timeout=6) as res:
        value = json.load(res)
    assert value["provider"] == "DeepSeekModel"
    return {"calls": value["calls"], "errors": value["model_errors"], "usage": value["usage"],
            "counts": value["counts"]}


def chat(client, path, text):
    token = client.request("GET", "/api/auth/csrf")
    body = json.dumps({"text": text, "clientMessageId": str(uuid.uuid4())}, ensure_ascii=False).encode()
    headers = {token["headerName"]: token["token"], "Content-Type": "application/json", "Accept": "text/event-stream"}
    start = time.perf_counter()
    first_payload, delta, events = None, None, []
    with client.open(Request(client.base + path + "/turns", data=body, method="POST", headers=headers), timeout=35) as res:
        head = (time.perf_counter() - start) * 1000
        for raw in res:
            now = (time.perf_counter() - start) * 1000
            if first_payload is None:
                first_payload = now
            if raw.startswith(b"event:"):
                event = raw.decode().split(":", 1)[1].strip()
                events.append(event)
                if event == "delta" and delta is None:
                    delta = now
                if event == "done":
                    complete = now
    assert events[0] == "accepted" and events[-1] == "done" and delta is not None, events
    return {"headers_ms": head, "first_sse_byte_ms": first_payload, "first_delta_ms": delta, "complete_ms": complete}


def conversation(client):
    return "/api/conversations/" + client.request("POST", "/api/conversations", {"title":"Phase B 合成验收"}, status=201)["id"]


def measure(name, users, repeats, action):
    started = time.perf_counter()

    def worker(index):
        observations = []
        for turn in range(repeats):
            start = time.perf_counter()
            try:
                value = action(index, turn)
                observations.append(dict(ms=(time.perf_counter() - start) * 1000, **(value or {})))
            except HTTPError as error:
                observations.append({"error": f"http_{error.code}"})
                error.close()
            except Exception as error:
                observations.append({"error": type(error).__name__})
        return observations

    with ThreadPoolExecutor(max_workers=users) as pool:
        samples = sum(pool.map(worker, range(users)), [])
    errors = Counter(row["error"] for row in samples if "error" in row)
    good = [row for row in samples if "error" not in row]
    columns = sorted({k for row in good for k in row})
    return dict(name=name, concurrency=users, seconds=round(time.perf_counter()-started, 3),
                requests=len(samples), errors=dict(errors), error_rate=round(errors.total()/len(samples), 4),
                timing={k:percentiles([s[k] for s in good if s.get(k) is not None]) for k in columns}, samples=samples)


def executable(redis_args):
    result = subprocess.run(["D:/redis/redis-cli.exe", "-p", "56471", "-a", os.environ["REDIS_PASSWORD"],
                             "--raw", *redis_args], capture_output=True, timeout=8, check=True)
    return result.stdout.decode().strip()


def assert_status(request, status):
    try:
        res = urlopen(request, timeout=8)
    except HTTPError as error:
        res = error
    with res:
        assert res.code == status, res.code


def test_memory_and_security(users, ids, paths):
    owner, other = users[:2]
    a, b = paths[:2]
    memory = dict(text="我喜欢" + MARK, category="interest", confirmed=False)
    assert owner.request("GET", "/api/memories") == []
    owner.request("POST", "/api/memories", memory, status=400)
    chat(owner, a, "我想着明天下午去散步，回来再聊。")
    assert owner.request("GET", "/api/memories") == []
    saved = owner.request("POST", "/api/memories", {**memory, "confirmed":True}, status=201)
    memory_path = "/api/memories/" + saved["id"]
    other.request("DELETE", memory_path, status=404)
    other.request("PUT", memory_path, {"text":"测试内容","category":"interest","enabled":True}, status=404)
    other.request("POST", a + "/preview", {"text":"测试"}, status=404)
    other.request("POST", a + "/turns", {"text":"测试","clientMessageId":str(uuid.uuid4())}, status=404)
    other.request("GET", a + "/messages", status=404)

    relevant = owner.request("POST", conversation(owner) + "/preview", {"text":"你记得我的爱好吗？"})
    unrelated = owner.request("POST", conversation(owner) + "/preview", {"text":"今天阳光很好，想和你聊聊。"})
    isolated = other.request("POST", b + "/preview", {"text":"你记得我的爱好吗？"})
    assert relevant.get("memoryId") == saved["id"] and MARK in relevant["text"], relevant
    assert unrelated.get("memoryId") is None and MARK not in unrelated["text"], unrelated
    assert isolated.get("memoryId") is None and MARK not in isolated["text"], isolated
    chat(owner, a, "你记得我的爱好吗？")
    owner.request("DELETE", memory_path, status=204)
    removed = owner.request("POST", conversation(owner) + "/preview", {"text":"你记得我的爱好吗？"})
    assert removed.get("memoryId") is None and MARK not in removed["text"]
    with pg() as db:
        counts = db.execute("""SELECT
            (SELECT count(*) FROM user_memory WHERE id=%s),
            (SELECT count(*) FROM chat_turn WHERE used_memory_id=%s),
            (SELECT count(*) FROM chat_turn WHERE conversation_id=%s AND memory_reply_hidden)""",
            (saved["id"], saved["id"], a.rsplit("/", 1)[1])).fetchone()
    assert counts[0:2] == (0, 0) and counts[2] >= 1, counts
    assert executable(["--scan", "--pattern", "companion:*memory*"]) == ""

    card = owner.request("POST", "/api/styles", {"name":"Phase B 风格", "description":"合成",
        "features":STYLE,"source":"description","confirmed":True}, status=201)
    other.request("DELETE", "/api/styles/" + card["id"], status=404)
    other.request("PUT", "/api/styles/selection", {"styleId":card["id"],"paused":False}, status=404)
    draft = owner.request("POST", "/api/styles/imports", {"source":"excerpt","text":"甲：邮箱 synthetic@example.org"}, status=201)
    assert "synthetic@example.org" not in draft["text"]
    draft_path = "/api/styles/imports/" + draft["id"]
    other.request("DELETE", draft_path, status=404)
    key = "companion:style-import:" + ids[0] + ":" + draft["id"]
    ttl = int(executable(["PTTL", key]))
    assert 0 < ttl <= 600_000, ttl
    owner.request("DELETE", draft_path, status=204)
    assert executable(["EXISTS", key]) == "0"
    # Use the app's normal CSRF failure path and verify the synthetic session no longer works after logout.
    assert_status(Request(BASE + "/api/companion"), 401)
    try:
        owner.open(Request(BASE + "/api/auth/logout", method="POST"), timeout=6)
    except HTTPError as error:
        with error:
            assert error.code == 403
    else:
        raise AssertionError("mutation was allowed without CSRF")
    other.request("POST", "/api/auth/logout", status=204)
    other.request("GET", "/api/auth/me", status=401)
    return {"authorization": "unconfirmed memory rejected; normal chat did not save it",
            "related": True, "unrelated": True, "cross_account": True, "new_session_after_delete": True,
            "pg_memory_rows": counts[0], "pg_active_references": counts[1], "hidden_historical_replies": counts[2],
            "redis_memory_key_scan": 0, "import_redacted": True, "import_ttl_ms": ttl, "import_deleted": True,
            "csrf_without_token_status": 403, "logout_me_status": 401}


def make_scheduled(client, path, local):
    settings = client.request("GET", "/api/followup/settings")
    client.request("PUT", "/api/followup/settings", {**settings, "enabled":True, "zoneId":"Asia/Shanghai"})
    chat(client, path, "明天晚上八点提醒我回来聊读书计划。")
    messages = client.request("GET", path + "/messages")
    source = next(r["id"] for r in reversed(messages) if r["role"] == "user")
    proposed = client.request("POST", path + "/agreement-proposal", {"sourceMessageId":source})
    data = dict(sourceMessageId=source, proof=proposed["proof"], zoneId=proposed["zoneId"],
                localTime=local.strftime("%Y-%m-%dT%H:%M"), content="和我聊聊计划", allowFollowup=True)
    begin = time.perf_counter()
    row = client.request("POST", path + "/agreements", data, status=201)
    create_ms = (time.perf_counter()-begin)*1000
    assert client.request("GET", "/api/memories") == [] or not any(
        item["text"] == data["content"] for item in client.request("GET", "/api/memories"))
    return row["id"], create_ms


def schedules(users, paths):
    start = time.perf_counter()
    local = (datetime.now().astimezone()+timedelta(seconds=45)).replace(second=0,microsecond=0)+timedelta(minutes=1)
    with ThreadPoolExecutor(max_workers=4) as pool:
        rows = list(pool.map(lambda i: make_scheduled(users[i], paths[i], local), range(4)))
    ids = [x[0] for x in rows]
    other = users[4]
    other.request("DELETE", "/api/agreements/" + ids[0], status=404)
    other.request("POST", "/api/followup/notifications/" + ids[0] + "/read", status=404)
    for _ in range(140):
        with pg() as db:
            evidence = db.execute("""SELECT e.agreement_id,extract(epoch from e.executed_at-a.planned_at)*1000
                FROM followup_execution e JOIN companion_agreement a ON a.id=e.agreement_id WHERE e.agreement_id=ANY(%s)""",
                (ids,)).fetchall()
        if len(evidence) == len(ids):
            break
        time.sleep(1)
    return dict(concurrency=4, samples=len(ids), completed=len(evidence), seconds=round(time.perf_counter()-start,3),
                error_rate=(len(ids)-len(evidence))/len(ids), create_ms=percentiles([r[1] for r in rows]),
                due_to_delivery_ms=percentiles([float(r[1]) for r in evidence]), cross_user_protected=True)


def main():
    output = OUT / "api-performance.json"
    if output.exists():
        raise RuntimeError("prior evidence exists")
    users = [Client(BASE) for _ in range(6)]
    profiles = [user.register() for user in users]
    paths = [conversation(user) for user in users]
    before = metrics()
    runs = [
        measure("style_list", 6, 12, lambda i, _: users[i].request("GET", "/api/styles") and None),
        measure("memory_list", 6, 12, lambda i, _: users[i].request("GET", "/api/memories") and None),
        measure("chat_sse", 6, 8, lambda i, n: chat(users[i], paths[i], f"今天路上的白云很好看，这是第{n+1}次合成测试。")),
    ]
    after = metrics()
    state = dict(before=before, after=after, runs=runs)
    output.write_text(json.dumps(state, ensure_ascii=False, indent=2), encoding="utf-8")
    for run in runs:
        print({k:v for k,v in run.items() if k != "samples"}, flush=True)

    state["scheduling"] = schedules(users, paths)
    output.write_text(json.dumps(state, ensure_ascii=False, indent=2), encoding="utf-8")
    print(state["scheduling"], flush=True)
    state["memory_security"] = test_memory_and_security(users, [p["id"] for p in profiles], paths)
    output.write_text(json.dumps(state, ensure_ascii=False, indent=2), encoding="utf-8")
    print(state["memory_security"], flush=True)


if __name__ == "__main__":
    main()
