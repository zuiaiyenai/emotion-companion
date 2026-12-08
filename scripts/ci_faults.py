"""Exercise commit failure and Agent loss only in this project's ephemeral hosted CI."""
import base64
import os
from pathlib import Path
import signal
import subprocess
import sys
import time
from urllib.request import urlopen
import uuid

import psycopg

from smoke import Client


def main():
    assert os.environ.get("GITHUB_ACTIONS") == "true" and os.environ.get("RUNNER_ENVIRONMENT") == "github-hosted"
    assert os.environ["COMPOSE_PROJECT_NAME"].startswith("companion_ci_")
    owner = Client("http://127.0.0.1:8080")
    owner.register()
    row = owner.request("POST","/api/conversations",{"title":"合成故障测试"},status=201)
    path = "/api/conversations/"+row["id"]
    with psycopg.connect(host="127.0.0.1",port=55432,dbname="emotion_companion",user="companion",
                         password=os.environ["POSTGRES_PASSWORD"],autocommit=True) as db:
        db.execute("ALTER TABLE chat_message ADD CONSTRAINT ci_fail_assistant CHECK (role <> 'assistant') NOT VALID")
        try:
            body = owner.request("POST",path+"/turns", {"text":"你好","clientMessageId":uuid.uuid4().hex}, stream=True)
            assert "event:error" in body and "event:done" not in body
            rows = owner.request("GET",path+"/messages")
            assert len(rows)==1 and rows[0]["role"]=="user" and rows[0]["status"]=="failed"
        finally:
            db.execute("ALTER TABLE chat_message DROP CONSTRAINT ci_fail_assistant")
    pid = int((Path(os.environ["RUNNER_TEMP"])/"companion-agent.pid").read_text())
    args = Path(f"/proc/{pid}/cmdline").read_bytes().split(b"\0")
    assert b"uvicorn" in args and b"8010" in args and b"companion_agent.main:app" in args
    os.kill(pid,signal.SIGTERM)
    for _ in range(50):
        try:
            urlopen("http://127.0.0.1:8010/health",timeout=1).close()
        except OSError:
            break
        time.sleep(.1)
    assert owner.request("POST",path+"/preview",{"text":"你好"},status=503)["code"]=="agent_unavailable"
    agent = subprocess.Popen([sys.executable,"-m","uvicorn","companion_agent.main:app","--app-dir","agent","--port","8010"],
                             stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
    try:
        for _ in range(60):
            try:
                urlopen("http://127.0.0.1:8010/health",timeout=1).close()
                break
            except OSError:
                time.sleep(.5)
        assert owner.request("POST",path+"/preview",{"text":"你好"})["mode"]=="chat"
    finally:
        agent.terminate()
        agent.wait(timeout=15)
    encoded = next(cookie.value for cookie in owner.cookies if cookie.name == "SESSION")
    session_id = str(uuid.UUID(base64.b64decode(encoded + "==").decode("ascii")))
    key = "companion:sessions:sessions:" + session_id
    redis = ["docker", "compose", "exec", "-T", "redis", "redis-cli", "--raw"]
    assert int(subprocess.check_output(redis + ["TTL", key])) > 0
    assert int(subprocess.check_output(redis + ["PEXPIRE", key, "10"])) == 1
    time.sleep(.1)
    assert owner.request("GET","/api/auth/me",status=401)["code"] == "unauthorized"
    print("Assistant write rollback, Agent recovery and real Redis session expiry verified")


if __name__ == "__main__":
    main()
