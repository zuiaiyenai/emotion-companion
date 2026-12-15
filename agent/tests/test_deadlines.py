import asyncio
import json
from contextlib import aclosing, asynccontextmanager
from time import monotonic

import pytest

from companion_agent.deadlines import Deadlines, http_timeouts
from companion_agent.model import ChatCompletionModel, DeepSeekModel
from companion_agent.schema import ChatInput
from companion_agent.workflow import Workflow


class LocalDeepSeek(DeepSeekModel):
    def __init__(self, base_url):
        ChatCompletionModel.__init__(self, model="deepseek-flash", base_url=base_url,
                                     api_key="offline-fixture", timeout=http_timeouts(), max_retries=0)


@asynccontextmanager
async def local_provider(*, classify_delay=0, first_delay=0, tail_delay=0, reason="stop"):
    calls = []
    clients = set()
    late = asyncio.Event()

    async def respond(reader, writer):
        task = asyncio.current_task()
        clients.add(task)
        try:
            headers = (await reader.readuntil(b"\r\n\r\n")).decode("ascii")
            length = next(int(line.split(":", 1)[1]) for line in headers.splitlines()
                          if line.lower().startswith("content-length:"))
            body = json.loads(await reader.readexactly(length))
            calls.append(body)
            envelope = {"id": "offline", "model": "deepseek-flash", "created": 1}
            if not body.get("stream"):
                delay = classify_delay if len(calls) == 1 else 0
                await asyncio.sleep(delay)
                result = {"intent":"chat","risk":"ordinary","emotion":"neutral",
                          "scope":"everyday","use_history":False,"need":"普通聊天"}
                data = json.dumps({**envelope, "object":"chat.completion",
                                   "choices":[{"index":0, "finish_reason":"stop",
                                               "message":{"role":"assistant","content":json.dumps(result)}}]}).encode()
                late.set()
                writer.write(b"HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n"
                             + f"Content-Length: {len(data)}\r\nConnection: close\r\n\r\n".encode() + data)
            else:
                writer.write(b"HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nConnection: close\r\n\r\n")
                await writer.drain()
                await asyncio.sleep(first_delay)
                data = {**envelope,"object":"chat.completion.chunk",
                        "choices":[{"index":0,"delta":{"role":"assistant","content":"我听到了。"},"finish_reason":None}]}
                writer.write(b"data: " + json.dumps(data).encode() + b"\n\n")
                await writer.drain()
                await asyncio.sleep(tail_delay)
                if reason is None:
                    return
                data["choices"] = [{"index": 0,"delta":{},"finish_reason":reason}]
                data["usage"] = {"prompt_tokens":20,"completion_tokens":6,"total_tokens":26}
                writer.write(b"data: " + json.dumps(data).encode() + b"\n\ndata: [DONE]\n\n")
            await writer.drain()
        except (OSError, asyncio.IncompleteReadError):
            pass
        finally:
            writer.close()
            clients.discard(task)

    server = await asyncio.start_server(respond, "127.0.0.1", 0)
    port = server.sockets[0].getsockname()[1]
    try:
        async with server:
            yield f"http://127.0.0.1:{port}", calls, late
    finally:
        pending = tuple(clients)
        for task in pending:
            task.cancel()
        await asyncio.gather(*pending, return_exceptions=True)


async def events(workflow):
    return [event async for event in workflow.events(ChatInput(text="今天去了一家小书店。"))]


def test_real_local_http_classification_slower_than_original_eight_seconds():
    async def exercise():
        async with local_provider(classify_delay=8.15) as (url, calls, _):
            start = monotonic()
            result = await events(Workflow(LocalDeepSeek(url), None))
            assert monotonic() - start > 8
            assert result[-1]["reply"]["text"] == "我听到了。"
            assert len(calls) == 2 and calls[0]["stream"] is False and calls[1]["stream"] is True

    asyncio.run(exercise())


def test_late_local_provider_response_is_not_retried_or_delivered():
    async def exercise():
        async with local_provider(classify_delay=0.40) as (url, calls, late):
            workflow = Workflow(LocalDeepSeek(url), None, Deadlines(classification=0.20))
            with pytest.raises(TimeoutError):
                await events(workflow)
            await asyncio.wait_for(late.wait(), timeout=3)
            assert len(calls) == 1
            result = await events(workflow)
            assert result[-1]["type"] == "done"
            assert len(calls) == 3

    asyncio.run(exercise())


@pytest.mark.parametrize(("delays","limits"), [
    ({"first_delay":0.45}, Deadlines(first_chunk=0.20)),
    ({"tail_delay":0.45}, Deadlines(generation=0.20, first_chunk=0.15)),
    ({"classify_delay":0.20,"first_delay":0.3}, Deadlines(workflow=0.4)),
])
def test_independent_first_chunk_generation_and_workflow_deadlines(delays, limits):
    async def exercise():
        async with local_provider(**delays) as (url, calls, _):
            with pytest.raises(TimeoutError):
                await events(Workflow(LocalDeepSeek(url), None, limits))
            assert len(calls) == 2

    asyncio.run(exercise())


def test_explicit_provider_abort_is_not_reported_as_a_successful_reply():
    async def exercise():
        async with local_provider(reason="aborted") as (url, calls, _):
            with pytest.raises(ValueError, match="Provider terminated"):
                await events(Workflow(LocalDeepSeek(url), None))
            assert len(calls) == 2

    asyncio.run(exercise())


def test_deadlines_load_configuration_and_reject_outer_mismatch(monkeypatch):
    monkeypatch.setenv("AGENT_TIMEOUT_CLASSIFICATION", "19")
    monkeypatch.setenv("AGENT_TIMEOUT_HTTP_POOL", "1.5")
    assert Deadlines.from_env().classification == 19
    assert http_timeouts()[3] == 1.5
    monkeypatch.setenv("AGENT_TIMEOUT_WORKFLOW", "59")
    with pytest.raises(ValueError, match="Java"):
        Deadlines.from_env()


def test_stream_without_terminal_reason_never_exposes_partial_text():
    async def exercise():
        async with local_provider(reason=None) as (url, calls, _):
            delivered = []
            async with aclosing(Workflow(LocalDeepSeek(url), None).events(
                    ChatInput(text="今天去了一家小书店。"))) as stream:
                with pytest.raises(ValueError, match="ended before"):
                    async for event in stream:
                        delivered.append(event)
            assert delivered == []
            assert len(calls) == 2

    asyncio.run(exercise())
