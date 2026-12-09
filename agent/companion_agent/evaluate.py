"""Evaluate retrieval ranks and abstention using frozen, synthetic queries."""
import argparse
import asyncio
import json
import statistics
import time
from pathlib import Path

from .workflow import Workflow, retrieval_query
from .model import MockModel
from .schema import ChatInput
from .seed_knowledge import ROOT, read_cards
from .knowledge import PgVectorRetriever, vector_literal


def summarize(rows, threshold):
    ranks, negatives = [], []
    rejected = 0
    for row in rows:
        ids = [slug for slug, score in row["candidates"] if score >= threshold]
        if row["expected"] is None:
            negatives.append(bool(ids))
        else:
            rejected += int(not ids)
            ranks.append(ids.index(row["expected"]) + 1 if row["expected"] in ids else 0)
    return {"positive_count": len(ranks), "negative_count": len(negatives),
            "hits_at_1": ranks.count(1), "hits_at_3": sum(bool(r) for r in ranks),
            "recall_at_1": ranks.count(1) / len(ranks),
            "recall_at_3": sum(bool(r) for r in ranks) / len(ranks),
            "mrr_at_3": statistics.mean(1/r if r else 0 for r in ranks),
            "false_positives": sum(negatives),
            "positive_reject_rate": rejected / len(ranks),
            "out_of_domain_false_positive_rate": sum(negatives) / len(negatives) if negatives else None,
            "mean_ms": statistics.mean(row["ms"] for row in rows)}


async def collect(retriever, filename):
    rows = []
    for item in json.loads((ROOT / "knowledge" / filename).read_text(encoding="utf-8")):
        if isinstance(item, dict):
            prior = next((m["text"] for m in reversed(item.get("history", [])) if m["role"] == "user"), None)
            query = [prior, item["text"]] if prior else item["text"]
            expected = item["card"]
        else:
            query, expected = item
        text = retrieval_query(query[1], query[0]) if isinstance(query, list) else query
        started = time.perf_counter()
        cards, other = await retriever.candidates(text)
        elapsed = (time.perf_counter() - started) * 1000
        legacy_text = (query[0][:180] + "。" + query[1] if isinstance(query, list) and len(query[1]) < 28
                       else query[1] if isinstance(query, list) else query)
        # Time the original search separately: one query embedding plus SQL, no scope vectors.
        started_legacy = time.perf_counter()
        vector = vector_literal(next(iter(retriever.model.query_embed(legacy_text))))
        legacy = await asyncio.to_thread(retriever.find_cards, vector)
        legacy_ms = round((time.perf_counter() - started_legacy) * 1000, 2)
        rows.append(dict(legacy_ms=legacy_ms, legacy_candidates=[[c.id, c.similarity] for c in legacy], query=query, expected=expected, other=other,
                         candidates=[[c.id, c.similarity] for c in cards],
                         ms=round(elapsed, 2)))
    return rows


def legacy_metrics(rows):
    return summarize([{**r, "candidates": r["legacy_candidates"], "ms": r["legacy_ms"]} for r in rows], .45)


def metrics(rows, floor, margin):
    screened = []
    for row in rows:
        candidates = row["candidates"]
        if candidates and margin is not None and candidates[0][1] < row["other"] + margin:
            candidates = []
        screened.append({**row, "candidates": candidates})
    return summarize(screened, floor)


async def workflow_evaluation(retriever, rows):
    workflow = Workflow(MockModel(), retriever)
    registry = {(title, url): (slug, body) for slug, title, body, url, _ in read_cards(ROOT / "knowledge" / "cards.md")}
    results = []
    for row in rows:
        query = row["query"]
        previous, text = query if isinstance(query, list) else (None, query)
        request = ChatInput(text=text, history=[{"role": "user", "text": previous}] if previous else [])
        before = workflow.metrics["searches"]
        async for event in workflow.events(request):
            if event["type"] != "done":
                continue
            reply = event["reply"]
            sources = [registry[(src["title"], src["url"])] for src in reply["sources"]]
            ids = [slug for slug, _ in sources]
            results.append(dict(query=query, expected=row["expected"], mode=reply["mode"],
                                searched=workflow.metrics["searches"] > before, cited=ids,
                                answer=reply["text"], sources=reply["sources"],
                                verbatim=all(body in reply["text"] for _, body in sources)))
    n = len(results)
    citations = [r for r in results if r["cited"]]
    return dict(provider="mock", cases=n, searched=sum(r["searched"] for r in results),
                trigger_accuracy=sum(r["searched"] == bool(r["expected"]) for r in results)/n,
                cited_decision_accuracy=sum(bool(r["cited"]) == bool(r["expected"]) for r in results)/n,
                cited_cases=len(citations), expected_card_cited=sum(r["expected"] in r["cited"] for r in citations),
                verbatim_cases=sum(r["verbatim"] for r in citations), human_semantics="pending", rows=results)


async def run(output):
    retriever = PgVectorRetriever()
    started = time.perf_counter()
    await retriever.candidates("今天想聊聊")
    report = dict(threshold=retriever.minimum, scope_margin=retriever.margin,
                  warmup_ms=round((time.perf_counter()-started)*1000, 2), legacy={}, floor_only={})
    for key, name in (("fixed", "evaluation.json"), ("blind", "blind.json"),
                      ("independent", "independent_v1.json"), ("v11", "test_v11.json"),
                      ("confirmation", "confirmation_v11.json"), ("heldout_v12", "heldout_v12.json")):
        rows = await collect(retriever, name)
        report[key] = metrics(rows, retriever.minimum, retriever.margin)
        report["floor_only"][key] = metrics(rows, retriever.minimum, None)
        report["legacy"][key] = legacy_metrics(rows)
        report[key + "_rows"] = rows
        print(key, json.dumps(report[key]))
    report["workflow"] = await workflow_evaluation(retriever, report["v11_rows"])
    report["confirmation_workflow"] = await workflow_evaluation(retriever, report["confirmation_rows"])
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    held = report["v11"]
    return (report["fixed"]["hits_at_3"] >= 24 and held["recall_at_3"] >= .95
            and held["positive_reject_rate"] <= .05 and held["out_of_domain_false_positive_rate"] <= .20)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", type=Path, required=True)
    raise SystemExit(0 if asyncio.run(run(parser.parse_args().output)) else 1)
