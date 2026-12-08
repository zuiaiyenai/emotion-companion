from typing import Annotated, Literal
from pydantic import BaseModel, Field, StringConstraints

Text = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=2000)]
Memory = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=300)]


class Message(BaseModel):
    role: Literal["user", "assistant"]
    text: str = Field(min_length=1, max_length=6000)


class ChatInput(BaseModel):
    text: Text
    history: list[Message] = Field(default_factory=list, max_length=12)
    memories: list[Memory] = Field(default_factory=list, max_length=8)


class Classification(BaseModel):
    intent: Literal["chat", "listen", "advice", "clarify"]
    emotion: Literal["neutral", "happy", "sad", "angry", "anxious", "unclear"]
    risk: Literal["ordinary", "concern", "urgent"]


class Source(BaseModel):
    ref: str
    title: str
    url: str


class ChatResult(BaseModel):
    text: str = Field(min_length=1, max_length=6000)
    mode: Literal["chat", "listen", "advice", "clarify", "support"]
    sources: list[Source] = Field(default_factory=list, max_length=3)
