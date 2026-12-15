import asyncio
from types import SimpleNamespace
from unittest.mock import AsyncMock

from companion_agent.followup import GenerateInput, Selection, generate
from companion_agent.model import ChatCompletionModel
from companion_agent.privacy import for_provider
from companion_agent.schema import ChatInput, SemanticAssessment

EMAIL = "synthetic-contact@example.invalid"
PHONE = "13" + "0" * 9
DOCUMENT = "0" * 18
COMPANION = {"name": "小禾", "tone": "steady", "support": "listen"}


def test_redaction_preserves_context_and_hides_explicit_credentials():
    clean = for_provider("明天晚上八点聊阅读。密码：dummy-test，身份证号：" + DOCUMENT + "。")
    assert "明天晚上八点聊阅读" in clean
    assert "dummy-test" not in clean and DOCUMENT not in clean
    assert "[凭据已隐藏]" in clean and "[证件号码已隐藏]" in clean


def test_classification_history_generation_memory_and_followup_minimize_contact_data():
    provider = object.__new__(ChatCompletionModel)
    assessment = SemanticAssessment(intent="chat", risk="ordinary", emotion="neutral", scope="none",
                                    use_history=True, need="")
    classifier = AsyncMock(return_value=assessment)
    provider.classifier = SimpleNamespace(ainvoke=classifier)
    outbound = []

    class Captured:
        async def astream(self, messages, **kwargs):
            outbound.extend(messages)
            yield SimpleNamespace(usage_metadata=None, text="合成响应")

    provider.chat = Captured()
    req = ChatInput(text="今天想聊纸艺。" + EMAIL, history=[{"role": "user", "text": "资料包括 " + PHONE}],
                    memoryCandidates=[{"id": "synthetic", "text": "纸艺资料 " + EMAIL, "category": "interest"}])
    selection = AsyncMock(return_value=Selection(anchor=PHONE, focus="progress"))
    followup_model = SimpleNamespace(chat=SimpleNamespace(
        with_structured_output=lambda *args, **kwargs: SimpleNamespace(ainvoke=selection)))

    async def exercise():
        result = await provider.classify(req)
        assert [part async for part in provider.generate(req, result, [])] == ["合成响应"]
        reply = await generate(followup_model, GenerateInput(
            companion=COMPANION, content="聊聊阅读。" + EMAIL, context="联系资料 " + PHONE))
        assert PHONE not in reply

    asyncio.run(exercise())
    for messages in (classifier.await_args.args[0], outbound, selection.await_args.args[0]):
        prompt = " ".join(message.content for message in messages)
        assert EMAIL not in prompt and PHONE not in prompt
        assert "[邮箱已隐藏]" in prompt and "[手机号已隐藏]" in prompt
    assert "小禾" not in selection.await_args.args[0][-1].content
    assert "纸艺" in outbound[-1].content
    assert req.text.endswith(EMAIL)  # The stored request is never rewritten by provider redaction.


def test_explicit_identifiers_and_address_are_removed_without_losing_the_topic():
    clean = for_provider("姓名：王小语，用户名：private_id，住址：青竹街4号。今晚还想聊阅读。")
    for private in ("王小语", "private_id", "青竹街"):
        assert private not in clean
    assert "今晚还想聊阅读" in clean
