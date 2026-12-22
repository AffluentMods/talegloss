from decimal import Decimal
from types import SimpleNamespace

import anthropic
import httpx
import pytest
from pydantic import BaseModel
from sqlalchemy import select
from sqlalchemy.ext.asyncio import create_async_engine

from talegloss.ai.claude import (
    ClaudeNotConfigured,
    ClaudeOutputInvalid,
    ClaudeRefused,
    ClaudeService,
    ClaudeUnavailable,
)
from talegloss.ai.models import ModelRegistry, ModelRole
from talegloss.db.models import AiUsage
from talegloss.db.session import make_sessionmaker
from tests.conftest import ParsedStream


class Answer(BaseModel):
    text: str


HOLA = Answer(text="hola")


def resp(stop="end_turn", parsed=HOLA, model="claude-haiku-5-5", category=None):
    return SimpleNamespace(
        stop_reason=stop,
        parsed_output=parsed,
        model=model,
        stop_details=SimpleNamespace(category=category) if category else None,
        usage=SimpleNamespace(
            input_tokens=1000,
            output_tokens=200,
            cache_read_input_tokens=0,
            cache_creation_input_tokens=0,
        ),
    )


class FakeMessages:
    def __init__(self, replies):
        self.replies = list(replies)
        self.calls: list[dict] = []

    async def parse(self, **kwargs):
        self.calls.append(kwargs)
        reply = self.replies.pop(0)
        if isinstance(reply, Exception):
            raise reply
        return reply

    def stream(self, **kwargs):
        self.calls.append({**kwargs, "streamed": True})
        return ParsedStream(lambda **_: _pop(self.replies), kwargs)


async def _pop(replies):
    return replies.pop(0)


class FakeClient:
    def __init__(self, replies=(), beta_replies=()):
        self.messages = FakeMessages(replies)
        self.beta = SimpleNamespace(messages=FakeMessages(beta_replies))


@pytest.fixture
async def maker(settings):
    engine = create_async_engine(settings.database_url)
    yield make_sessionmaker(engine)
    await engine.dispose()


async def _usage_rows(maker):
    async with maker() as s:
        return list(await s.scalars(select(AiUsage).order_by(AiUsage.created_at)))


def service(settings, maker, client):
    return ClaudeService(settings, ModelRegistry(settings), maker, client=client)


async def test_fast_role_uses_plain_parse_and_records_cost(settings, maker):
    client = FakeClient([resp()])
    out = await service(settings, maker, client).structured(
        role=ModelRole.FAST,
        purpose="translate",
        system="s",
        messages=[{"role": "user", "content": "hi"}],
        output_model=Answer,
    )
    assert out.text == "hola"
    call = client.messages.calls[0]
    assert call["model"] == "claude-haiku-5-5"
    assert call["output_format"] is Answer
    assert call["system"][0]["cache_control"] == {"type": "ephemeral"}
    (row,) = await _usage_rows(maker)
    assert (row.outcome, row.purpose, row.input_tokens) == ("ok", "translate", 1000)
    assert row.stop_reason == "end_turn"
    assert row.cost_usd == Decimal("0.0002")  # 1000*0.10/1M + 200*0.50/1M


async def test_standard_role_uses_server_side_fallback(settings, maker):
    client = FakeClient(beta_replies=[resp(model="claude-sonnet-5-5")])
    await service(settings, maker, client).structured(
        role=ModelRole.STANDARD,
        purpose="tutor",
        system="s",
        messages=[{"role": "user", "content": "hi"}],
        output_model=Answer,
    )
    call = client.beta.messages.calls[0]
    assert call["fallbacks"] == "default"
    assert call["betas"] == ["server-side-fallback-2026-07-01"]


async def test_long_answers_stream_with_the_same_fallback(settings, maker):
    client = FakeClient(beta_replies=[resp(model="claude-opus-5-5")])
    out = await service(settings, maker, client).structured(
        role=ModelRole.WRITER,
        purpose="book.chapter",
        system="s",
        messages=[{"role": "user", "content": "hi"}],
        output_model=Answer,
        max_tokens=64000,
        stream=True,
    )
    assert out is not None
    call = client.beta.messages.calls[0]
    assert call["streamed"] and call["max_tokens"] == 64000
    assert call["fallbacks"] == "default"
    row = (await _usage_rows(maker))[-1]
    assert (row.purpose, row.outcome) == ("book.chapter", "ok")


async def test_refusal_is_recorded_and_raised(settings, maker):
    client = FakeClient([resp(stop="refusal", parsed=None, category="cyber")])
    with pytest.raises(ClaudeRefused) as e:
        await service(settings, maker, client).structured(
            role=ModelRole.FAST,
            purpose="translate",
            system="s",
            messages=[{"role": "user", "content": "x"}],
            output_model=Answer,
        )
    assert e.value.category == "cyber"
    (row,) = await _usage_rows(maker)
    assert row.outcome == "refused"


async def test_truncated_output_retries_once_then_succeeds(settings, maker):
    client = FakeClient([resp(stop="max_tokens", parsed=None), resp()])
    out = await service(settings, maker, client).structured(
        role=ModelRole.FAST,
        purpose="translate",
        system="s",
        messages=[{"role": "user", "content": "x"}],
        output_model=Answer,
    )
    assert out.text == "hola"
    assert [r.outcome for r in await _usage_rows(maker)] == ["invalid", "ok"]


async def test_budget_guard_can_stop_a_structured_retry(settings, maker):
    client = FakeClient([resp(stop="max_tokens", parsed=None), resp()])

    async def budget_exhausted():
        raise RuntimeError("budget exhausted")

    with pytest.raises(RuntimeError, match="budget exhausted"):
        await service(settings, maker, client).structured(
            role=ModelRole.FAST,
            purpose="book.gloss",
            system="s",
            messages=[{"role": "user", "content": "x"}],
            output_model=Answer,
            before_retry=budget_exhausted,
        )
    assert [row.outcome for row in await _usage_rows(maker)] == ["invalid"]


async def test_gives_up_after_two_invalid_answers(settings, maker):
    client = FakeClient([resp(parsed=None), resp(parsed=None)])
    with pytest.raises(ClaudeOutputInvalid):
        await service(settings, maker, client).structured(
            role=ModelRole.FAST,
            purpose="translate",
            system="s",
            messages=[{"role": "user", "content": "x"}],
            output_model=Answer,
        )


async def test_not_configured_without_key(settings, maker):
    svc = ClaudeService(settings, ModelRegistry(settings), maker)
    assert not svc.configured
    with pytest.raises(ClaudeNotConfigured):
        await svc.structured(
            role=ModelRole.FAST, purpose="x", system="s", messages=[], output_model=Answer
        )


class _PartialStream:
    """Stands in for the SDK's message stream: yields text, keeps a usage snapshot."""

    def __init__(self, pieces):
        self.pieces = pieces
        self.current_message_snapshot = SimpleNamespace(
            model="claude-sonnet-5-5",
            stop_reason=None,
            usage=SimpleNamespace(
                input_tokens=1200,
                output_tokens=40,
                cache_read_input_tokens=0,
                cache_creation_input_tokens=0,
            ),
        )

    async def __aenter__(self):
        return self

    async def __aexit__(self, *exc):
        return False

    @property
    def text_stream(self):
        async def gen():
            for p in self.pieces:
                yield p

        return gen()

    async def get_final_message(self):
        raise AssertionError("not reached when the listener stops early")


async def test_interrupted_stream_still_records_usage(settings, maker):
    client = FakeClient()
    client.messages.stream = lambda **kw: _PartialStream(["Hola, ", "¿qué ", "tal?"])
    svc = service(settings, maker, client)
    gen = svc.stream_text(role=ModelRole.STANDARD, purpose="voice.reply", system="s", messages=[])
    assert await gen.__anext__() == "Hola, "
    await gen.aclose()  # the learner barged in

    rows = await _usage_rows(maker)
    assert len(rows) == 1
    assert rows[0].outcome == "interrupted"
    assert rows[0].output_tokens == 40 and rows[0].input_tokens == 1200
    assert rows[0].cost_usd > 0


def _api_error(status, **headers):
    r = httpx.Response(status, headers=headers, request=httpx.Request("POST", "https://x.test"))
    return anthropic.APIStatusError("busy", response=r, body=None)


@pytest.fixture
def waits(monkeypatch):
    slept = []

    async def sleep(seconds):
        slept.append(seconds)

    monkeypatch.setattr("talegloss.ai.claude.asyncio.sleep", sleep)
    return slept


async def _ask(settings, maker, client):
    return await service(settings, maker, client).structured(
        role=ModelRole.FAST, purpose="t", system="s", messages=[], output_model=Answer
    )


async def test_a_busy_service_is_tried_again(settings, maker, waits):
    client = FakeClient([_api_error(529), _api_error(429, **{"retry-after": "3"}), resp()])
    assert (await _ask(settings, maker, client)).text == "hola"
    assert waits == [1.0, 4.0]
    # Only the answer that arrived was paid for, so only that one is on the books.
    assert [r.outcome for r in await _usage_rows(maker)] == ["ok"]


@pytest.mark.parametrize(
    "error",
    [
        _api_error(400),
        _api_error(429, **{"retry-after": "600"}),
        anthropic.APITimeoutError(request=httpx.Request("POST", "https://x.test")),
    ],
)
async def test_errors_that_waiting_will_not_fix_are_reported_at_once(settings, maker, waits, error):
    client = FakeClient([error, resp()])
    with pytest.raises(ClaudeUnavailable):
        await _ask(settings, maker, client)
    assert waits == [] and len(client.messages.calls) == 1


async def test_a_reply_starts_over_only_before_its_first_words(settings, maker, waits):
    class Broken(_PartialStream):
        @property
        def text_stream(self):
            async def gen():
                for p in self.pieces:
                    yield p
                raise _api_error(529)

            return gen()

    class Whole(_PartialStream):
        async def get_final_message(self):
            return resp(model="claude-sonnet-5-5")

    async def reply(*streams):
        client, queue = FakeClient(), list(streams)
        client.messages.stream = lambda **kw: queue.pop(0)
        svc = service(settings, maker, client)
        return [
            t
            async for t in svc.stream_text(
                role=ModelRole.STANDARD, purpose="v", system="s", messages=[]
            )
        ]

    assert await reply(Broken([]), Whole(["Hola."])) == ["Hola."]
    with pytest.raises(ClaudeUnavailable):
        await reply(Broken(["Ho"]), Whole(["Hola."]))
