import argparse
from concurrent.futures import ThreadPoolExecutor
import http.cookiejar
import json
import uuid
from urllib.error import HTTPError
from urllib.parse import urlencode
from urllib.request import HTTPCookieProcessor, Request, build_opener


class Client:
    def __init__(self, base):
        self.base = base
        self.cookies = http.cookiejar.CookieJar()
        self.open = build_opener(HTTPCookieProcessor(self.cookies)).open

    def request(self, method, route, data=None, *, status=200, form=False, stream=False):
        headers = {"Accept": "text/event-stream, application/json"} if stream else {}
        if method != "GET":
            token = self.request("GET", "/api/auth/csrf")
            headers[token["headerName"]] = token["token"]
        payload = None
        if data is not None:
            headers["Content-Type"] = "application/x-www-form-urlencoded" if form else "application/json"
            payload = (urlencode(data) if form else json.dumps(data, ensure_ascii=False)).encode("utf-8")
        try:
            response = self.open(Request(self.base + route, method=method, data=payload, headers=headers), timeout=70)
        except HTTPError as error:
            response = error
        with response:
            body = response.read().decode("utf-8")
            assert response.code == status, (method, route, response.code, body[:400])
            return body if stream and status == 200 else json.loads(body) if body else None

    def register(self):
        account = {"username": "smoke_" + uuid.uuid4().hex[:12], "password": "Aa1" + uuid.uuid4().hex}
        question = self.request("POST", "/api/auth/captcha")["question"]
        left, right = question.split(" + ")
        self.request("POST", "/api/auth/register", {
            **account, "confirmPassword": account["password"], "captchaAnswer": str(int(left) + int(right))
        }, status=201)
        self.request("POST", "/api/auth/login", account, status=204, form=True)
        return self.request("GET", "/api/auth/me")


def smoke(base, rag=False):
    owner, other = Client(base), Client(base)
    assert owner.register()["id"] != other.register()["id"]
    row = owner.request("POST", "/api/conversations", {"title": "答辩前的紧张"}, status=201)
    path = "/api/conversations/" + row["id"]
    assert owner.request("GET", path + "/messages") == []
    assert other.request("POST", path + "/preview", {"text": "你好"}, status=404)["code"] == "not_found"
    other.request("PUT", path, {"title": "合成测试"}, status=404)
    assert owner.request("PUT", path, {"title": "答辩前"})["title"] == "答辩前"
    preview = owner.request("POST", path + "/preview", {"text": "明天答辩，我很紧张。"})
    assert preview["mode"] == "listen" and not preview["sources"]
    assert owner.request("GET", path + "/messages") == []
    print("Read-only preview and ownership: passed")

    send = {"clientMessageId": uuid.uuid4().hex, "text": "答辩紧张，开场前能做点什么？"}
    body = owner.request("POST", path + "/turns", send, stream=True)
    assert "event:accepted" in body and "event:delta" in body and "event:done" in body, body
    messages = owner.request("GET", path + "/messages")
    assert [message["role"] for message in messages] == ["user", "assistant"], messages
    sources = json.loads(messages[-1]["sourcesJson"])
    if rag:
        assert sources and all(item["url"].startswith("https://") for item in sources), sources
    assert messages[-1]["status"] == "completed"
    duplicate = owner.request("POST", path + "/turns", send, status=409, stream=True)
    assert duplicate["code"] == "duplicate_turn" and messages[-1]["turnId"] == duplicate["turnId"]
    conflict = owner.request("POST", path + "/turns", {**send, "text": "换一句话"}, status=409, stream=True)
    assert conflict["code"] == "message_id_conflict"
    assert owner.request("GET", path + "/messages?limit=1&offset=1") == messages[:1]
    assert len(owner.request("GET", path + "/messages")) == 2
    assert owner.request("GET", path + "/turns/" + duplicate["turnId"])["status"] == "completed"
    other.request("GET", path + "/messages", status=404)
    print("SSE, history, idempotency and turn ownership: passed")

    # Two simultaneous browser submissions of one logical message share an ID.
    concurrent_id = uuid.uuid4().hex
    def submit(_):
        csrf = owner.request("GET", "/api/auth/csrf")
        payload = json.dumps({"text":"同一合成消息","clientMessageId":concurrent_id}).encode()
        request = Request(owner.base + path + "/turns", method="POST", data=payload,
                          headers={csrf["headerName"]:csrf["token"],"Content-Type":"application/json",
                                   "Accept":"text/event-stream, application/json"})
        try:
            response = owner.open(request, timeout=65)
        except HTTPError as error:
            response = error
        with response:
            return response.code, response.read()
    with ThreadPoolExecutor(max_workers=2) as pool:
        attempts = sorted(pool.map(submit, range(2)))
    assert [x[0] for x in attempts] == [200,409]
    assert b"event:done" in attempts[0][1] and json.loads(attempts[1][1])["code"] == "duplicate_turn"
    assert len(owner.request("GET", path + "/messages")) == 4

    memory = {"text": "我更需要先被倾听", "sourceMessageId": messages[0]["id"], "confirmed": True}
    other.request("POST", "/api/memories", memory, status=404)
    saved = owner.request("POST", "/api/memories", memory, status=201)
    assert owner.request("GET", "/api/memories")[0]["enabled"]
    assert other.request("GET", "/api/memories") == []
    other.request("DELETE", "/api/memories/" + saved["id"], status=404)
    new_conversation = owner.request("POST", "/api/conversations", {"title": "跨会话记忆"}, status=201)
    memory_path = "/api/conversations/" + new_conversation["id"] + "/preview"
    memory_prompt = {"text": "你记得我的偏好吗？"}
    assert memory["text"] in owner.request("POST", memory_path, memory_prompt)["text"]
    body = {"text": "先问我要倾听还是建议", "enabled": False}
    updated = owner.request("PUT", "/api/memories/" + saved["id"], body)
    assert updated["text"] == body["text"] and not updated["enabled"]
    disabled_reply = owner.request("POST", memory_path, memory_prompt)["text"]
    assert body["text"] not in disabled_reply and memory["text"] not in disabled_reply
    owner.request("DELETE", path, status=204)
    assert owner.request("GET", "/api/memories") == []
    assert body["text"] not in owner.request("POST", memory_path, memory_prompt)["text"]
    owner.request("DELETE", "/api/conversations/" + new_conversation["id"], status=204)
    print("Memory confirmation, editing, isolation and source deletion: passed")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--base", default="http://127.0.0.1:8080")
    parser.add_argument("--rag", action="store_true")
    args = parser.parse_args()
    smoke(args.base, args.rag)
