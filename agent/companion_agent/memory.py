"""Extract unconfirmed suggestions and rank only Java-authorized memories."""
import re
from typing import Literal

from pydantic import BaseModel

from .context import RECALL_ONLY, asks_for_personal_activity
from .model import CONCERN, explicit_danger
from .schema import Category, ChatInput, Classification, Memory, MemoryCandidate, SemanticAssessment, Text

RECALL = re.compile(r"记得.{0,12}(?:偏好|喜欢|喜好|爱好|兴趣|目标|什么)|记住了什么|有什么记忆")
RECALL_CATEGORY = re.compile(r"记得我(?:的|具体|平时|最|一直)?(偏好|喜好|爱好|兴趣|目标|喜欢什么)(?:吗|么)?[？?。]*$")
CATEGORIES = {"偏好": "preference", "喜好": "preference", "爱好": "interest", "兴趣": "interest",
              "目标": "goal", "喜欢什么": "interest"}
LISTENING = re.compile(r"我(?:更)?需要(?:你)?(?:先)?(?:被倾听|听我说|听我讲)[。！!]*")
LEGACY_PREFERENCE = re.compile(
    r"^我(?:喜欢|更喜欢|想要).*(?:回应|口吻|说话方式|聊天方式)"
    r"|^我(?:希望|更喜欢)(?:你|我们)?(?:先|只)(?:聊(?:聊)?感受|听我(?:说|讲)|说重点|说结论)"
)
FREE_TIME = re.compile(r"不知道(?:该)?(?:做|干|玩)什么|空闲|打发时间|喜欢的活动|想找点事")
WITHDRAWAL = re.compile(r"不要(?:再)?(?:记|保存)|别(?:再)?记|忘掉|删除记忆|不希望你记")
EXPLICIT = re.compile(r"^(?:请|你可以|能不能|可以)?(?:帮我)?记住(?:一下)?[：:，, ]*(.+)$")
STABLE = {
    "interest": re.compile(r"^我(?:一直|平时|从小|特别|最)?(?:很|挺|比较)?(?:喜欢|热爱|爱好).{2,}"),
    "preference": re.compile(r"^我(?:希望你|更喜欢你|习惯你).{2,}"),
    "goal": re.compile(r"^我(?:的长期目标是|的目标是|一直想).{2,}"),
}
PRIVATE = re.compile(r"密码|验证码|身份证|银行卡|住址|电话号码|密钥|https?://|www\.|[0-9]{7,}|@")
TOPIC_PREFIX = re.compile(r"^我(?:一直|平时|从小|特别|最)?(?:很|挺|比较)?(?:喜欢|热爱|爱好|想|希望你|的长期目标是|的目标是)")
COMMON = {"可以", "什么", "以后", "希望", "最近", "一直", "平时", "比较", "特别", "一下", "我的", "我想", "自己", "正在"}


class SuggestionInput(BaseModel):
    text: Text


class Suggestion(BaseModel):
    text: Memory
    category: Category


def suggest(text: str) -> Suggestion | None:
    if PRIVATE.search(text) or WITHDRAWAL.search(text) or explicit_danger(text) or CONCERN.search(text):
        return None
    explicit = EXPLICIT.fullmatch(text)
    value = explicit[1].strip() if explicit else text.strip()
    category: Category | Literal["unknown"] = next(
        (name for name, cue in STABLE.items() if cue.match(value)), "unknown"
    )
    if LISTENING.fullmatch(value):
        category = "preference"
    if not explicit and category == "unknown":
        return None
    value = value.encode("utf-16-le")[:600].decode("utf-16-le", errors="ignore").strip()
    return Suggestion(text=value, category="other" if category == "unknown" else category) if value else None


def terms(text: str) -> set[str]:
    parts = re.findall(r"[a-z0-9]{2,}|[\u4e00-\u9fff]+", TOPIC_PREFIX.sub("", text.strip().lower()))
    result = set()
    for part in parts:
        if part.isascii():
            result.add(part)
        else:
            result.update(part[i:i+2] for i in range(len(part) - 1))
    return result - COMMON


def memory_category(item: MemoryCandidate) -> Category:
    if item.category != "other":
        return item.category
    if LISTENING.fullmatch(item.text.strip()) or LEGACY_PREFERENCE.search(item.text):
        return "preference"
    return next((name for name, pattern in STABLE.items() if pattern.match(item.text)), "other")


def recalled_memory(request: ChatInput) -> MemoryCandidate | None:
    category = RECALL_CATEGORY.search(request.text)
    if category:
        wanted = CATEGORIES[category[1]]
        return next((item for item in request.memoryCandidates if memory_category(item) == wanted), None)
    if RECALL_ONLY.fullmatch(request.text) or request.text.rstrip("?？。") in {
        "你记住了什么", "记住了什么", "你有什么记忆", "有什么记忆",
    }:
        return request.memoryCandidates[0]
    query = terms(request.text)
    best = max(request.memoryCandidates, key=lambda item: len(query & terms(item.text)))
    return best if query & terms(best.text) else None


def select_memory(request: ChatInput, assessment: Classification) -> MemoryCandidate | None:
    if not request.memoryCandidates or assessment.risk != "ordinary" or WITHDRAWAL.search(request.text):
        return None
    if isinstance(assessment, SemanticAssessment) and assessment.scope == "medical":
        return None
    if RECALL.search(request.text):
        return recalled_memory(request)
    personal_activity = asks_for_personal_activity(request.text)
    if (assessment.intent == "advice" and isinstance(assessment, SemanticAssessment)
            and assessment.scope != "everyday" and not personal_activity):
        return None
    query = terms(request.text)
    leisure = bool(FREE_TIME.search(request.text))
    choices = []
    for item in request.memoryCandidates:
        if item.id == request.recentMemoryId:
            continue
        interest = memory_category(item) == "interest"
        if personal_activity and not interest:
            continue
        score = len(query & terms(item.text)) * 2 + bool(interest and leisure)
        if score:
            choices.append((score, item))
    return max(choices, key=lambda entry: entry[0])[1] if choices else None


def mentioned(item: MemoryCandidate, reply: str) -> bool:
    """Use visible topic evidence before resolving a later 'forget that' request."""
    return bool(terms(item.text) & terms(reply))
