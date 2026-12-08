import asyncio
import os
from dataclasses import dataclass
from functools import cached_property
from pathlib import Path
from typing import Protocol
import psycopg
from psycopg.rows import dict_row

MODEL_NAME = "BAAI/bge-small-zh-v1.5"



def model_directory() -> Path:
    return Path(os.getenv("EMBEDDING_CACHE", ".cache/embeddings")) / "bge-small-zh-v1.5"


@dataclass(frozen=True)
class Card:
    id: str
    title: str
    body: str
    source_url: str
    similarity: float


class Retriever(Protocol):
    async def search(self, query: str) -> list[Card]: ...


class PgVectorRetriever:
    def __init__(self) -> None:
        self.dsn = os.environ["KNOWLEDGE_READ_DSN"]
        self.minimum = float(os.getenv("KNOWLEDGE_MIN_SIMILARITY", "0.55"))
        self.embedding_lock = asyncio.Lock()

    @cached_property
    def model(self):
        from fastembed import TextEmbedding
        return TextEmbedding(
            model_name=MODEL_NAME,
            cache_dir=os.getenv("EMBEDDING_CACHE", ".cache/embeddings"),
            specific_model_path=os.getenv("EMBEDDING_MODEL_PATH") or str(model_directory()),
            threads=2,
        )

    async def search(self, query: str) -> list[Card]:
        async with self.embedding_lock:
            vector = await asyncio.to_thread(self.query_vector, query)
        return await asyncio.to_thread(self.find_cards, vector)

    def find_cards(self, vector: str) -> list[Card]:
        with psycopg.connect(self.dsn, connect_timeout=3, row_factory=dict_row) as db:
            with db.cursor() as cursor:
                cursor.execute("SET TRANSACTION READ ONLY")
                cursor.execute("SET LOCAL statement_timeout = '3500ms'")
                cursor.execute(
                    """SELECT id, title, body, source_url, 1 - (embedding <=> %s::vector) AS similarity
                       FROM knowledge.card ORDER BY embedding <=> %s::vector, id LIMIT 3""",
                    (vector, vector),
                )
                return [Card(**row) for row in cursor.fetchall() if row["similarity"] >= self.minimum]

    def query_vector(self, query: str) -> str:
        return vector_literal(next(iter(self.model.query_embed(query))))


def vector_literal(values) -> str:
    return "[" + ",".join(str(float(component)) for component in values) + "]"
