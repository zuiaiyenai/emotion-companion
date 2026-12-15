import asyncio
import json

import httpx
from fastapi.testclient import TestClient

from companion_agent import model
from companion_agent.main import create_app
from companion_agent.schema import ChatInput


def test_missing_deepseek_key_blocks_chat(monkeypatch):
    monkeypatch.setenv("AGENT_PROVIDER", "deepseek")
    monkeypatch.delenv("DEEPSEEK_API_KEY", raising=False)
    monkeypatch.setenv("AGENT_TOKEN", "mock-internal")
    client = TestClient(create_app())
    headers = {"Authorization": "Bearer mock-internal"}
    assert client.get("/internal/metrics", headers=headers).json()["provider"] == "DeepSeekUnconfigured"
    for path in ("preview", "stream"):
        assert client.post("/internal/chat/" + path, json={"text": "你好"}, headers=headers).status_code == 503


def test_deepseek_classification_and_card_selection_use_the_official_api(monkeypatch):
    monkeypatch.setenv("DEEPSEEK_API_KEY", "mock-local")
    monkeypatch.delenv("DEEPSEEK_MODEL", raising=False)
    requests = []

    def respond(request):
        body = json.loads(request.content)
        requests.append(body)
        assert str(request.url) == "https://api.deepseek.com/chat/completions"
        assert request.headers["authorization"] == "Bearer mock-local"
        assert body["model"] == "deepseek-flash"
        assert body["thinking"] == {"type": "disabled"} and body["max_tokens"] == 700
        if len(requests) == 1:
            assert body["response_format"] == {"type": "json_object"}
            output = {"intent": "advice", "risk": "ordinary", "emotion": "neutral",
                      "scope": "self_care", "use_history": False, "need": "注意当下"}
        else:
            output = {"ref": "S1", "anchor": ""}
        return httpx.Response(200, json={"id": "synthetic", "object": "chat.completion", "created": 1,
            "model": "deepseek-flash", "choices": [{"index": 0, "finish_reason": "stop",
            "message": {"role": "assistant", "content": json.dumps(output, ensure_ascii=False)}}]})

    factory = model.ChatOpenAI

    async def exercise():
        async with httpx.AsyncClient(transport=httpx.MockTransport(respond)) as client:
            monkeypatch.setattr(model, "ChatOpenAI", lambda **options: factory(http_async_client=client, **options))
            provider = model.DeepSeekModel()
            req = ChatInput(text="可以带我练习吗")
            decision = await provider.classify(req)
            assert decision.scope == "self_care"
            reply = "".join([s async for s in provider.generate(req, decision, ["S1\n当下\n感受脚底的接触。"])])
            assert "感受脚底的接触。 [S1]" in reply
    asyncio.run(exercise())
    assert len(requests) == 2
