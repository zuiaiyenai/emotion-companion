import asyncio
import json

import pytest

from companion_agent.knowledge import Card, PgVectorRetriever
from companion_agent.model import MockModel
from companion_agent.seed_knowledge import ROOT, read_cards
from companion_agent.schema import ChatInput
from companion_agent.workflow import Workflow, retrieval_query


@pytest.mark.parametrize(("best", "other", "accepted"), [
    (0.62, 0.70, False), (0.55, 0.30, False), (0.62, 0.61, True),
])
def test_candidate_must_clear_both_scope_and_absolute_floors(monkeypatch, best, other, accepted):
    monkeypatch.setenv("KNOWLEDGE_READ_DSN", "fixture")
    monkeypatch.setenv("KNOWLEDGE_MIN_SIMILARITY", "0.56")
    monkeypatch.setenv("KNOWLEDGE_SCOPE_MARGIN", "-0.05")
    retriever = PgVectorRetriever()
    top = Card("fixture", "练习", "合成文本", "https://example.org", best)
    weak = Card("weak", "弱相关", "合成文本", "https://example.org", 0.4)

    async def raw(_):
        return [top, weak], other

    monkeypatch.setattr(retriever, "candidates", raw)
    assert asyncio.run(retriever.search("合成问题")) == ([top] if accepted else [])


def test_explicit_topic_change_does_not_import_the_previous_user_turn():
    assert retrieval_query("另外，周末图书馆几点开门", "昨晚一直没睡好") == "另外，周末图书馆几点开门"

@pytest.mark.parametrize(("text", "intent"), [
    ("你今天过得怎么样？", "chat"),
    ("我怎么这么难过，先听我说一会儿吧。", "listen"),
])
def test_casual_question_and_vent_do_not_request_a_search(text, intent):
    assessment = asyncio.run(MockModel().classify(ChatInput(text=text)))
    assert assessment.intent == intent
    assert Workflow(MockModel(), None).next_node({"assessment": assessment}) == "reply"


def test_each_registered_card_has_one_nonempty_applicability_description():
    scopes = json.loads((ROOT / "knowledge/applicability.json").read_text(encoding="utf-8"))
    cards = read_cards(ROOT / "knowledge/cards.md")
    assert set(scopes) == {card[0] for card in cards}
    assert all(description.strip() for description in scopes.values())
