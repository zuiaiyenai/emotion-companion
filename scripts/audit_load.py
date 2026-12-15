"""Exercise the mock stack in a dedicated audit database. Synthetic clients only."""
import argparse
import json
import os
import threading
import time
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request, urlopen

import psycopg

from performance import measure, percentiles
from smoke import Client


def run(base, agent, dsn, output):
    req = Request(agent + "/internal/metrics", headers={"Authorization": "Bearer " + os.environ["AGENT_TOKEN"]})
    with urlopen(req, timeout=5) as response:
        if json.load(response)["provider"] != "MockModel":
            raise ValueError("The load suite requires the mock provider")
    with psycopg.connect(dsn) as db:
        if not db.info.dbname.startswith("companion_audit_"):
            raise ValueError("Use a dedicated companion_audit_ database")
    clients = []
    for index in range(50):
        if index and index % 8 == 0:
            time.sleep(61)
        client = Client(base)
        client.register()
        clients.append(client)

    reports = []
    for users, seconds in [(10, 0), (20, 0), (50, 0), (10, 900)]:
        paths = []
        for client in clients[:users]:
            row = client.request("POST", "/api/conversations", {"title": "合成负载"}, status=201)
            paths.append("/api/conversations/" + row["id"])
        clients[1].request("GET", paths[0] + "/messages", status=404)
        gate = threading.Barrier(users)
        start = time.monotonic()

        def worker(index):
            values, errors = [], Counter()
            gate.wait()
            while True:
                tick = time.monotonic()
                try:
                    values.append(measure(clients[index], paths[index]))
                except HTTPError as err:
                    code = "http_" + str(err.code)
                    if err.code == 503:
                        payload = json.load(err)
                        if (payload.get("code") != "agent_busy" or "turnId" in payload
                                or not (err.headers.get("Retry-After") or "").isdigit()):
                            code = "unexpected_503"
                    errors[code] += 1
                    err.close()
                except (OSError, RuntimeError) as err:
                    errors[type(err).__name__] += 1
                if not seconds:
                    break
                # Six seconds between starts keeps each user inside the chat limit.
                time.sleep(max(0, min(tick + 6, start + seconds) - time.monotonic()))
                if time.monotonic() >= start + seconds:
                    break
            return values, errors

        with ThreadPoolExecutor(max_workers=users) as pool:
            results = list(pool.map(worker, range(users)))
        duration = time.monotonic() - start
        samples = [sample for values, _ in results for sample in values]
        errors = sum((counts for _, counts in results), Counter())
        attempted = len(samples) + errors.total()
        ids = [path.split("/")[-1] for path in paths]
        with psycopg.connect(dsn) as db:
            counts = dict(db.execute("""SELECT status, count(*) FROM chat_turn
                WHERE conversation_id = ANY(%s) GROUP BY status""", (ids,)).fetchall())
            messages = dict(db.execute("""SELECT role, count(*) FROM chat_message m
                JOIN chat_turn t ON m.turn_id=t.id WHERE t.conversation_id=ANY(%s)
                GROUP BY role""", (ids,)).fetchall())
            invalid = db.execute("""SELECT count(*) FROM (
                SELECT t.id FROM chat_turn t LEFT JOIN chat_message m ON m.turn_id=t.id
                WHERE t.conversation_id = ANY(%s) GROUP BY t.id
                HAVING count(*) FILTER (WHERE m.role='user') <> 1
                    OR count(*) FILTER (WHERE m.role='assistant') <> (t.status='completed')::int
                    OR count(*) FILTER (WHERE m.sources_json::jsonb <> '[]'::jsonb) > 0
                ) AS invalid""", (ids,)).fetchone()[0]
        report = dict(users=users, target_seconds=seconds, seconds=round(duration, 3),
                      requests=attempted, successes=len(samples), errors=dict(errors),
                      error_rate=round(errors.total()/attempted, 5), requests_per_second=round(attempted/duration, 2),
                      first_delta_ms=percentiles([x[0] for x in samples]),
                      complete_ms=percentiles([x[1] for x in samples]), db_turns=counts, messages=messages, hanging=counts.get("generating", 0),
                      consistent=invalid == 0 and counts.get("completed", 0) == len(samples)
                      and sum(counts.values()) == len(samples)
                      and errors.total() == errors["http_503"])
        reports.append(report)
        output.write_text(json.dumps(reports, indent=2), encoding="utf-8")
        print(json.dumps(report), flush=True)
        if not report["consistent"]:
            raise RuntimeError("Database consistency check failed")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--base", default="http://127.0.0.1:18084")
    parser.add_argument("--agent", default="http://127.0.0.1:18014")
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    run(args.base, args.agent, os.environ["AUDIT_DSN"], args.output)
