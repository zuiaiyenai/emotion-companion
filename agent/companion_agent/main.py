import asyncio
import json
import logging
import os
from hmac import compare_digest

from fastapi import Depends, FastAPI, Header, HTTPException
from fastapi.responses import StreamingResponse

from .knowledge import PgVectorRetriever
from .model import MockModel, QwenModel
from .schema import ChatInput, ChatResult
from .workflow import Workflow

logger = logging.getLogger(__name__)


def create_app(workflow: Workflow | None = None) -> FastAPI:
    app = FastAPI(title="Emotion Companion Agent", docs_url=None, redoc_url=None, openapi_url=None)
    token = os.environ["AGENT_TOKEN"]
    if not token.strip():
        raise ValueError("AGENT_TOKEN must be set")
    if workflow is None:
        provider = os.getenv("AGENT_PROVIDER", "mock")
        if provider not in {"mock", "qwen"}:
            raise ValueError("AGENT_PROVIDER must be mock or qwen")
        retriever = PgVectorRetriever() if os.getenv("RAG_ENABLED", "false").lower() == "true" else None
        workflow = Workflow(QwenModel() if provider == "qwen" else MockModel(), retriever)

    def authenticate(authorization: str = Header(default="")) -> None:
        if not compare_digest(authorization.encode(), ("Bearer " + token).encode()):
            raise HTTPException(status_code=401, detail="Unauthorized")

    @app.get("/health")
    async def health() -> dict:
        return {"status": "ok"}

    @app.post("/internal/chat/preview", dependencies=[Depends(authenticate)])
    async def preview(request: ChatInput) -> ChatResult:
        try:
            async with asyncio.timeout(18):
                async for event in workflow.events(request):
                    if event["type"] == "done":
                        return ChatResult.model_validate(event["reply"])
        except TimeoutError:
            raise HTTPException(status_code=504, detail="Agent timeout") from None
        except Exception as error:
            logger.warning("preview_failed type=%s", type(error).__name__)
        raise HTTPException(status_code=502, detail="Agent generation failed")

    @app.post("/internal/chat/stream", dependencies=[Depends(authenticate)])
    async def stream(request: ChatInput) -> StreamingResponse:
        async def ndjson():
            try:
                async with asyncio.timeout(45):
                    async for event in workflow.events(request):
                        yield json.dumps(event, ensure_ascii=False) + "\n"
            except Exception as error:
                logger.warning("stream_failed type=%s", type(error).__name__)
                code = "agent_timeout" if isinstance(error, TimeoutError) else "agent_failed"
                yield json.dumps({"type": "error", "code": code}) + "\n"

        return StreamingResponse(ndjson(), media_type="application/x-ndjson")

    return app


app = create_app()
