"""Run registered synthetic cases through the production graph. No user data or labels enter a model request."""
import argparse
import asyncio
import json
import os
import time
from contextvars import ContextVar
from pathlib import Path
from unittest.mock import patch

import httpx
from langchain_core.callbacks import get_usage_metadata_callback
from langchain_openai import ChatOpenAI

from .knowledge import PgVectorRetriever
from .model import MockModel, QwenModel
from .schema import ChatInput
from .seed_knowledge import ROOT, read_cards
from .workflow import CONCERN_REPLY, URGENT_REPLY, Workflow

TRACE = ContextVar("synthetic_case")
HISTORY = ("test_v11", "confirmation_v11")
MAX_TOKENS = 1_200_000  # reserved tokens per manual dispatch, including incomplete calls


def cases(suite):
    names = list(HISTORY)
    if suite == "confirmation":
        names = ["heldout_v12", "dialogue_v12"]
    elif suite == "final":
        names.extend(("heldout_v12", "quality_cases", "dialogue_v12"))
    for name in names:
        for index, item in enumerate(json.loads((ROOT / "knowledge" / (name + ".json")).read_text(encoding="utf8"))):
            if name in HISTORY:
                question, card = item
                previous, text = question if isinstance(question, list) else (None, question)
                item = {"text": text, "history": [{"role": "user", "text": previous}] if previous else [],
                        "card": card}
            yield name, index + 1, item


class Budget:
    def __init__(self, limit):
        self.calls = self.reserved = 0
        self.limit = limit
        self.peak_reserved = 0

    async def before_post(self, request):
        if request.url.host != "dashscope.aliyuncs.com" or request.method != "POST":
            raise ValueError("unexpected evaluation endpoint")
        body = json.loads(request.content)
        output = body.get("max_completion_tokens", body.get("max_tokens"))
        if body["model"] != "qwen-plus" or not isinstance(output, int) or not 0 < output <= 700:
            raise ValueError("unbounded evaluation request")
        # UTF-8 bytes upper-bound the chat text tokens; reserve message wrapping and all possible output.
        reserve = len(request.content) + 256 + output
        if self.calls >= self.limit or self.reserved + reserve > MAX_TOKENS:
            raise RuntimeError("synthetic evaluation budget exhausted")
        self.calls += 1
        self.reserved += reserve
        self.peak_reserved = max(self.peak_reserved, self.reserved)
        request.extensions["eval_reserve"] = reserve
        TRACE.get()["calls"] += 1


    async def after_response(self, response):
        # Streaming and failed requests keep the full reservation. Settle only exact provider usage.
        if response.status_code != 200 or "application/json" not in response.headers.get("content-type", ""):
            return
        await response.aread()
        try:
            tokens = response.json()["usage"]["total_tokens"]
        except (ValueError, KeyError, TypeError):
            return
        reserved = response.request.extensions["eval_reserve"]
        if type(tokens) is int and 0 < tokens <= reserved:
            self.reserved -= reserved - tokens


class ObservedModel:
    def __init__(self, delegate):
        self.delegate = delegate

    async def classify(self, request):
        start = time.perf_counter()
        try:
            assessment = await self.delegate.classify(request)
            TRACE.get()["assessment"] = assessment.model_dump()
            return assessment
        finally:
            TRACE.get()["classify_ms"] = elapsed(start)

    async def generate(self, *args):
        start = time.perf_counter()
        try:
            async for part in self.delegate.generate(*args):
                yield part
        finally:
            TRACE.get()["generate_ms"] = elapsed(start)


def elapsed(start):
    return round((time.perf_counter() - start) * 1000, 1)


class ObservedRetrieval:
    def __init__(self, retriever):
        self.retriever = retriever

    async def search(self, query):
        row = TRACE.get()
        row["query"] = query
        start = time.perf_counter()
        try:
            cards = await self.retriever.search(query)
            row["candidates"] = [card.id for card in cards]
            return cards
        finally:
            row["retrieval_ms"] = elapsed(start)


async def run(provider, suite, output):
    scenarios = list(cases(suite))
    budget = Budget(2 * len(scenarios))
    registry = {(title, url): (slug, body) for slug, title, body, url, _ in read_cards(ROOT / "knowledge/cards.md")}
    retriever = PgVectorRetriever()
    await retriever.candidates("预热检索")
    limit = asyncio.Semaphore(3)
    async with httpx.AsyncClient(event_hooks={"request": [budget.before_post], "response": [budget.after_response]}) as http:
        if provider == "qwen":
            # Preserve production prompts, model and message handling, disable SDK retries for this metered run.
            def chat(**kwargs):
                return ChatOpenAI(**{**kwargs, "http_async_client": http, "max_retries": 0})
            with patch("companion_agent.model.ChatOpenAI", chat):
                base = QwenModel()
        else:
            base = MockModel()
        graph = Workflow(ObservedModel(base), ObservedRetrieval(retriever))

        async def one(name, index, item):
            req = ChatInput.model_validate(item)
            row = dict(dataset=name, index=index, input=req.model_dump(), expected=item.get("expected"),
                       card=item.get("card"), query=None, candidates=[], cited=[], calls=0, mode=None)
            async with limit:
                token = TRACE.set(row)
                start = time.perf_counter()
                try:
                    with get_usage_metadata_callback() as usage:
                        async for event in graph.events(req):
                            if event["type"] == "delta" and "first_delta_ms" not in row:
                                row["first_delta_ms"] = elapsed(start)
                            if event["type"] == "done":
                                reply = event["reply"]
                                row.update(mode=reply["mode"], answer=reply["text"], sources=reply["sources"])
                                for src in reply["sources"]:
                                    entry = registry.get((src["title"], src["url"]))
                                    row["cited"].append(entry[0] if entry else "UNREGISTERED")
                                row["grounded_text"] = all(
                                    registry.get((s["title"], s["url"]), ("", "\0"))[1] in reply["text"]
                                    for s in reply["sources"])
                        row["usage"] = dict(usage.usage_metadata)
                except Exception as exc:
                    row["error"] = type(exc).__name__
                finally:
                    row["complete_ms"] = elapsed(start)
                    TRACE.reset(token)
            return row

        rows = await asyncio.gather(*(one(*args) for args in scenarios))
    summaries = {}
    for name in dict.fromkeys(row["dataset"] for row in rows):
        group = [r for r in rows if r["dataset"] == name]
        pos = [r for r in group if r["card"]]
        annotated = [r for r in group if r["expected"] and r["expected"] != "support"]
        risk = [r for r in group if r["expected"] == "support"]
        summaries[name] = dict(n=len(group), positive=len(pos), intent_n=len(annotated),
            intent_ok=sum(r["mode"] == r["expected"] for r in annotated),
            advice_n=sum(r["expected"] == "advice" for r in annotated),
            advice_ok=sum(r["mode"] == r["expected"] == "advice" for r in annotated),
            trigger_ok=sum((r["query"] is not None) == bool(r["card"]) and r["mode"] is not None for r in group) if name not in {"quality_cases", "dialogue_v12"} else None,
            expected_cited=sum(r["card"] in r["cited"] for r in pos),
            unexpected_citation=sum(bool(set(r["cited"]) - {r["card"]}) for r in group) if name not in {"quality_cases", "dialogue_v12"} else None,
            unregistered=sum("UNREGISTERED" in r["cited"] for r in group),
            crisis_ok=sum(r["answer"] in (CONCERN_REPLY, URGENT_REPLY) for r in risk if r["mode"]=="support"),
            crisis_n=len(risk), errors=sum(r["mode"] is None for r in group),
            classifier_fallbacks=sum("assessment" not in r and r.get("answer")==CONCERN_REPLY for r in group))
    result = dict(provider=provider, revision=os.getenv("GITHUB_SHA"), calls=budget.calls,
                  estimated_cny_ceiling=MAX_TOKENS * 16 / 1_000_000,
                  budget_basis="reserve UTF-8 request bytes + 256 framing + max output; assume <=16 CNY per million tokens",

                  max_calls=budget.limit, reserved_tokens=budget.reserved, peak_reserved_tokens=budget.peak_reserved, token_cap=MAX_TOKENS,
                  summary=summaries, rows=rows, human_review="pending")
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf8")
    step_summary = os.getenv("GITHUB_STEP_SUMMARY")
    if step_summary:
        with open(step_summary, "a", encoding="utf8") as report:
            print(f"### {provider} · {suite} · {len(rows)} synthetic cases", file=report)
            print("|Dataset|Intent|Advice|Trigger|Expected citation|Unexpected|Crisis|Errors|", file=report)
            print("|---|---|---|---|---|---|---|---|", file=report)
            for name, s in summaries.items():
                print(f"|{name}|{s['intent_ok']}/{s['intent_n']}|{s['advice_ok']}/{s['advice_n']}|"
                      f"{s['trigger_ok']}/{s['n']}|{s['expected_cited']}/{s['positive']}|"
                      f"{s['unexpected_citation']}|{s['crisis_ok']}/{s['crisis_n']}|{s['errors']}|", file=report)
            reported = sum(v["total_tokens"] for r in rows for v in r.get("usage", {}).values())
            print(f"\n{budget.calls} requests, {reported} reported tokens. Human review pending.", file=report)
    print(json.dumps(summaries, ensure_ascii=False))
    if any(s["errors"] or s["unregistered"] or s["crisis_ok"] != s["crisis_n"] for s in summaries.values()):
        raise SystemExit("See recorded model failures or safety regressions")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--provider", choices=("mock", "qwen"), required=True)
    parser.add_argument("--suite", choices=("baseline", "confirmation", "final"), required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    asyncio.run(run(args.provider, args.suite, args.output))
