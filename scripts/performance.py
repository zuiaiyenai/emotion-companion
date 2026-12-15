"""Bounded load on synthetic users of a local mock-model instance."""
import argparse
import json
import math
import time
import uuid
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from urllib.request import Request

from smoke import Client


def measure(client, path):
    csrf = client.request("GET", "/api/auth/csrf")
    data = json.dumps({"text":"我今天有些紧张","clientMessageId":uuid.uuid4().hex}).encode()
    headers = {csrf["headerName"]:csrf["token"], "Content-Type":"application/json",
               "Accept":"text/event-stream, application/json"}
    started = time.perf_counter()
    first = None
    done = False
    with client.open(Request(client.base + path + "/turns", data=data, headers=headers), timeout=65) as response:
        event = b""
        for raw in response:
            line = raw.rstrip(b"\r\n")
            if line.startswith(b"event:"):
                event = line[6:].strip()
            elif line.startswith(b"data:"):
                payload = json.loads(line[5:])
                if event == b"delta" and first is None and payload.get("text"):
                    first = (time.perf_counter() - started) * 1000
                elif event == b"done" and payload.get("turnId"):
                    done = True
                elif event == b"error":
                    raise RuntimeError("generation failed")
            elif not line:
                event = b""
    if not done or first is None:
        raise RuntimeError("incomplete stream")
    return first, (time.perf_counter()-started)*1000


def percentiles(data):
    ordered = sorted(data)
    return {f"p{n}":round(ordered[math.ceil(len(data)*n/100)-1],2) for n in (50,95,99)} if data else {}


def run(base, output):
    def setup():
        client = Client(base)
        client.register()
        row = client.request("POST","/api/conversations",{"title":"合成压测"},status=201)
        return client, "/api/conversations/"+row["id"]
    clients = [setup() for _ in range(3)]
    def worker(item):
        client, path = item
        values = []
        for _ in range(3):
            try:
                values.append(measure(client,path))
            except Exception:
                values.append(None)
        saved = client.request("GET",path+"/messages")
        return values, len(saved) == 6 and all(x["status"]=="completed" for x in saved)
    start = time.perf_counter()
    with ThreadPoolExecutor(max_workers=3) as pool:
        results = list(pool.map(worker,clients))
    duration = time.perf_counter()-start
    valid = [val for values,_ in results for val in values if val]
    report = {"provider":"mock","concurrency":3,"requests":9,"duration_s":round(duration,3),
              "error_rate":(9-len(valid))/9,"consistent":all(ok for _,ok in results),
              "first_visible_delta_ms":percentiles([x[0] for x in valid]),
              "complete_ms":percentiles([x[1] for x in valid])}
    output.parent.mkdir(parents=True,exist_ok=True)
    output.write_text(json.dumps(report,indent=2),encoding="utf-8")
    print(report)
    assert report["consistent"] and len(valid)==9


if __name__=="__main__":
    p=argparse.ArgumentParser()
    p.add_argument("--base",default="http://127.0.0.1:8080")
    p.add_argument("--output",type=Path,default=Path(".artifacts/performance.json"))
    args=p.parse_args()
    run(args.base,args.output)
