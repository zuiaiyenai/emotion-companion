import argparse
import asyncio
import hashlib
import json
import os
import re
import shutil
from pathlib import Path
from tempfile import NamedTemporaryFile
from urllib.request import urlopen
from urllib.error import URLError

import psycopg

from .knowledge import PgVectorRetriever, model_directory, vector_literal

ROOT = Path(__file__).resolve().parent.parent
CARD = re.compile(
    r"^## ([a-z-]+) \| ([^\n]+)\n来源：(https://[^\n]+)\n许可：([^\n]+)\n\n(.+?)(?=\n## |\Z)",
    re.MULTILINE | re.DOTALL,
)
MODEL_REPO = "https://www.modelscope.cn/models/Qdrant/bge-small-zh-v1.5/resolve/master/"
MODEL_FILES = {
    "config.json": "9088751d39abbf86ec3d19ffca92ad62ad19075f7e59712e6c71217fa125d1d3",
    "special_tokens_map.json": "b6d346be366a7d1d48332dbc9fdf3bf8960b5d879522b7799ddba59e76237ee3",
    "tokenizer_config.json": "e6f3b96db926a37d4039995fbf5ad17de158dfb8f6343d607e4dbaad18d75f5a",
    "tokenizer.json": "48cea5d44424912a6fd1ea647bf4fe50b55ab8b1e5879c3275f80e339e8fae26",
    "model_optimized.onnx": "1294ea4b6331115a353d81f96b85e8c8d7fdcc284453d5b2fab5b016230aad38",
}


def digest(path: Path) -> str:
    with path.open("rb") as source:
        return hashlib.file_digest(source, "sha256").hexdigest()


def prepare_model() -> None:
    if os.getenv("EMBEDDING_MODEL_PATH"):
        return
    directory = model_directory()
    directory.mkdir(parents=True, exist_ok=True)
    for name, expected in MODEL_FILES.items():
        target = directory / name
        if target.is_file() and digest(target) == expected:
            continue
        print(f"Downloading {name}")
        with NamedTemporaryFile(dir=directory, suffix=".download", delete=False) as file:
            temporary = Path(file.name)
            try:
                for base in ("https://huggingface.co/Qdrant/bge-small-zh-v1.5/resolve/main/", MODEL_REPO):
                    try:
                        with urlopen(base + name, timeout=60) as response:
                            shutil.copyfileobj(response, file)
                        break
                    except (OSError, URLError):
                        if base == MODEL_REPO:
                            raise
                        file.seek(0)
                        file.truncate()
                file.close()
                if digest(temporary) != expected:
                    raise ValueError(f"Unexpected model file checksum: {name}")
                temporary.replace(target)
            finally:
                file.close()
                temporary.unlink(missing_ok=True)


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
    prepare_model()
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
