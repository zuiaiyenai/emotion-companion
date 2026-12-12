import asyncio
from unittest.mock import AsyncMock

from companion_agent.context import INPUT_BUDGET, REQUEST_OVERHEAD, cost, grounding_passages, prompt_messages
from companion_agent.model import ChatCompletionModel, MockModel, reply_prompt
from companion_agent.schema import ChatInput, Classification, Message, SemanticAssessment
from companion_agent.workflow import Workflow

PREFERENCES = {"length": "shortReply", "tone": "lively", "humor": "playful", "emotion": "reflective",
               "comfort": "giveSpace", "advice": "smallStep", "questions": "rare", "cadence": "brisk",
               "warmth": "warm", "happy": "celebrate", "sad": "giveSpace", "expressions": []}


def test_context_budget_keeps_current_message_and_a_suffix_of_history():
    previous = Message(role="user", text="很" * 6000)
    messages = prompt_messages("安全规则", "当前指令", {"confirmed_memory": "授权的记忆"}, [
        Message(role="assistant", text="更早的回答"), previous, Message(role="user", text="最近的话"),
    ])
    assert [message.content for message in messages[2:]] == ["最近的话", "当前指令"]
    assert sum(cost(message.content) for message in messages) + REQUEST_OVERHEAD <= INPUT_BUDGET


def test_style_uses_only_relevant_cues_and_current_request_priority():
    current = ChatInput(text="今天别开玩笑。请详细说说。", style=PREFERENCES,
                        companion={"name": "小树", "tone": "bright", "support": "listen"})
    prompt = reply_prompt(current, Classification(intent="chat", emotion="happy", risk="ordinary"), False)
    assert prompt.index("用户本轮的明确要求") < prompt.index("陪伴偏好：") < prompt.index("交流风格只提供适度偏好")
    assert "本轮不使用玩笑" in prompt
    assert "安慰时给一点空间" not in prompt
    assert "从一件可试的小事讲起" not in prompt
    clarification = reply_prompt(current, Classification(intent="clarify", emotion="unclear", risk="ordinary"), False)
    assert "交流风格只提供适度偏好" not in clarification


def test_grounding_budget_uses_complete_cards_and_preserves_refs():
    oversized = "S1\n大卡\n" + "字" * 3000
    small = "S2\n小卡\n感受脚底接触地面。"
    assert grounding_passages([oversized, small], "系统规则", "当前消息") == [small]


def test_long_unicode_turn_leaves_room_for_complete_grounding_cards():
    instructions = "资料选择规则" * 45
    current = "🙂" * 2000
    large = "S1\n大卡\n" + "字" * 2400
    small = "S2\n小卡\n感受脚底接触地面。"
    sources = grounding_passages([large, small], instructions, current)
    assert sources == [small]
    messages = prompt_messages(instructions, current, {"sources": sources}, [])
    assert messages[-1].content == current
    assert sum(cost(message.content) for message in messages) + REQUEST_OVERHEAD <= INPUT_BUDGET


def test_grounding_uses_public_cards_without_style_or_memory():
    model = object.__new__(ChatCompletionModel)
    model.chat = AsyncMock()
    model.chat.ainvoke.return_value.text = "S2"
    request = ChatInput(text="怎么用感官缓解候场紧张？", style=PREFERENCES,
                        memoryCandidates=[{"id": "protected", "text": "刻纸鲸", "category": "interest"}],
                        history=[{"role": "user", "text": "过往对话"}])
    result = SemanticAssessment(intent="advice", emotion="anxious", risk="ordinary",
                                scope="self_care", need="临场紧张", use_history=False)
    async def generate():
        return [piece async for piece in model.generate(request, result, ["S2\n当下\n感受脚底接触地面。"])]

    parts = asyncio.run(generate())
    messages = model.chat.ainvoke.await_args.args[0]
    joined = " ".join(message.content for message in messages)
    assert "刻纸鲸" not in joined and "过往对话" not in joined and "低压力步骤" not in joined
    assert parts == ["如果你愿意，可以从这一步开始。感受脚底接触地面。 [S2]"]


def test_workflow_excludes_unrelated_memory_before_generation():
    class ObservedModel(MockModel):
        def generate(self, request, result, passages):
            assert not request.memoryCandidates
            return super().generate(request, result, passages)

    request = ChatInput(text="今天看见落霞了。", style=PREFERENCES,
                        memoryCandidates=[{"id": "protected", "text": "我喜欢刻纸鲸", "category": "interest"}])
    async def collect():
        return [event async for event in Workflow(ObservedModel(), None).events(request)]

    events = asyncio.run(collect())
    assert events[-1]["reply"]["memoryId"] is None



def test_classification_distinguishes_reply_format_from_topic_change():
    model = object.__new__(ChatCompletionModel)
    model.classifier = AsyncMock()
    request = ChatInput(text="这次简短一点就好。", history=[
        Message(role="user", text="我决定把手边的旧地图收在一起。"),
        Message(role="assistant", text="整理好后回看会方便些。"),
    ])

    asyncio.run(model.classify(request))
    prompt, payload = model.classifier.ainvoke.await_args.args[0]
    assert "没另给主题时，沿用紧邻的相关话题" in prompt.content
    assert "已给出独立的新话题时，以当前需求为准" in prompt.content
    assert request.text in payload.content and request.history[0].text in payload.content
