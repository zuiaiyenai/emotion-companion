"""Calibrate only on development data; held-out runs reuse the selected policy."""
import argparse
import asyncio
import json
from pathlib import Path

from .evaluate import collect, legacy_metrics, metrics
from .knowledge import PgVectorRetriever


async def calibrate(output):
    retriever = PgVectorRetriever()
    # Warm local model separately from steady-state per-query timings.
    await retriever.candidates("今天想聊聊")
    rows = await collect(retriever, "dev_v11.json")
    rows.extend(await collect(retriever, "calibration.json"))
    options = []
    for floor in (0.45, 0.48, 0.50, 0.52, 0.54, 0.56, 0.58, 0.60):
        for margin in (-0.10, -0.05, 0, 0.025, 0.05, 0.075, 0.10):
            result = metrics(rows, floor, margin)
            options.append(dict(floor=floor, margin=margin, **result))
    # Favor a feasible positive recall, then fewer unsupported results, then
    # higher recall. On ties keep the less restrictive absolute cutoff.
    chosen = max(options, key=lambda r: (r["recall_at_3"] >= .95,
                 -r["false_positives"], r["recall_at_3"], -r["positive_reject_rate"], -r["floor"]))
    report = dict(selected=chosen, baseline=legacy_metrics(rows), rows=rows, options=options)
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    print("V1 baseline", report["baseline"])
    print("V1.1 selected", chosen)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", type=Path, required=True)
    asyncio.run(calibrate(parser.parse_args().output))
