"""Local demo only. Run from agent/ with AGENT_PROVIDER=mock and --app-dir ../scripts."""
import os

if os.getenv("AGENT_PROVIDER") != "mock":
    raise RuntimeError("The offline demonstration requires AGENT_PROVIDER=mock")

from companion_agent.followup import Selection
from companion_agent.main import create_app
from companion_agent.model import ChatCompletionModel, ModelUsage, MockModel as ChatMock
from companion_agent.workflow import Workflow


class OfflineSelector:
    """Only implement the follow-up selector. Fail on any other schema."""

    def with_structured_output(self, schema, *, method):
        if schema is not Selection or method != "json_mode":
            raise ValueError("Unsupported offline operation")
        return self

    async def ainvoke(self, messages):
        return Selection(anchor="", focus="progress")


class MockModel(ChatMock, ChatCompletionModel):
    """Keep the UI's mock label and built-in mock chat. Never create an SDK client."""

    def __init__(self):
        self.usage = ModelUsage()
        self.chat = OfflineSelector()


app = create_app(Workflow(MockModel(), None))
