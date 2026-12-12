import asyncio
from datetime import date, time
from types import SimpleNamespace
from unittest.mock import AsyncMock

import pytest

from companion_agent.followup import GenerateInput, ProposalInput, Selection, generate, propose, render
from companion_agent.schema import CompanionProfile

TODAY = date(2026, 12, 10)


@pytest.mark.parametrize(("text", "day", "clock"), [
    ("周五演讲结束后问问我怎么样。", date(2026, 12, 11), None),
    ("明天考试结束后提醒我回来聊聊。", date(2026, 12, 11), None),
    ("下周再问问我最近的心情。", None, None),
    ("三天后问问我有没有解决这件事。", date(2026, 12, 13), None),
    ("下周一晚上八点半问问我考试结果。", date(2026, 12, 14), time(20, 30)),
    ("2026-12-20 07:05 提醒我回来聊聊。", date(2026, 12, 20), time(7, 5)),
    ("周五下午三点开会结束后问问我。", date(2026, 12, 11), None),
    ("明天下午三点左右提醒我。", date(2026, 12, 11), None),
    ("明天3点问问我。", date(2026, 12, 11), None),
    ("明天或后天，晚上8点提醒我。", None, time(20)),
])
def test_proposal_keeps_unknown_date_or_time_unset(text, day, clock):
    proposal = propose(ProposalInput(text=text, referenceDate=TODAY))
    assert proposal is not None
    assert (proposal.date, proposal.time) == (day, clock)


@pytest.mark.parametrize("text", [
    "明天要参加演讲比赛，我有点紧张。",
    "周五不用再提醒我。",
    "不要周五下午三点提醒我。",
    "朋友说：「明天记得提醒我。」",
    "我想死，明天提醒我。",
    "你现在能问问我问题吗？",
])
def test_no_proposal_for_nonconsenting_or_crisis_messages(text):
    assert propose(ProposalInput(text=text, referenceDate=TODAY)) is None


def test_model_selection_can_quote_only_the_supplied_message_and_uses_companion_profile():
    request = GenerateInput(content="明天问问我演讲准备情况", context="我有点紧张，担心演讲开场。",
                            companion=CompanionProfile(name="小树", tone="bright", support="listen"))
    invoke = AsyncMock(return_value=Selection(anchor="演讲开场", focus="experience"))
    chat = SimpleNamespace(with_structured_output=lambda *_args, **_kwargs: SimpleNamespace(ainvoke=invoke))
    reply = asyncio.run(generate(SimpleNamespace(chat=chat), request))
    assert reply == "嗨，我是小树，来赴我们之前的约啦。上次你提到「演讲开场」。这件事后来怎么样了？你想说的话，我可以先听。"
    payload = invoke.call_args.args[0][-1].content
    assert "演讲开场" in payload
    assert "history" not in payload and "memories" not in payload
    assert "冠军" not in render(request, Selection(anchor="冠军奖杯", focus="experience"))
    pressure = request.model_copy(update={"context": "你必须回复"})
    assert "必须" not in render(pressure, Selection(anchor="你必须回复", focus="feeling"))


def test_internal_proposal_requires_service_token(monkeypatch):
    from fastapi.testclient import TestClient
    monkeypatch.setenv("AGENT_TOKEN", "mock-followup")
    monkeypatch.setenv("AGENT_PROVIDER", "mock")
    from companion_agent.main import create_app
    with TestClient(create_app()) as client:
        payload = {"text": "下周问问我最近的心情", "referenceDate": str(TODAY)}
        url = "/internal/followup/proposal"
        assert client.post(url, json=payload).status_code == 401
        headers = {"Authorization": "Bearer mock-followup"}
        response = client.post(url, json=payload, headers=headers)
        assert response.status_code == 200
        assert response.json()["date"] is None
        assert client.post("/internal/followup/generate", headers=headers, json={
            "content": "跟进演讲", "companion": {"name": "小树", "tone": "bright", "support": "listen"},
        }).status_code == 503
