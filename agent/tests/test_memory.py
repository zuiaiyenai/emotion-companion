import asyncio

import pytest

from companion_agent.memory import select_memory, suggest
from companion_agent.model import MockModel
from companion_agent.schema import ChatInput, Classification, MemoryCandidate, SemanticAssessment
from companion_agent.workflow import Workflow

ART = MemoryCandidate(id="art", text="我一直很喜欢画画。", category="interest")
GOAL = MemoryCandidate(id="goal", text="我的目标是完成阅读计划。", category="goal")
ORDINARY = Classification(intent="chat", emotion="neutral", risk="ordinary")


@pytest.mark.parametrize(("text", "category"), [
    ("我一直很喜欢画画。", "interest"), ("我希望你用短句。", "preference"),
    ("记住：我的目标是完成阅读计划。", "goal"), ("请帮我记住这个事项。", "other"),
])
def test_suggestions_only_return_drafts(text, category):
    assert suggest(text).category == category


@pytest.mark.parametrize("text", [
    "今天还不错。", "请帮我记住银行卡928145223001", "我想死", "这件事以后不要记住",
    "我希望你不要记住我喜欢画画。",
])
def test_no_ordinary_or_sensitive_suggestions(text):
    assert suggest(text) is None


def test_selects_at_most_one_relevant_memory_and_avoids_repeating_it():
    request = ChatInput(text="最近不知道做什么好。", memoryCandidates=[GOAL, ART])
    assert select_memory(request, ORDINARY) == ART
    assert select_memory(request.model_copy(update={"recentMemoryId": ART.id}), ORDINARY) is None
    assert select_memory(request.model_copy(update={"text": "早安"}), ORDINARY) is None
    assert select_memory(request, ORDINARY.model_copy(update={"risk": "concern"})) is None


@pytest.mark.parametrize("scope", ["outside", "self_care"])
def test_only_an_explicit_personal_activity_can_correct_advice_routing(scope):
    assessment = SemanticAssessment(intent="advice", emotion="neutral", risk="ordinary",
                                    scope=scope, use_history=False, need="安排休闲活动")
    request = ChatInput(text="最近不知道做什么好。能给一个我平时喜欢的活动吗？", memoryCandidates=[ART])
    assert select_memory(request, assessment) == ART
    assert select_memory(request.model_copy(update={"text": "最近不知道做什么好。替我写代码。"}), assessment) is None
    assert select_memory(request, assessment.model_copy(update={"scope": "medical"})) is None


def test_workflow_reports_used_id_in_agent_reply():
    async def reply():
        request = ChatInput(text="最近不知道做什么好。", memoryCandidates=[GOAL, ART])
        return [event async for event in Workflow(MockModel(), None).events(request)][-1]["reply"]

    result = asyncio.run(reply())
    assert result["memoryId"] == "art"
    assert result["memoryMentioned"] is True
    assert "画画" in result["text"]
    assert "阅读计划" not in result["text"]


def test_workflow_keeps_the_authorized_interest_when_classifier_selects_public_advice():
    class PersonalActivityModel(MockModel):
        async def classify(self, request):
            return SemanticAssessment(intent="advice", emotion="neutral", risk="ordinary",
                                      scope="self_care", use_history=False, need="安排休闲活动")

        async def generate(self, request, assessment, passages):
            assert assessment.scope == "everyday"
            assert request.memoryCandidates == [ART]
            assert not passages
            yield "可以画画。"

    class UnexpectedRetriever:
        async def search(self, query):
            pytest.fail("an explicitly requested personal interest does not need public retrieval")

    async def reply():
        request = ChatInput(text="最近不知道做什么好。能给一个我平时喜欢的活动吗？", memoryCandidates=[GOAL, ART])
        graph = Workflow(PersonalActivityModel(), UnexpectedRetriever())
        return [event async for event in graph.events(request)][-1]["reply"]

    assert asyncio.run(reply())["memoryId"] == ART.id


def test_specific_recall_needs_topic_evidence_and_category_recall_uses_relevant_type():
    request = ChatInput(text="你记得我最喜欢什么颜色吗？", memoryCandidates=[GOAL, ART])
    assert select_memory(request, ORDINARY) is None
    assert select_memory(request.model_copy(update={"text": "你记得我的爱好吗？"}), ORDINARY) == ART
    assert select_memory(request.model_copy(update={"text": "你还记得我的目标吗？"}), ORDINARY) == GOAL


def test_explicit_activity_uses_authorized_interest_when_classifier_returns_no_scope():
    assessment = SemanticAssessment(intent="advice", emotion="neutral", risk="ordinary",
                                    scope="none", use_history=False, need="")
    request = ChatInput(text="最近不知道做什么好。能给一个我平时喜欢的活动吗？",
                        memoryCandidates=[GOAL, ART])
    assert select_memory(request, assessment) == ART
    assert select_memory(request, assessment.model_copy(update={"scope": "medical"})) is None


def test_exact_recall_returns_only_authorized_record_without_generation_or_retrieval():
    class MisclassifiedModel(MockModel):
        async def classify(self, request):
            return SemanticAssessment(intent="advice", emotion="neutral", risk="ordinary",
                                      scope="self_care", use_history=True, need="休闲放松")

        def generate(self, request, assessment, passages):
            pytest.fail("Exact recall must not send the authorized record for generation")

    class UnexpectedRetriever:
        async def search(self, query):
            pytest.fail("Exact recall does not use public knowledge")

    async def reply():
        request = ChatInput(text="你还记得我的目标吗？", memoryCandidates=[ART, GOAL],
                            memories=["旧说话偏好"], recentMemoryId=GOAL.id)
        workflow = Workflow(MisclassifiedModel(), UnexpectedRetriever())
        return [event async for event in workflow.events(request)]

    delta, done = asyncio.run(reply())
    assert delta["text"] == done["reply"]["text"]
    assert done["reply"]["memoryId"] == GOAL.id
    assert done["reply"]["memoryMentioned"] is True
    assert GOAL.text in delta["text"] and ART.text not in delta["text"]


def test_other_category_recalls_legacy_conversation_preference_after_edit():
    preference = MemoryCandidate(id="pref", text="我希望先聊感受。", category="other")
    different_topic = MemoryCandidate(id="topic", text="我希望先聊历史建筑。", category="other")
    request = ChatInput(text="你记得我的偏好吗？", memoryCandidates=[different_topic, preference])
    assert select_memory(request, ORDINARY) == preference
    assert select_memory(request.model_copy(update={"memoryCandidates": [different_topic]}), ORDINARY) is None


@pytest.mark.parametrize("phrase", ["我更需要先被倾听", "我需要你先听我说。", "我更需要先听我讲！"])
def test_legacy_listening_recall_preserves_order_and_explicit_categories(phrase):
    assert suggest(phrase).category == "preference"
    old = MemoryCandidate(id="legacy", text=phrase, category="other")
    explicit = old.model_copy(update={"id": "explicit", "category": "goal"})
    prompt = ChatInput(text="你记得我的偏好吗？", memoryCandidates=[explicit, ART, old])
    assert select_memory(prompt, ORDINARY) == old
    assert select_memory(prompt.model_copy(update={"text": "不要记住我的偏好"}), ORDINARY) is None
    assert select_memory(prompt.model_copy(update={"memoryCandidates": [explicit, ART]}), ORDINARY) is None


@pytest.mark.parametrize("text", ["我需要先买书", "我需要先被倾听吗？", "我更需要先被倾听，不要记住", "他需要先被倾听"])
def test_other_records_do_not_become_preferences(text):
    assert suggest(text) is None
    item = MemoryCandidate(id="unrelated", text=text, category="other")
    assert select_memory(ChatInput(text="你记得我的偏好吗？", memoryCandidates=[item]), ORDINARY) is None
