"""The AI service and the routes that use it: one test per bug found in the review."""

import asyncio
import json
import time
import uuid
from concurrent.futures import ThreadPoolExecutor
from decimal import Decimal
from types import SimpleNamespace

import anthropic
import anyio
import httpx2
import pytest

from talegloss import budget
from talegloss.ai import requests
from talegloss.ai.claude import ClaudeOutputInvalid
from talegloss.ai.models import ModelRegistry, ModelRole, Usage
from talegloss.ai.schemas import Coaching, QuizQuestion, WordExplanation, WritingCheck
from talegloss.ai.sdk import AnswerClient
from talegloss.languages import get_language
from tests.conftest import CANNED, bearer
from tests.test_claude import (  # noqa: F401
    Answer,
    FakeClient,
    _PartialStream,
    _usage_rows,
    maker,
    resp,
    service,
)
from tests.test_learn import save
from tests.test_speech import finish, upload

ES = get_language("es-MX")


# ---------- what is recorded ----------


def real_client(texts):
    """The real SDK over a made-up network."""
    seen = []

    def handler(request):
        seen.append(json.loads(request.content))
        return httpx2.Response(
            200,
            json={
                "id": "m",
                "type": "message",
                "role": "assistant",
                "model": "claude-haiku-5-5",
                "content": [{"type": "text", "text": texts.pop(0)}],
                "stop_reason": "end_turn",
                "stop_sequence": None,
                "usage": {"input_tokens": 5000, "output_tokens": 500},
            },
        )

    http = anthropic.DefaultAsyncHttpxClient(transport=httpx2.MockTransport(handler))
    sdk = anthropic.AsyncAnthropic(api_key="x", max_retries=0, http_client=http)
    return AnswerClient(sdk), seen


async def ask(svc, **extra):
    return await svc.structured(
        role=ModelRole.FAST,
        purpose="t",
        system="s",
        messages=[{"role": "user", "content": "x"}],
        output_model=Answer,
        **extra,
    )


async def test_an_unreadable_answer_is_still_paid_for(settings, maker):  # noqa: F811
    client, _ = real_client(['{"text": "hol', '{"wrong": 1}'])
    with pytest.raises(ClaudeOutputInvalid) as e:
        await ask(service(settings, maker, client))
    assert "stop_reason" not in str(e.value)
    rows = await _usage_rows(maker)
    recorded = [(r.outcome, r.input_tokens, r.output_tokens) for r in rows]
    assert recorded == [("invalid", 5000, 500)] * 2
    assert all(r.cost_usd == Decimal("0.00075") for r in rows)
    assert "text" in rows[1].detail  # says which field was wrong


async def test_the_real_sdk_gets_the_schema_and_the_effort(settings, maker):  # noqa: F811
    client, seen = real_client(['{"text": "hola"}'])
    out = await ask(service(settings, maker, client), quick=True)
    assert out == Answer(text="hola")
    config = seen[0]["output_config"]
    assert config["effort"] == "low" and config["format"]["type"] == "json_schema"
    assert config["format"]["schema"]["properties"].keys() == {"text"}
    assert seen[0]["thinking"] == {"type": "disabled"} and "output_format" not in seen[0]


async def test_an_answer_cut_short_gets_more_room(settings, maker):  # noqa: F811
    client = FakeClient([resp(stop="max_tokens", parsed=None), resp()])
    await ask(service(settings, maker, client), max_tokens=500)
    assert [c["max_tokens"] for c in client.messages.calls] == [500, 1000]


async def test_a_cancelled_reply_is_recorded(settings, maker):  # noqa: F811
    class Slow(_PartialStream):
        @property
        def text_stream(self):
            async def gen():
                yield "Hola " * 100
                await anyio.sleep(5)

            return gen()

    client = FakeClient()
    client.messages.stream = lambda **kw: Slow([])
    svc = service(settings, maker, client)

    async def listen():
        async for _ in svc.stream_text(role=ModelRole.FAST, purpose="v", system="s", messages=[]):
            pass

    async with anyio.create_task_group() as tg:
        tg.start_soon(listen)
        await anyio.sleep(0.2)
        tg.cancel_scope.cancel()
    (row,) = await _usage_rows(maker)
    assert row.outcome == "interrupted"
    assert row.output_tokens == 500 // 3  # the stream only knew of 40


def test_long_prompts_cost_more_on_the_fast_model():
    def cost(**tokens):
        return ModelRegistry.cost_usd("claude-haiku-5-5", Usage(**tokens))

    assert cost(input_tokens=100_000) == Decimal("0.01")
    assert cost(input_tokens=60_000, cache_read_input_tokens=60_000) == Decimal("0.033")
    long = ModelRegistry.cost_usd("claude-opus-5-5", Usage(input_tokens=200_000))
    assert long == Decimal("0.8")


async def test_requests_in_flight_hold_their_money(settings, maker):  # noqa: F811
    user = uuid.uuid4()
    held = []

    class Watching:
        async def parse(self, **_):
            held.append(budget._running[user])
            return resp()

    svc = service(settings, maker, SimpleNamespace(messages=Watching()))
    await ask(svc, user_id=user, max_tokens=8000)
    assert held[0] >= Decimal("0.004")  # 8,000 tokens at $0.50 per million
    assert user not in budget._running


# ---------- one badly made part ----------


def test_a_bad_quiz_question_loses_its_choices_not_the_sheet():
    assert QuizQuestion(question="q", answer="a", choices=["b", "c"]).choices == []
    assert QuizQuestion(question="q", answer="a", choices=["a", "c"]).choices == ["a", "c"]


# ---------- double taps ----------


def slow(fake, seconds=0.3):
    for ns in (fake.messages, fake.beta.messages):
        quick = ns.parse

        async def parse(_quick=quick, **kwargs):
            await asyncio.sleep(seconds)
            return await _quick(**kwargs)

        ns.parse = parse


def test_two_taps_pay_once(ai_client, ai_owner, fake_claude):
    h = bearer(ai_owner)
    slow(fake_claude)
    entry = ai_client.post("/api/notebook", json={"body": "Ayer fue a la playa."}, headers=h).json()
    for path, body in (
        ("/api/translate", {"text": "Está bien guapo"}),
        ("/api/tutor/explain", {"selection": "da", "sentence": "Me da"}),
        (f"/api/notebook/{entry['id']}/check", None),
        (f"/api/notebook/{entry['id']}/study", None),
    ):
        before = len(fake_claude.calls)

        def tap(_, path=path, body=body):
            return ai_client.post(path, json=body, headers=h).status_code

        with ThreadPoolExecutor(3) as pool:
            assert set(pool.map(tap, range(3))) <= {200, 201}, path
        assert len(fake_claude.calls) == before + 1, path


def test_saving_a_word_twice_at_once(client, owner):
    h = bearer(owner)
    with ThreadPoolExecutor(6) as pool:
        ids = {r["id"] for r in pool.map(lambda _: save(client, h, "x"), range(6))}
    assert len(ids) == 1


def test_an_explanation_belongs_to_its_passage(ai_client, ai_owner, fake_claude):
    h = bearer(ai_owner)

    def explain(paragraph):
        body = {"selection": "banco", "sentence": "Fue al banco.", "paragraph": paragraph}
        return ai_client.post("/api/tutor/explain", json=body, headers=h).json()["cached"]

    assert [explain("Money."), explain("A park."), explain("Money.")] == [False, False, True]


def test_an_explanation_is_shared_in_the_household(ai_client, ai_owner, fake_claude):
    from tests.test_sessions import invite, join

    h = bearer(ai_owner)
    body = {"selection": "da", "sentence": "Me da", "language": "es-MX"}
    ai_client.post("/api/tutor/explain", json=body, headers=h)
    other = bearer(join(ai_client, invite(ai_client, h), languages=["es-MX"], levels={}).json())
    r = ai_client.post("/api/tutor/explain", json=body, headers=other)
    assert r.json()["cached"] is True
    assert sum(c.get("output_format") is WordExplanation for c in fake_claude.calls) == 1


# ---------- notebook ----------


def test_checking_unchanged_text_again_is_free(ai_client, ai_owner, fake_claude):
    h = bearer(ai_owner)
    e = ai_client.post("/api/notebook", json={"body": "Ayer fue a la playa."}, headers=h).json()
    url = f"/api/notebook/{e['id']}"
    first = ai_client.post(f"{url}/check", headers=h).json()
    assert first["cards_added"]
    again = ai_client.post(f"{url}/check", headers=h).json()
    assert (again["check"], again["cards_added"]) == (first["check"], first["cards_added"])
    assert len(fake_claude.calls) == 1
    remembered = ai_client.get("/api/memory", headers=h).json()
    assert [m["times"] for m in remembered if m["kind"] == "mistake"] == [1]
    # New text: marked again, and the earlier cards are still listed.
    ai_client.put(url, json={"body": "Ayer fue a la playa sola."}, headers=h)
    second = ai_client.post(f"{url}/check", headers=h).json()
    assert len(fake_claude.calls) == 2 and second["cards_added"] == first["cards_added"]


def test_text_changed_during_the_check_is_not_marked(ai_client, ai_owner, fake_claude):
    h = bearer(ai_owner)
    e = ai_client.post("/api/notebook", json={"body": "Ayer fue a la playa."}, headers=h).json()
    url = f"/api/notebook/{e['id']}"
    slow(fake_claude, 0.8)
    with ThreadPoolExecutor(1) as pool:
        check = pool.submit(lambda: ai_client.post(f"{url}/check", headers=h))
        time.sleep(0.3)
        ai_client.put(url, json={"body": "Otra cosa."}, headers=h)
        assert check.result().status_code == 409
    now = ai_client.get(url, headers=h).json()
    assert now["body"] == "Otra cosa." and now["check"] is None


def test_long_entries_get_a_long_answer():
    short = requests.writing_check(ES, "A2", "Hola.", [])
    long = requests.writing_check(ES, "A2", "Hola. " * 3000, [])
    assert long["stream"] and long["max_tokens"] > 36_000 > short["max_tokens"]
    assert long["output_model"] is WritingCheck


# ---------- speaking practice ----------


def assessed(client, h, **result):
    job = upload(client, h).json()["job_id"]
    finish(client, {"transcript": "x", "matched_text": True, "words": [], **result})
    r = client.get(f"/api/speech/assess/{job}", headers=h)
    assert r.status_code == 200, r.text
    return job, r.json()["result"]


def issue(confident):
    return {
        "word": "perro",
        "expected": "r",
        "heard": "x",
        "kind": "substituted",
        "confident": confident,
    }


def test_an_unclear_recording_is_not_praised(ai_client, ai_owner):
    h = bearer(ai_owner)
    _, r = assessed(ai_client, h, score=0.31, issues=[issue(False)] * 6)
    assert "too unclear" in r["coaching"]["summary"]
    _, r = assessed(ai_client, h, score=0.95, issues=[])
    assert "Clear and accurate" in r["coaching"]["summary"]
    _, r = assessed(ai_client, h, score=0.75, issues=[issue(False)])
    assert "accurate" not in r["coaching"]["summary"] and r["coaching"]["uncertain_note"]


def test_the_score_comes_without_coaching_when_ai_is_off(ai_client, ai_owner, fake_claude):
    CANNED[Coaching] = Coaching(summary="Good try.", tips=[], uncertain_note="")
    h = bearer(ai_owner)

    def budget_is(amount):
        ai_client.put("/api/me/preferences", json={"monthly_budget_usd": amount}, headers=h)

    budget_is(0)
    job, r = assessed(ai_client, h, score=0.8, issues=[issue(True)])
    assert r["score"] == 0.8 and r["coaching"] is None
    budget_is(10)
    r = ai_client.get(f"/api/speech/assess/{job}", headers=h).json()["result"]
    assert r["coaching"]["summary"] == "Good try."
    assert fake_claude.calls[-1]["thinking"] == {"type": "disabled"}
