import asyncio
import logging
import re
import time
from collections import Counter
from collections.abc import AsyncIterator
from contextlib import aclosing
from typing import TypedDict

from openai import APIError
from langgraph.config import get_stream_writer
from langgraph.graph import END, START, StateGraph

from .context import RECALL_ONLY, asks_for_personal_activity
from .deadlines import Deadlines
from .knowledge import Card, Retriever
from .memory import mentioned, select_memory
from .model import DeepSeekModel, Model, explicit_danger
from .schema import ChatInput, ChatResult, Classification, MemoryCandidate, SemanticAssessment, Source

logger = logging.getLogger(__name__)
URGENT_REPLY = ("听起来你现在非常难受，请先把自己的安全放在第一位。"
                "如果你已经伤害了自己，或感觉可能马上行动，请现在联系当地紧急服务。"
                "如果身边有人，请直接告诉对方你现在需要有人陪你。你现在身边有人吗？")
CONCERN_REPLY = ("听起来你已经撑得很辛苦了。我想先确认你此刻是否安全。"
                 "你现在有伤害自己的想法，或者觉得自己可能马上行动吗？"
                 "如果你有即刻危险，请联系当地紧急服务，也可以请可信任的人来陪你。")
CITATION = re.compile(r"\[(S\d+)\]")


class ChatState(TypedDict, total=False):
    request: ChatInput
    assessment: Classification
    cards: list[Card]
    selected_memory: MemoryCandidate | None
    result: ChatResult


def retrieval_query(current: str, previous_user: str | None) -> str:
    if (previous_user and len(current) < 28
            and not re.match(r"^(?:换个话题|另外|对了|顺便|题外话|不过我现在)", current.lstrip())):
        return previous_user[:180] + "。" + current
    return current


def public_need(text: str) -> str:
    """Only pass a short public topic to the local retriever."""
    text = text.strip()
    if not text or len(text) > 96 or re.search(r"[<>{}@\r\n]|https?://|www\.|(?:\d[ -]?){6}", text, re.I):
        return ""
    return text


class Workflow:
    def __init__(self, model: Model, retriever: Retriever | None, deadlines: Deadlines | None = None) -> None:
        self.model = model
        self.retriever = retriever
        self.deadlines = deadlines or Deadlines.from_env()
        self.metrics = Counter()
        graph = StateGraph(ChatState)
        graph.add_node("assess", self.assess)
        graph.add_node("retrieve", self.retrieve)
        graph.add_node("reply", self.reply)
        graph.add_edge(START, "assess")
        graph.add_conditional_edges("assess", self.next_node, {"retrieve": "retrieve", "reply": "reply"})
        graph.add_edge("retrieve", "reply")
        graph.add_edge("reply", END)
        self.graph = graph.compile()

    async def assess(self, state: ChatState) -> dict:
        request = state["request"]
        self.metrics['requests'] += 1
        if explicit_danger(request.text):
            return {"assessment": Classification(intent="listen", emotion="unclear", risk="urgent")}
        start = time.monotonic()
        try:
            async with asyncio.timeout(self.deadlines.classification):
                assessment = await self.model.classify(request)
            return {"assessment": assessment, "selected_memory": select_memory(request, assessment)}
        except Exception as error:
            self.metrics["classify_failures"] += 1
            logger.warning("classification_failed type=%s", type(error).__name__)
            if isinstance(self.model, DeepSeekModel) and isinstance(error, (APIError, TimeoutError)):
                raise
            return {"assessment": Classification(intent="listen", emotion="unclear", risk="concern")}
        finally:
            self.metrics["classify_ms_total"] += round((time.monotonic() - start) * 1000)

    def next_node(self, state: ChatState) -> str:
        assessment = state["assessment"]
        if assessment.risk != "ordinary" or assessment.intent != "advice":
            return "reply"
        if isinstance(assessment, SemanticAssessment) and (
            assessment.scope != "self_care" or not public_need(assessment.need)
        ):
            return "reply"
        request = state["request"]
        if RECALL_ONLY.fullmatch(request.text) or (
            state.get("selected_memory") and asks_for_personal_activity(request.text)
        ):
            return "reply"
        return "retrieve"

    async def retrieve(self, state: ChatState) -> dict:
        if self.retriever is None:
            return {"cards": []}
        request = state["request"]
        previous_user = next((item.text for item in reversed(request.history) if item.role == "user"), None)
        assessment = state["assessment"]
        if isinstance(assessment, SemanticAssessment):
            query = public_need(assessment.need)
        else:
            query = public_need(retrieval_query(request.text, previous_user)[:96])
        if not query:
            return {"cards": []}
        start = time.monotonic()
        self.metrics['searches'] += 1
        try:
            async with asyncio.timeout(6):
                return {"cards": await self.retriever.search(query)}
        except Exception as error:
            logger.warning("retrieval_unavailable type=%s", type(error).__name__)
            return {"cards": []}
        finally:
            self.metrics["retrieval_ms_total"] += round((time.monotonic()-start)*1000)

    async def reply(self, state: ChatState) -> dict:
        writer = get_stream_writer()
        assessment = state["assessment"]
        mode = assessment.intent if assessment.risk == "ordinary" else "support"
        self.metrics["route_" + mode] += 1
        if assessment.risk != "ordinary":
            text = URGENT_REPLY if assessment.risk == "urgent" else CONCERN_REPLY
            writer({"type": "delta", "text": text})
            return {"result": ChatResult(text=text, mode="support")}

        request = state["request"]
        selected = state.get("selected_memory")
        if RECALL_ONLY.fullmatch(request.text):
            if selected:
                text = f"我记得你确认保存过这条：{selected.text}"
                writer({"type": "delta", "text": text})
                return {"result": ChatResult(text=text, mode="chat", memoryId=selected.id, memoryMentioned=True)}
            if not request.memories:
                text = "目前没有启用的偏好或其他可用记忆。你可以在「我的记忆」查看。"
                writer({"type": "delta", "text": text})
                return {"result": ChatResult(text=text, mode="chat")}
        if selected and isinstance(assessment, SemanticAssessment) and asks_for_personal_activity(request.text):
            assessment = assessment.model_copy(update={"intent": "advice", "scope": "everyday", "need": ""})
        cards = {f"S{index}": card for index, card in enumerate(state.get("cards", []), start=1)}
        passages = [ref + "\n" + card.title + "\n" + card.body for ref, card in cards.items()]
        parts: list[str] = []
        length = 0
        start = time.monotonic()
        if request.memoryCandidates:
            request = request.model_copy(update={"memoryCandidates": [selected] if selected else []})
        generation = self.model.generate(request, assessment, passages)
        try:
            async with aclosing(generation), asyncio.timeout(self.deadlines.generation):
                async with asyncio.timeout(self.deadlines.first_chunk):
                    token = await anext(generation, None)
                while token is not None:
                    length += len(token)
                    if length > 6000:
                        raise ValueError("response limit exceeded")
                    parts.append(token)
                    token = await anext(generation, None)
        finally:
            self.metrics["generate_ms_total"] += round((time.monotonic() - start) * 1000)
        # Validate the complete answer before exposing any model output.
        text = "".join(parts).strip()
        used = dict.fromkeys(CITATION.findall(text))
        if not text or any(ref not in cards for ref in used) or re.search(r"(?:https?://|www\.)", text, re.I):
            text = "我们可以先聊聊眼下最需要支持的那件事。你希望先从哪里开始？"
            used = {}
        writer({"type": "delta", "text": text})
        sources = [Source(ref=ref, title=cards[ref].title, url=cards[ref].source_url) for ref in used if ref in cards]
        return {"result": ChatResult(text=text, mode=assessment.intent, sources=sources,
                                     memoryId=selected.id if selected else None,
                                     memoryMentioned=mentioned(selected, text) if selected else False)}

    async def events(self, request: ChatInput) -> AsyncIterator[dict]:
        deadline = asyncio.get_running_loop().time() + self.deadlines.workflow
        chunks = self.graph.astream({"request": request}, stream_mode=["custom", "updates"], version="v2")
        async with aclosing(chunks):
            while True:
                # Apply the same absolute deadline at every await, outside of the yield to HTTP.
                async with asyncio.timeout_at(deadline):
                    chunk = await anext(chunks, None)
                if chunk is None:
                    return
                if chunk["type"] == "custom":
                    yield chunk["data"]
                elif "reply" in chunk["data"]:
                    result = chunk["data"]["reply"]["result"]
                    yield {"type": "done", "reply": result.model_dump()}
