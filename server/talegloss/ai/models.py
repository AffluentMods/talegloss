"""Model registry: maps a task role to a Claude model and prices its usage.

Code asks for a role (fast, standard, writer). Which model serves the role comes from
settings, so swapping models never means editing call sites.
"""

from dataclasses import dataclass
from decimal import Decimal
from enum import StrEnum

from talegloss.config import Settings


class ModelRole(StrEnum):
    FAST = "fast"  # word lookup, quick translation, glossing, extraction
    STANDARD = "standard"  # tutor chat, explanations, corrections, image prompts
    WRITER = "writer"  # outlines, character bibles, chapter prose, continuity


@dataclass(frozen=True)
class ModelPrice:
    """US dollars per million tokens."""

    input: Decimal
    output: Decimal
    cache_read: Decimal
    cache_write: Decimal
    # Some models charge everything at a higher rate once the prompt passes LONG_PROMPT tokens.
    long_factor: Decimal = Decimal(1)


LONG_PROMPT = 100_000


def _price(
    input_: str, output: str, cache_read: str | None = None, long_factor: str = "1"
) -> ModelPrice:
    inp = Decimal(input_)
    return ModelPrice(
        input=inp,
        output=Decimal(output),
        cache_read=Decimal(cache_read) if cache_read else inp / 10,
        cache_write=inp * Decimal("1.25"),
        long_factor=Decimal(long_factor),
    )


# Published first-party prices as of 2026-11. Update here when Anthropic changes them.
PRICES: dict[str, ModelPrice] = {
    "claude-haiku-5-5": _price("0.10", "0.50", long_factor="5"),
    "claude-sonnet-5-5": _price("2", "10", "0.10"),
    "claude-opus-5-5": _price("4", "20", "0.20"),
    "claude-fable-5-2": _price("8", "40", "0.20"),
    # Not chosen here, but a declined request may be answered by one of these instead.
    "claude-opus-5": _price("5", "25"),
    "claude-opus-4-8": _price("5", "25"),
    "claude-sonnet-5": _price("2", "10"),
}


@dataclass(frozen=True)
class Usage:
    input_tokens: int = 0
    output_tokens: int = 0
    cache_read_input_tokens: int = 0
    cache_creation_input_tokens: int = 0


class UnknownModelPrice(KeyError):
    pass


class ModelRegistry:
    def __init__(self, settings: Settings) -> None:
        self._models = {
            ModelRole.FAST: settings.model_fast,
            ModelRole.STANDARD: settings.model_standard,
            ModelRole.WRITER: settings.model_writer,
        }

    def model_for(self, role: ModelRole) -> str:
        return self._models[role]

    def as_dict(self) -> dict[str, str]:
        return {role.value: model for role, model in self._models.items()}

    @staticmethod
    def cost_usd(model: str, usage: Usage) -> Decimal:
        try:
            p = PRICES[model]
        except KeyError as e:
            raise UnknownModelPrice(model) from e
        prompt = (
            usage.input_tokens + usage.cache_read_input_tokens + usage.cache_creation_input_tokens
        )
        factor = p.long_factor if prompt > LONG_PROMPT else Decimal(1)
        million = Decimal(1_000_000)
        return (
            factor
            * (
                usage.input_tokens * p.input
                + usage.output_tokens * p.output
                + usage.cache_read_input_tokens * p.cache_read
                + usage.cache_creation_input_tokens * p.cache_write
            )
            / million
        )
