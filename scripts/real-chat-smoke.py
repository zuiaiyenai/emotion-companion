"""Single paid synthetic conversation. The Java API is accessed through nginx."""
import json
import secrets
import time
import uuid

from smoke import Client

client = Client("http://127.0.0.1:5173")
client.register()
row = client.request("POST", "/api/conversations", {"title": "真实模型合成验收"}, status=201)
path = "/api/conversations/" + row["id"]
setting = secrets.choice(("给同学演示小组作业", "在读书会上做分享", "给新同事介绍方案"))
minutes = 3 + secrets.randbelow(8)
question = f"还有{minutes}分钟要{setting}，我有点紧张，怎么做才能把注意力带回当下？请推荐一个小练习并说明依据。"
started = time.monotonic()
body = client.request("POST", path + "/turns", {
    "text": question,
    "clientMessageId": uuid.uuid4().hex,
}, stream=True)
frames = [dict(line.split(":", 1) for line in frame.splitlines() if ":" in line)
          for frame in body.replace("\r\n", "\n").strip().split("\n\n")]
events = [frame["event"].strip() for frame in frames]
assert events[0] == "accepted" and events[-1] == "done"
assert events[1:-1] and all(event == "delta" for event in events[1:-1])
visible = "".join(json.loads(frame["data"])["text"] for frame in frames[1:-1])
final = json.loads(frames[-1]["data"])
assert final["turnId"] == json.loads(frames[0]["data"])["turnId"]
messages = client.request("GET", path + "/messages")
assert [m["role"] for m in messages] == ["user", "assistant"]
reply = messages[-1]
assert reply["status"] == "completed" and reply["turnId"] == final["turnId"]
assert visible.strip() and reply["text"] == visible == final["reply"]["text"]
sources = json.loads(reply["sourcesJson"])
assert sources == final["reply"]["sources"]
assert sources and all("[" + source["ref"] + "]" in reply["text"] for source in sources)
print("Real SSE completed with persisted text and registered sources:",
      len(sources), "sources,", round(time.monotonic() - started, 2), "seconds")
