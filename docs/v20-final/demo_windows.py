"""Start an isolated Windows interview demo. Run from the repository root."""
import secrets
import shutil
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


def check_tools():
    if not __debug__ or sys.platform != "win32" or Path.cwd() != ROOT:
        raise SystemExit("Use normal Windows Python from the repository root.")
    required = [
        ".artifacts/pg16-vector/bin/initdb.exe", ".artifacts/pg16-vector/bin/pg_ctl.exe",
        "D:/redis/redis-server.exe", "D:/java21/bin/java.exe",
        "backend/target/companion-backend-0.1.0-SNAPSHOT.jar",
        "web/dist/index.html", "web/node_modules/vite/bin/vite.js",
    ]
    missing = [name for name in required if not Path(name).is_file()]
    if missing or not shutil.which("node"):
        raise SystemExit(f"Check Node and the prerequisites in DEPLOYMENT.md. Missing: {missing}")
    (ROOT / ".artifacts/closing").mkdir(parents=True, exist_ok=True)


def seed(lab):
    from smoke import Client
    from v20b_api import STYLE

    client = Client(lab.url(lab.j))
    account = dict(username="demo_" + secrets.token_hex(4), password="Aa1" + secrets.token_hex(10))
    question = client.request("POST", "/api/auth/captcha")["question"]
    answer = str(sum(map(int, question.split(" + "))))
    client.request("POST", "/api/auth/register", dict(
        **account, confirmPassword=account["password"], captchaAnswer=answer), status=201)
    client.request("POST", "/api/auth/login", account, status=204, form=True)
    assert client.request("GET", "/api/agent/mode")["mode"] == "mock"
    client.request("POST", "/api/styles", dict(
        name="晨光", description="面试合成样例", features=STYLE,
        source="description", confirmed=True), status=201)
    assert client.request("GET", "/api/styles")["cards"][0]["name"] == "晨光"
    client.request("POST", "/api/auth/logout", status=204)
    return account


def main():
    if sys.argv[1:] not in ([], ["--check"]):
        raise SystemExit("Only --check is supported")
    check_tools()
    sys.path[:0] = [str(ROOT / "harness/evidence/career-final"), str(ROOT / "scripts")]
    import lab_snapshot as lab

    try:
        lab.init()
        lab.java(lab.j)
        lab.agent()
        lab.run("web", ["node", "node_modules/vite/bin/vite.js", "preview",
                        "--strictPort", "--port", str(lab.w)], ROOT / "web", True)
        lab.wait(lambda: lab.ready(lab.w, "/"))
        account = seed(lab)
        assert lab.ready(lab.w, "/api/auth/csrf")
        print("Mock chat and follow-up. Web, Java, Agent:", lab.url(lab.w), lab.url(lab.j), lab.url(lab.a))
        if "--check" in sys.argv:
            print("PASS readiness, proxy, registration, login, mode, style and logout")
            return
        if not sys.stdout.isatty():
            raise SystemExit("Use an interactive terminal to view temporary credentials.")
        print("Temporary local login (do not share):", account["username"], account["password"])
        try:
            input("Press Enter to stop this demo. Next launch creates a fresh database.")
        except (KeyboardInterrupt, EOFError):
            print("Stopping the isolated demo.")
    finally:
        for handle in reversed(list(lab.handles)):
            lab.stop(handle)
        if (lab.pg / "postmaster.pid").exists():
            lab.pgstop()


if __name__ == "__main__":
    main()
