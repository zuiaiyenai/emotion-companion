from typing import Annotated, Literal
from pydantic import BaseModel, Field, StringConstraints

from .style import StyleFeatures

Text = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=2000)]
Memory = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=300)]


class Message(BaseModel):
    role: Literal["user", "assistant"]
    text: str = Field(min_length=1, max_length=6000)


class CompanionProfile(BaseModel):
    name: str = Field(min_length=1, max_length=16)
    tone: Literal["gentle", "bright", "steady"]
    support: Literal["listen", "untangle", "small_step"]


Category = Literal["interest", "preference", "goal", "other"]


class MemoryCandidate(BaseModel):
    id: str = Field(min_length=1, max_length=36)
    text: Memory
    category: Category


class ChatInput(BaseModel):
    companion: CompanionProfile | None = None
    text: Text
    history: list[Message] = Field(default_factory=list, max_length=12)
    memories: list[Memory] = Field(default_factory=list, max_length=8)
    memoryCandidates: list[MemoryCandidate] = Field(default_factory=list, max_length=100)
    recentMemoryId: str | None = None
    style: StyleFeatures | None = None


class StylePreviewInput(BaseModel):
    text: Text
    features: StyleFeatures
    companion: CompanionProfile


class Classification(BaseModel):
    intent: Literal["chat", "listen", "advice", "clarify"]
    emotion: Literal["neutral", "happy", "sad", "angry", "anxious", "unclear"]
    risk: Literal["ordinary", "concern", "urgent"]


class SemanticAssessment(Classification):
    scope: Literal["self_care", "everyday", "outside", "medical", "none"]
    use_history: bool
    need: str = Field(max_length=96)


class Source(BaseModel):
    ref: str
    title: str
    url: str


class ChatResult(BaseModel):
    text: str = Field(min_length=1, max_length=6000)
    mode: Literal["chat", "listen", "advice", "clarify", "support"]
    sources: list[Source] = Field(default_factory=list, max_length=3)
    memoryId: str | None = None
    memoryMentioned: bool = False
