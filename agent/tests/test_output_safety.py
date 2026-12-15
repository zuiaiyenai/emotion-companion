import asyncio

import pytest

from companion_agent.model import MockModel
from companion_agent.schema import ChatInput
from companion_agent.workflow import Workflow


def events(model):
    async def collect():
        return [event async for event in Workflow(model, None).events(ChatInput(text="怎么办？"))]
    return asyncio.run(collect())


@pytest.mark.parametrize("answer", ["试试这个 [S99]", "参见 https://example.invalid", "www.example.invalid", ""])
def test_unvalidated_output_never_reaches_transport(answer):
    class BadReply(MockModel):
        async def generate(self, *args):
            yield answer

    result = events(BadReply())
    assert [event["type"] for event in result] == ["delta", "done"]
    assert result[0]["text"] == result[1]["reply"]["text"]
    assert result[0]["text"] != answer
    assert result[1]["reply"]["sources"] == []


def test_failed_classifier_uses_fixed_support_without_generator():
    class BrokenClassifier(MockModel):
        async def classify(self, request):
            raise TimeoutError()

        async def generate(self, *args):
            raise AssertionError("ordinary generator must not run")
            yield

    assert events(BrokenClassifier())[-1]["reply"]["mode"] == "support"
