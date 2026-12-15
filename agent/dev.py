"""PyCharm entry point. Read the port selection prepared for this checkout."""
import json
import os
from pathlib import Path
from urllib.parse import quote

import uvicorn


def main():
    agent = Path(__file__).resolve().parent
    root = agent.parent
    settings = json.loads((root / ".artifacts/ide/dev.json").read_text(encoding="utf-8"))
    local = dict(line.split("=", 1) for line in (root / ".env").read_text(encoding="utf-8-sig").splitlines()
                 if "=" in line and not line.lstrip().startswith("#"))
    os.environ["AGENT_TOKEN"] = local["AGENT_TOKEN"]
    os.environ["AGENT_PROVIDER"] = settings["provider"]
    os.environ["RAG_ENABLED"] = str(settings["rag"]).lower()
    if settings["provider"] == "qwen" and not os.getenv("DASHSCOPE_API_KEY"):
        raise SystemExit("Set DASHSCOPE_API_KEY in the local PyCharm launch environment.")
    password = quote(local["KNOWLEDGE_PASSWORD"], safe="")
    os.environ["KNOWLEDGE_READ_DSN"] = (
        f"postgresql://companion_retriever:{password}@127.0.0.1:{settings['postgresPort']}/{settings['database']}"
    )
    os.chdir(agent)
    uvicorn.run("companion_agent.main:app", host="127.0.0.1", port=settings["agentPort"])


if __name__ == "__main__":
    main()
