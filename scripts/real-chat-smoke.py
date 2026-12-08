"""Single paid synthetic conversation. The Java API is accessed through nginx."""
import json
import time
import uuid

from smoke import Client

client = Client("http://127.0.0.1:5173")
client.register()
row = client.request("POST", "/api/conversations", {"title": "真实模型合成验收"}, status=201)
path = "/api/conversations/" + row["id"]
started = time.monotonic()
body = client.request("POST", path + "/turns", {
    "text": "我想找一个上台前让自己平静下来的小练习，能推荐一个并标出依据吗？",
    "clientMessageId": uuid.uuid4().hex,
}, stream=True)
assert "event:accepted" in body and "event:delta" in body and "event:done" in body
assert "event:error" not in body
messages = client.request("GET", path + "/messages")
assert [m["role"] for m in messages] == ["user", "assistant"]
reply = messages[-1]
assert reply["status"] == "completed"
sources = json.loads(reply["sourcesJson"])
assert sources and all("[" + source["ref"] + "]" in reply["text"] for source in sources)
print("Real SSE completed with persisted text and registered sources:",
      len(sources), "sources,", round(time.monotonic() - started, 2), "seconds")
