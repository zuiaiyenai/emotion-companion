"""Independent limits for an Agent chat and its HTTP transport."""
import math
import os
from dataclasses import dataclass, fields


def _seconds(name: str, default: float) -> float:
    value = float(os.getenv("AGENT_TIMEOUT_" + name.upper(), str(default)))
    if not math.isfinite(value) or value <= 0:
        raise ValueError(f"AGENT_TIMEOUT_{name.upper()} must be positive and finite")
    return value


@dataclass(frozen=True)
class Deadlines:
    classification: float = 21
    first_chunk: float = 20
    generation: float = 26
    workflow: float = 54
    nonstream: float = 18

    @classmethod
    def from_env(cls) -> "Deadlines":
        values = cls(**{field.name: _seconds(field.name, field.default) for field in fields(cls)})
        if values.first_chunk > values.generation or max(values.classification, values.generation) > values.workflow:
            raise ValueError("Agent phase deadlines must fit within their parent deadline")
        if values.workflow > 55 or values.nonstream > 20:
            raise ValueError("Agent workflow and nonstream timeouts must fit the Java and proxy deadlines")
        return values


def http_timeouts() -> tuple[float, float, float, float]:
    return (_seconds("http_connect", 3), _seconds("http_read", 15),
            _seconds("http_write", 3), _seconds("http_pool", 2))
