from types import SimpleNamespace
from unittest.mock import AsyncMock
import asyncio

import pytest

from companion_agent.model import QwenModel
from companion_agent.schema import ChatInput, Classification


@pytest.mark.parametrize(("choice", "expected"), [("S2", "第二条正文 [S2]"), ("S8", None), ("NONE", None)])
def test_grounding_only_renders_selected_public_card(choice, expected):
    provider = object.__new__(QwenModel)
    provider.chat = AsyncMock()
    provider.chat.ainvoke.return_value = SimpleNamespace(text=choice)
    async def run():
        return "".join([part async for part in provider.generate(
            ChatInput(text="最近太忙了，怎么安排事情？"),
            Classification(intent="advice", emotion="neutral", risk="ordinary"),
            ["S1\n第一张\n第一条正文", "S2\n第二张\n第二条正文"],
        )])
    text = asyncio.run(run())
    if expected:
        assert expected in text and "第一条正文" not in text
    else:
        assert "[S" not in text and "正文" not in text
