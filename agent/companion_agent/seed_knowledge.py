import argparse
import asyncio
import json
import os
import re
from pathlib import Path

import psycopg

from .knowledge import PgVectorRetriever, vector_literal

ROOT = Path(__file__).resolve().parent.parent
CARD = re.compile(
    r"^## ([a-z-]+) \| ([^\n]+)\n来源：(https://[^\n]+)\n许可：([^\n]+)\n\n(.+?)(?=\n## |\Z)",
    re.MULTILINE | re.DOTALL,
)


def read_cards(path: Path) -> list[tuple[str, str, str, str, str]]:
    cards = [
        (slug, title.strip(), body.strip(), url.strip(), license_.strip())
        for slug, title, url, license_, body in CARD.findall(path.read_text(encoding="utf-8"))
    ]
    ids = {card[0] for card in cards}
    if len(cards) != 20 or len(ids) != 20:
        raise ValueError("Expected exactly 20 unique knowledge cards")
    return cards


def seed() -> None:
    dsn = os.environ["KNOWLEDGE_WRITE_DSN"]
    cards = read_cards(ROOT / "knowledge/cards.md")
    model = PgVectorRetriever().model
    texts = [f"{title}\n{body}" for _, title, body, _, _ in cards]
    with psycopg.connect(dsn, connect_timeout=5) as db:
        with db.cursor() as cursor:
            for card, embedding in zip(cards, model.passage_embed(texts), strict=True):
                if len(embedding) != 512:
                    raise ValueError("Embedding dimension must be 512")
                cursor.execute(
                    """INSERT INTO knowledge.card(id, title, body, source_url, license, embedding)
                       VALUES (%s, %s, %s, %s, %s, %s::vector)
                       ON CONFLICT(id) DO UPDATE SET title=excluded.title, body=excluded.body,
                       source_url=excluded.source_url, license=excluded.license, embedding=excluded.embedding""",
                    (*card, vector_literal(embedding)),
                )
    print(f"Indexed {len(cards)} knowledge cards")


async def evaluate() -> int:
    questions = json.loads((ROOT / "knowledge/evaluation.json").read_text(encoding="utf-8"))
    retriever = PgVectorRetriever()
    hits = 0
    for query, expected in questions:
        actual = [card.id for card in await retriever.search(query)]
        if expected in actual:
            hits += 1
        else:
            print(f"Miss: {query} expected={expected} got={actual}")
    print(f"Recall@3: {hits}/{len(questions)}")
    return 0 if hits >= 24 else 1


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--evaluate", action="store_true")
    args = parser.parse_args()
    if args.evaluate:
        raise SystemExit(asyncio.run(evaluate()))
    seed()
