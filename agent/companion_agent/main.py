import asyncio
import json
import logging
import os
import time
import uuid
from contextlib import aclosing
from hmac import compare_digest

from fastapi import Depends, FastAPI, Header, HTTPException
from fastapi.responses import StreamingResponse
from openai import APITimeoutError

from . import followup, memory, style
from .knowledge import PgVectorRetriever
from .model import ChatCompletionModel, DeepSeekModel, MockModel, QwenModel
from .privacy import for_provider
from .schema import ChatInput, ChatResult, StylePreviewInput
from .workflow import Workflow

logger = logging.getLogger(__name__)


def create_app(workflow: Workflow | None = None) -> FastAPI:
    app = FastAPI(title="Emotion Companion Agent", docs_url=None, redoc_url=None, openapi_url=None)
    token = os.environ["AGENT_TOKEN"]
    if not token.strip():
        raise ValueError("AGENT_TOKEN must be set")
    if workflow is None:
        provider = os.getenv("AGENT_PROVIDER", "deepseek")
        providers = {"deepseek": DeepSeekModel, "qwen": QwenModel, "mock": MockModel}
        if provider not in providers:
            raise ValueError("AGENT_PROVIDER must be deepseek, qwen or mock")
        if provider != "deepseek" or os.getenv("DEEPSEEK_API_KEY", "").strip():
            retriever = PgVectorRetriever() if os.getenv("RAG_ENABLED", "false").lower() == "true" else None
            workflow = Workflow(providers[provider](), retriever)

    def require_model() -> Workflow:
        if workflow is None:
            raise HTTPException(status_code=503, detail="DeepSeek API key is not configured")
        return workflow

    @app.middleware("http")
    async def observe(request, call_next):
        try:
            trace_id = str(uuid.UUID(request.headers.get("X-Trace-Id", "")))
        except ValueError:
            trace_id = str(uuid.uuid4())
        start = time.monotonic()
        response = await call_next(request)
        response.headers["X-Trace-Id"] = trace_id
        logger.info("agent_headers trace=%s status=%s ms=%d", trace_id, response.status_code,
                    (time.monotonic() - start) * 1000)
        return response

    def authenticate(authorization: str = Header(default="")) -> None:
        if not compare_digest(authorization.encode(), ("Bearer " + token).encode()):
            raise HTTPException(status_code=401, detail="Unauthorized")

    @app.get("/internal/metrics", dependencies=[Depends(authenticate)])
    async def metrics() -> dict:
        if workflow is None:
            return {"provider": "DeepSeekUnconfigured", "counts": {}}
        metrics = {"provider": type(workflow.model).__name__, "counts": dict(workflow.metrics)}
        if isinstance(workflow.model, ChatCompletionModel):
            usage = workflow.model.usage
            metrics.update(calls=usage.calls, model_errors=usage.errors, usage=usage.usage_metadata)
        return metrics

    @app.get("/health")
    async def health() -> dict:
        return {"status": "ok"}

    @app.post("/internal/chat/preview", dependencies=[Depends(authenticate)])
    async def preview(request: ChatInput) -> ChatResult:
        active = require_model()
        try:
            async with aclosing(active.events(request)) as events:
                async for event in events:
                    if event["type"] == "done":
                        return ChatResult.model_validate(event["reply"])
        except (TimeoutError, APITimeoutError):
            raise HTTPException(status_code=504, detail="Agent timeout") from None
        except Exception as error:
            logger.warning("preview_failed type=%s", type(error).__name__)
        raise HTTPException(status_code=502, detail="Agent generation failed")

    @app.post("/internal/chat/stream", dependencies=[Depends(authenticate)])
    async def stream(request: ChatInput) -> StreamingResponse:
        active = require_model()
        async def ndjson():
            try:
                async with aclosing(active.events(request)) as events:
                    async for event in events:
                        yield json.dumps(event, ensure_ascii=False) + "\n"
            except Exception as error:
                logger.warning("stream_failed type=%s", type(error).__name__)
                code = "agent_timeout" if isinstance(error, (TimeoutError, APITimeoutError)) else "agent_failed"
                yield json.dumps({"type": "error", "code": code}) + "\n"

        return StreamingResponse(ndjson(), media_type="application/x-ndjson")

    @app.post("/internal/memory/suggestion", dependencies=[Depends(authenticate)])
    async def memory_suggestion(request: memory.SuggestionInput) -> memory.Suggestion | None:
        return memory.suggest(request.text)

    @app.post("/internal/style/analysis", dependencies=[Depends(authenticate)])
    async def analyze_style(request: style.AnalysisInput) -> style.StyleFeatures:
        active = require_model()
        if not isinstance(active.model, DeepSeekModel):
            raise HTTPException(status_code=503, detail="DeepSeek required for style analysis")
        try:
            async with asyncio.timeout(active.deadlines.nonstream):
                return await style.analyze(active.model.chat, request.model_copy(update={"text": for_provider(request.text)}))
        except (TimeoutError, APITimeoutError):
            raise HTTPException(status_code=504, detail="Agent timeout") from None
        except Exception as error:
            logger.warning("style_analysis_failed type=%s", type(error).__name__)
            raise HTTPException(status_code=502, detail="Style analysis failed") from None

    @app.post("/internal/style/preview", dependencies=[Depends(authenticate)])
    async def preview_style(request: StylePreviewInput) -> dict:
        active = require_model()
        if not isinstance(active.model, DeepSeekModel):
            raise HTTPException(status_code=503, detail="DeepSeek required for style preview")

        async def sample(variant: str) -> dict:
            companion = request.companion
            if variant in {"gentle", "bright", "steady"}:
                companion = companion.model_copy(update={"tone": variant})
            entry = ChatInput(text=request.text, companion=companion,
                              style=request.features if variant == "custom" else None)
            async with aclosing(active.events(entry)) as events:
                async for event in events:
                    if event["type"] == "done":
                        return {"variant": variant, "reply": event["reply"]}
            raise ValueError("Preview returned no final event")

        try:
            async with asyncio.TaskGroup() as group:
                tasks = [group.create_task(sample(variant))
                         for variant in ("base", "gentle", "bright", "steady", "custom")]
            return {"variants": [task.result() for task in tasks]}
        except ExceptionGroup as error:
            if error.subgroup((TimeoutError, APITimeoutError)) is not None:
                raise HTTPException(status_code=504, detail="Agent timeout") from None
            logger.warning("style_preview_failed type=%s", type(error).__name__)
            raise HTTPException(status_code=502, detail="Style preview failed") from None

    @app.post("/internal/followup/proposal", dependencies=[Depends(authenticate)])
    async def agreement_proposal(request: followup.ProposalInput) -> followup.Proposal | None:
        return followup.propose(request)

    @app.post("/internal/followup/generate", dependencies=[Depends(authenticate)])
    async def generate_followup(request: followup.GenerateInput) -> dict[str, str]:
        active = require_model()
        model = active.model
        if not isinstance(model, ChatCompletionModel):
            raise HTTPException(status_code=503, detail="Real model required for proactive follow-up")
        try:
            async with asyncio.timeout(active.deadlines.nonstream):
                return {"text": await followup.generate(model, request)}
        except (TimeoutError, APITimeoutError):
            raise HTTPException(status_code=504, detail="Agent timeout") from None
        except Exception as error:
            logger.warning("followup_model_failed type=%s", type(error).__name__)
            raise HTTPException(status_code=502, detail="Agent generation failed") from None

    return app


app = create_app()
