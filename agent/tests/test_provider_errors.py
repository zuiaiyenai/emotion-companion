import asyncio
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import pytest

from companion_agent.model import QwenModel
from companion_agent.schema import ChatInput
from companion_agent.workflow import CONCERN_REPLY, Workflow


@pytest.mark.parametrize(("status", "attempts"), [(401, 1), (429, 2), (503, 2)])
def test_provider_errors_are_bounded_and_cannot_enter_ordinary_generation(monkeypatch, status, attempts):
    calls = []
    class Provider(BaseHTTPRequestHandler):
        def do_POST(self):
            calls.append(self.path)
            self.rfile.read(int(self.headers["Content-Length"]))
            payload = b'{"error":{"message":"synthetic provider failure"}}'
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(payload)))
            self.send_header("retry-after-ms", "10")
            self.end_headers()
            self.wfile.write(payload)

        def log_message(self, *args):
            pass

    with ThreadingHTTPServer(("127.0.0.1", 0), Provider) as server:
        monkeypatch.setenv("DASHSCOPE_API_KEY", "synthetic-local-only")
        monkeypatch.setenv("QWEN_BASE_URL", f"http://127.0.0.1:{server.server_port}/v1")
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            workflow = Workflow(QwenModel(), None)
            async def collect():
                return [event async for event in workflow.events(ChatInput(text="有点紧张"))]
            result = asyncio.run(collect())
            assert result[-1]["reply"]["text"] == CONCERN_REPLY
            assert result[-1]["reply"]["mode"] == "support"
            assert workflow.metrics["classify_failures"] == 1
            assert calls == ["/v1/chat/completions"] * attempts
        finally:
            server.shutdown()
            thread.join()
