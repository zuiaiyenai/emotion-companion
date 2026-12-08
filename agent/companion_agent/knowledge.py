import asyncio
import os
import json
from dataclasses import dataclass
from functools import cached_property
from pathlib import Path
from typing import Protocol
import psycopg
from psycopg.rows import dict_row

# Descriptions of requests that a self-care card cannot answer. These are scored
# as competing passages with the same encoder as the cards, never matched as words.
OTHER_TASKS = (
    "软件、手机或设备的设置、数据导出与技术操作说明",
    "商品选购、尺寸参数、机械维修、测量和材料规格",
    "查询办事地点、时间、票价、手续及交通信息",
    "学习学科知识、编写文章、数学计算、图片制作和翻译",
    "烹饪、动植物养护或日常物品的使用方法",
    "需要医生给出具体的疾病诊断、药物剂量或治疗方案",
    "分享日常见闻或表达感受，想有人听自己说说话",
)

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
        self.minimum = float(os.getenv("KNOWLEDGE_MIN_SIMILARITY", "0.56"))
        self.margin = float(os.getenv("KNOWLEDGE_SCOPE_MARGIN", "-0.05"))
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

    @cached_property
    def scope_embeddings(self):
        path = Path(__file__).resolve().parent.parent / "knowledge" / "applicability.json"
        uses = json.loads(path.read_text(encoding="utf-8"))
        vectors = list(self.model.passage_embed([*OTHER_TASKS, *uses.values()]))
        return vectors[:len(OTHER_TASKS)], dict(zip(uses, vectors[len(OTHER_TASKS):], strict=True))

    def encode(self, query: str) -> tuple[str, float, dict[str, float]]:
        embedding = next(iter(self.model.query_embed(query)))
        outside, uses = self.scope_embeddings
        other = max(float(embedding @ prototype) for prototype in outside)
        applicability = {card: float(embedding @ prototype) for card, prototype in uses.items()}
        return vector_literal(embedding), other, applicability

    async def candidates(self, query: str) -> tuple[list[Card], float]:
        async with self.embedding_lock:
            vector, other, applicability = await asyncio.to_thread(self.encode, query)
        return await asyncio.to_thread(self.find_cards, vector, applicability), other

    async def search(self, query: str) -> list[Card]:
        cards, other = await self.candidates(query)
        if not cards or cards[0].similarity < other + self.margin:
            return []
        return [card for card in cards if card.similarity >= self.minimum]

    def find_cards(self, vector: str, applicability: dict[str, float] | None = None) -> list[Card]:
        with psycopg.connect(self.dsn, connect_timeout=3, row_factory=dict_row) as db:
            with db.cursor() as cursor:
                cursor.execute("SET TRANSACTION READ ONLY")
                cursor.execute("SET LOCAL statement_timeout = '3500ms'")
                if applicability is None:
                    # Original body-only ranking for the paired V1.0 benchmark.
                    cursor.execute(
                        """SELECT id, title, body, source_url, 1 - (embedding <=> %s::vector) AS similarity
                           FROM knowledge.card ORDER BY embedding <=> %s::vector, id LIMIT 3""",
                        (vector, vector),
                    )
                else:
                    cursor.execute(
                        """WITH scores AS (
                               SELECT id, title, body, source_url, 1 - (embedding <=> %s::vector) AS content,
                                      (%s::jsonb ->> id)::float8 AS applicability FROM knowledge.card
                           )
                           SELECT id, title, body, source_url,
                                  greatest(content, (content + applicability) / 2) AS similarity
                           FROM scores ORDER BY similarity DESC, id LIMIT 3""",
                        (vector, json.dumps(applicability)),
                    )
                return [Card(**row) for row in cursor.fetchall()]

def vector_literal(values) -> str:
    return "[" + ",".join(str(float(component)) for component in values) + "]"
