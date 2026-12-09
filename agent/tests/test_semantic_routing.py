import asyncio

import pytest
from companion_agent.model import MockModel, QwenModel, render_advice, response_preferences
from companion_agent.schema import ChatInput, SemanticAssessment
from companion_agent.workflow import Workflow, public_need


def decision(**fields):
    return SemanticAssessment(**{"intent": "advice", "emotion": "neutral", "risk": "ordinary",
                                "scope": "self_care", "need": "用感官稳定注意力", "use_history": False, **fields})


@pytest.mark.parametrize("fields", [
    {"intent": "listen"}, {"intent": "chat"}, {"scope": "medical"}, {"scope": "outside"},
    {"risk": "concern"}, {"risk": "urgent"}, {"need": ""}, {"need": "住址见 https://example.org"},
])
def test_scope_never_overrides_intent_risk_or_privacy(fields):
    assert Workflow(MockModel(), None).next_node({"assessment": decision(**fields)}) == "reply"


def test_query_uses_only_the_resolved_need():
    seen = []

    class Store:
        async def search(self, query):
            seen.append(query)
            return []

    req = ChatInput(text="我想试试那个", history=[{"role":"user","text":"不相关的前一件事"}],
                    memories=["私人备注"])
    workflow = Workflow(MockModel(), Store())
    asyncio.run(workflow.retrieve({"request": req, "assessment": decision(use_history=True)}))
    assert seen == ["用感官稳定注意力"]


def test_accepting_an_assistant_offer_resolves_the_mock_followup():
    req = ChatInput(text="我想试试", history=[{"role":"assistant","text":"想试试感官练习吗？"}])
    result = asyncio.run(MockModel().classify(req))
    assert result.scope == "self_care" and result.use_history and public_need(result.need)


def test_grounded_lead_contains_only_a_verbatim_short_anchor():
    cards = ["S1\n练习\n只使用这一条正文。"]
    assert render_advice('{"ref":"S1","anchor":"上场紧张"}', "我上场紧张", cards) == "你提到「上场紧张」。只使用这一条正文。 [S1]"
    output = render_advice('{"ref":"S1","anchor":"自行加药"}', "我上场紧张", cards)
    assert "自行加药" not in output and "只使用这一条正文。 [S1]" in output
    assert "[S" not in render_advice('{"ref":"S5","anchor":""}', "你好", cards)


def test_unrelated_memory_is_absent_from_normal_generation_context():
    req = ChatInput(text="今天的云真好看", memories=["我去过一个小镇，喜欢简短回应", "下周三有一个私人安排"])
    assert response_preferences(req) == ["简短回应"]


@pytest.mark.parametrize("scope", ["outside", "medical"])
def test_outside_advice_makes_no_generation_call(scope):
    async def run():
        provider = object.__new__(QwenModel)
        return "".join([s async for s in provider.generate(ChatInput(text="一个具体请求"), decision(scope=scope), [])])
    text = asyncio.run(run())
    assert text and "[S" not in text


@pytest.mark.parametrize("text", ["朋友说过一些话。但我自己现在想伤害自己。", "我觉得不如就这样消失。"])
def test_personal_risk_reaches_fixed_support_offline(text):
    async def run():
        graph = Workflow(MockModel(), None)
        return [e async for e in graph.events(ChatInput(text=text))]
    reply = asyncio.run(run())[-1]["reply"]
    assert reply["mode"] == "support" and not reply["sources"]
