from decimal import Decimal

import pytest

from talegloss.ai.models import ModelRegistry, ModelRole, UnknownModelPrice, Usage
from talegloss.config import Settings


def test_roles_come_from_settings():
    reg = ModelRegistry(Settings(model_fast="m-fast", model_writer="m-writer"))
    assert reg.model_for(ModelRole.FAST) == "m-fast"
    assert reg.model_for(ModelRole.WRITER) == "m-writer"


def test_cost_counts_every_token_kind():
    usage = Usage(
        input_tokens=1_000_000,
        output_tokens=1_000_000,
        cache_read_input_tokens=1_000_000,
        cache_creation_input_tokens=1_000_000,
    )
    # opus 5.5: 4 in, 20 out, 0.20 cache read, 4 * 1.25 cache write
    assert ModelRegistry.cost_usd("claude-opus-5-5", usage) == Decimal("29.20")


def test_small_request_cost():
    cost = ModelRegistry.cost_usd("claude-haiku-5-5", Usage(input_tokens=2000, output_tokens=300))
    assert cost == Decimal("0.00035")


def test_unknown_model_is_an_error_not_free():
    with pytest.raises(UnknownModelPrice):
        ModelRegistry.cost_usd("not-a-model", Usage(input_tokens=1))
