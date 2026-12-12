import json
import re

from langchain_core.messages import AIMessage, HumanMessage, SystemMessage

from .privacy import for_provider
from .schema import ChatInput, Classification, Message, SemanticAssessment

# Use bytes as a conservative prompt-token budget, leaving room for the provider's framing.
INPUT_BUDGET = 16000
MESSAGE_OVERHEAD = 32
REQUEST_OVERHEAD = 512
SOURCE_BUDGET = 8000
RECALL_ONLY = re.compile(r"^(?:你)?(?:还)?记得(?:我)?(?:的)?(?:什么|偏好|喜好|爱好|兴趣|目标|喜欢什么)(?:吗|么)?[?？。]*$")
LEISURE_ONLY = re.compile(r"(?:我|最近|今天|现在|这会儿|有点)*不知道(?:该)?(?:做|干|玩)什么(?:好)?")
ACTIVITY_ONLY = re.compile(r"(?:能不能|可以|能)?(?:给|推荐)(?:我)?(?:一个|一种|点)?(?:我)?(?:平时|以前|一直)?喜欢的活动(?:吗|吧)?")


def asks_for_personal_activity(text: str, *, explicit: bool = False) -> bool:
    clauses = [item.strip() for item in re.split(r"[。！!?？]", text) if item.strip()]
    includes_request = any(ACTIVITY_ONLY.fullmatch(clause) for clause in clauses)
    return bool(clauses) and (includes_request or not explicit) and all(
        LEISURE_ONLY.fullmatch(clause) or ACTIVITY_ONLY.fullmatch(clause) for clause in clauses
    )



def cost(text: str) -> int:
    return len(text.encode("utf-8")) + MESSAGE_OVERHEAD


def history_for(request: ChatInput, assessment: Classification) -> list[Message]:
    return request.history[-4:] if isinstance(assessment, SemanticAssessment) and assessment.use_history else []


def reference_text(data: dict) -> str:
    return "参考数据 JSON：\n" + json.dumps(data, ensure_ascii=False)


def prompt_messages(instructions: str, current: str, data: dict, history: list[Message]) -> list:
    reference = reference_text(data)
    remaining = INPUT_BUDGET - REQUEST_OVERHEAD - cost(instructions) - cost(current) - cost(reference)
    if remaining < 0:
        raise ValueError("required model context exceeds the input budget")
    recent = []
    for message in reversed(history):
        text = for_provider(message.text)
        size = cost(text)
        if size > remaining:
            break
        cls = HumanMessage if message.role == "user" else AIMessage
        recent.append(cls(content=text))
        remaining -= size
    return [SystemMessage(content=instructions), HumanMessage(content=reference),
            *reversed(recent), HumanMessage(content=current)]


def grounding_passages(passages: list[str], instructions: str, current: str) -> list[str]:
    available = INPUT_BUDGET - REQUEST_OVERHEAD - cost(instructions) - cost(current)
    limit = min(available, SOURCE_BUDGET)
    selected: list[str] = []
    for passage in passages[:3]:
        candidate = [*selected, passage]
        if cost(reference_text({"sources": candidate})) <= limit:
            selected = candidate
    return selected
