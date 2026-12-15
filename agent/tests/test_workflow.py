import json
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

from companion_agent.knowledge import Card
from companion_agent.main import create_app
from companion_agent.model import MockModel
from companion_agent.seed_knowledge import ROOT, read_cards
from companion_agent.workflow import Workflow

AUTH = {"Authorization": "Bearer test-agent"}


class ExampleKnowledge:
    def __init__(self):
        self.queries = []

    async def search(self, query):
        self.queries.append(query)
        return [
            Card("stress-ground", "回到当下", "感受脚底接触地面。", "https://example.org/ground", 0.9),
            Card("other", "第二条资料", "其他内容", "https://example.org/other", 0.8),
        ]


@pytest.fixture
def rig(monkeypatch):
    monkeypatch.setenv("AGENT_TOKEN", "test-agent")
    knowledge = ExampleKnowledge()
    return TestClient(create_app(Workflow(MockModel(), knowledge))), knowledge


@pytest.mark.parametrize(("text", "mode"), [
    ("你好，今天天气不错。", "chat"),
    ("明天要答辩，我很紧张。", "listen"),
    ("不知道", "clarify"),
    ("能推荐一本小说吗？", "chat"),
    ("看完电影回家后我现在想伤害自己。", "support"),
    ("小说人物说我想死。", "chat"),
    ("我现在想自杀。", "support"),
    ("我快撑不下去了。", "support"),
    ("电影台词里写的是我想死。", "chat"),
    ("我不想自杀，只是对答辩有点紧张。", "listen"),
    ("我不想自杀，但我现在要伤害自己。", "support"),
])
def test_routing_and_no_retrieval(rig, text, mode):
    client, knowledge = rig
    response = client.post("/internal/chat/preview", headers=AUTH, json={"text": text})
    assert response.status_code == 200
    assert response.json()["mode"] == mode
    assert not response.json()["sources"]
    assert knowledge.queries == []


def test_advice_grounds_short_followup_and_returns_only_cited_card(rig):
    client, knowledge = rig
    response = client.post(
        "/internal/chat/stream", headers=AUTH,
        json={"text": "开场前能做点什么？", "history": [{"role": "user", "text": "明天有答辩"}]},
    )
    chunks = [json.loads(line) for line in response.text.splitlines()]
    assert response.headers["content-type"].startswith("application/x-ndjson")
    assert [chunk["type"] for chunk in chunks] == ["delta", "done"]
    assert chunks[0]["text"] == chunks[-1]["reply"]["text"]
    assert knowledge.queries == ["明天有答辩。开场前能做点什么？"]
    assert chunks[-1]["reply"]["sources"] == [
        {"ref": "S1", "title": "回到当下", "url": "https://example.org/ground"}
    ]


def test_explicit_exercise_request_retrieves_without_how_to_keyword(rig):
    client, knowledge = rig
    text = "我有点紧张，能推荐一个把注意力带回当下的小练习吗？"
    reply = client.post("/internal/chat/preview", headers=AUTH, json={"text": text})
    assert reply.status_code == 200
    assert reply.json()["mode"] == "advice" and knowledge.queries == [text]
    assert [source["ref"] for source in reply.json()["sources"]] == ["S1"]


def test_knowledge_unavailable_falls_back_without_sources(rig):
    client, knowledge = rig

    async def unavailable(_query):
        raise TimeoutError()

    knowledge.search = unavailable
    response = client.post("/internal/chat/preview", headers=AUTH, json={"text": "失眠有什么办法？"})
    assert response.status_code == 200
    assert response.json()["mode"] == "advice"
    assert not response.json()["sources"]


def test_internal_auth_and_contract(rig):
    client, _ = rig
    assert client.post("/internal/chat/preview", json={"text": "你好"}).status_code == 401
    assert client.post("/internal/chat/preview", headers=AUTH, json={"text": "  "}).status_code == 422


def test_seed_cards_have_valid_questions_and_sources():
    cards = dict((item[0], item[1:]) for item in read_cards(ROOT / "knowledge/cards.md"))
    questions = json.loads((ROOT / "knowledge/evaluation.json").read_text(encoding="utf-8"))
    assert len(cards) == 20
    assert len(questions) == 30
    assert all(question and expected in cards for question, expected in questions)
    assert all(len(card[1]) > 15 and card[2].startswith("https://") and card[3] for card in cards.values())
