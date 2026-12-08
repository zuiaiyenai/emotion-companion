"""Evaluate retrieval ranks and abstention using frozen, synthetic queries."""
import argparse
import asyncio
import json
import statistics
import time
from pathlib import Path

from .workflow import retrieval_query
from .knowledge import PgVectorRetriever
from .seed_knowledge import ROOT


async def rank(retriever, name):
    rows = []
    for query, target in json.loads((ROOT / "knowledge" / name).read_text(encoding="utf-8")):
        started = time.perf_counter()
        search_text = retrieval_query(query[1], query[0]) if isinstance(query, list) else query
        cards = await retriever.search(search_text)
        rows.append({"query": query, "expected": target,
                     "candidates": [[c.id, c.similarity] for c in cards],
                     "ms": round((time.perf_counter() - started) * 1000, 2)})
    return rows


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


async def run(output):
    retriever = PgVectorRetriever()
    retriever.minimum = -1
    calibration = await rank(retriever, "calibration.json")
    def score(t):
        result = summarize(calibration, t)
        return result["recall_at_3"] - result["false_positives"] / result["negative_count"]
    # Choose the least restrictive threshold that maximizes balanced calibration performance.
    threshold = max((i / 100 for i in range(40, 91)), key=score)
    report = {"threshold": threshold, "calibration": calibration}
    for key, filename in (("fixed", "evaluation.json"), ("blind", "blind.json"),
                          ("independent", "independent_v1.json")):
        rows = await rank(retriever, filename)
        report[key] = summarize(rows, threshold)
        report[key + "_rows"] = rows
        print(key, json.dumps(report[key]))
    report["independent_threshold_sensitivity"] = {
        str(t): summarize(report["independent_rows"], t) for t in (0.40, 0.45, 0.50, 0.55, 0.60)
    }
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    return report["fixed"]["hits_at_3"] >= 24


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", type=Path, required=True)
    raise SystemExit(0 if asyncio.run(run(parser.parse_args().output)) else 1)
