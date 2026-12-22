"""Shared fixtures.

Tests run on SQLite. Set TALEGLOSS_TEST_DATABASE_URL to an empty Postgres database (for example
postgresql+asyncpg://user:password@127.0.0.1:5432/tests) to run them all there instead: that is
what the server uses, and it is stricter about text, lengths and locks. Every test empties it.
"""

import asyncio
import os
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import pytest
import sqlalchemy.ext.asyncio as sa_asyncio
from fastapi.testclient import TestClient
from sqlalchemy import event, text
from sqlalchemy.engine import Engine
from sqlalchemy.pool import NullPool

POSTGRES_URL = os.environ.get("TALEGLOSS_TEST_DATABASE_URL", "")

if POSTGRES_URL:
    _create_async_engine = sa_asyncio.create_async_engine

    def create_async_engine(url, **kwargs):
        """Without a pool: tests use one engine from several event loops, and an asyncpg
        connection belongs to the loop that opened it."""
        kwargs.pop("pool_pre_ping", None)
        return _create_async_engine(url, poolclass=NullPool, **kwargs)

    # Before anything imports it by name.
    sa_asyncio.create_async_engine = create_async_engine
else:
    create_async_engine = sa_asyncio.create_async_engine


@event.listens_for(Engine, "connect")
def _sqlite_foreign_keys(connection, _record) -> None:
    """SQLite ignores foreign keys unless asked; Postgres never does."""
    if "sqlite" in type(connection).__module__ or "aiosqlite" in repr(type(connection)):
        cursor = connection.cursor()
        cursor.execute("PRAGMA foreign_keys=ON")
        cursor.close()


from talegloss.config import Settings  # noqa: E402
from talegloss.db import models  # noqa: E402, F401
from talegloss.db.session import Base  # noqa: E402
from talegloss.main import create_app  # noqa: E402

SETUP_CODE = "abcd-1234-ef56"


def make_settings(tmp_path: Path, **overrides) -> Settings:
    db = tmp_path / "test.db"
    values = {
        "database_url": POSTGRES_URL or f"sqlite+aiosqlite:///{db.as_posix()}",
        "storage_root": tmp_path / "data",
        "anthropic_api_key": None,
        "setup_code": SETUP_CODE,
    }
    values.update(overrides)
    return Settings(**values)


def _create_tables(url: str) -> None:
    async def go() -> None:
        engine = create_async_engine(url)
        async with engine.begin() as conn:
            await conn.run_sync(Base.metadata.create_all)
            if POSTGRES_URL:
                tables = ", ".join(t.name for t in Base.metadata.sorted_tables)
                await conn.execute(text(f"TRUNCATE {tables} CASCADE"))
        await engine.dispose()

    asyncio.run(go())


def run_statement(settings: Settings, statement):
    """Runs one statement straight on the test database; returns its rows, if it has any."""

    async def go():
        engine = create_async_engine(settings.database_url)
        try:
            async with engine.begin() as conn:
                out = await conn.execute(statement)
                return out.all() if out.returns_rows else None
        finally:
            await engine.dispose()

    # On its own thread, so it works while a test client's event loop is running.
    with ThreadPoolExecutor(1) as pool:
        return pool.submit(lambda: asyncio.run(go())).result()


@pytest.fixture
def settings(tmp_path) -> Settings:
    s = make_settings(tmp_path)
    _create_tables(s.database_url)
    return s


@pytest.fixture
def client(settings):
    with TestClient(create_app(settings)) as c:
        yield c


OWNER = {
    "username": "owner",
    "password": "correct horse battery",
    "display_name": "A",
    "setup_code": SETUP_CODE,
}


@pytest.fixture
def owner(client) -> dict:
    """Run first-time setup; returns the token response."""
    r = client.post("/api/auth/setup", json=OWNER)
    assert r.status_code == 201, r.text
    return r.json()


def bearer(tokens: dict) -> dict:
    return {"Authorization": f"Bearer {tokens['access_token']}"}


# ---------- fake Claude for route tests ----------

from types import SimpleNamespace  # noqa: E402

from talegloss.ai.schemas import (  # noqa: E402
    CardSuggestion,
    Correction,
    QuizQuestion,
    SheetSection,
    StudySheet,
    TranslationResult,
    TutorReply,
    VocabItem,
    VoiceCheck,
    WordExplanation,
    WritingCheck,
)

CANNED = {
    TranslationResult: TranslationResult(
        detected_language="es-MX",
        natural_translation="He's really handsome.",
        literal_translation="He is well handsome.",
        explanation="Bien works as an informal intensifier.",
        formality="casual",
        tone="admiring",
        naturalness="natural",
        naturalness_note="",
        vocabulary=[
            VocabItem(
                text="guapo",
                lemma="guapo",
                part_of_speech="adjective",
                meaning="handsome",
                notes="",
            )
        ],
        expressions=[],
        alternatives=[],
        examples=[],
        regional_notes=[],
        confidence="high",
    ),
    WordExplanation: WordExplanation(
        selection="da",
        lemma="dar",
        part_of_speech="verb",
        meaning_in_context="give (me)",
        other_meanings=[],
        grammar="3rd person singular present, usted",
        gender="",
        plural="",
        expression=None,
        sentence_translation="Can I get two more?",
        formality="neutral",
        pronunciation="DA",
        examples=[],
        confidence="high",
    ),
    TutorReply: TutorReply(
        reply="¡Qué padre! ¿Y tú qué haces el fin de semana?",
        corrections=[
            Correction(
                original="yo es",
                corrected="yo soy",
                explanation="ser: yo soy",
                importance="important",
                meaning="I am",
            )
        ],
        new_vocabulary=[],
        suggested_title="Weekend plans",
        learner_facts=["has a dog called Toby"],
    ),
    VoiceCheck: VoiceCheck(
        corrections=[
            Correction(
                original="yo es",
                corrected="yo soy",
                explanation="ser: yo soy",
                importance="important",
            )
        ],
        new_vocabulary=[],
    ),
    WritingCheck: WritingCheck(
        corrected_text="Ayer fui a la playa con mi hermana.",
        natural_version="Ayer me fui a la playa con mi hermana.",
        corrections=[
            Correction(
                original="fue",
                corrected="fui",
                explanation="yo: fui",
                importance="important",
            )
        ],
        praise="Clear and well ordered.",
        title="A day at the beach",
        tags=["Travel", "past tense"],
        cards=[CardSuggestion(term="la playa", meaning="the beach", example="Vamos a la playa.")],
        learner_facts=["has a sister"],
    ),
    StudySheet: StudySheet(
        title="Ser and estar",
        summary="When to use each verb.",
        sections=[SheetSection(heading="Ser", points=["identity: soy Ana"])],
        vocabulary=[
            CardSuggestion(term="estar cansado", meaning="to be tired", example="Estoy cansado.")
        ],
        questions=[QuizQuestion(question="Soy or estoy cansado?", answer="Estoy")],
        tags=["grammar"],
    ),
}


STREAMED_REPLY = ["¡Hola, Ana! ", "Mucho gusto. ", "¿De dónde eres?"]


class ParsedStream:
    """Mimics `async with client.messages.stream(output_format=...) as s` for structured calls."""

    def __init__(self, parse, kwargs):
        self.parse, self.kwargs = parse, kwargs

    async def __aenter__(self):
        self.message = await self.parse(**self.kwargs)
        return self

    async def __aexit__(self, *exc):
        return False

    async def get_final_message(self):
        return self.message


class FakeClaudeClient:
    def __init__(self):
        self.calls: list[dict] = []
        self.stream_pieces: list[str] = list(STREAMED_REPLY)  # what messages.stream yields

        async def parse(**kwargs):
            self.calls.append(kwargs)
            return SimpleNamespace(
                stop_reason="end_turn",
                parsed_output=CANNED[kwargs["output_format"]],
                model=kwargs["model"],
                stop_details=None,
                usage=SimpleNamespace(
                    input_tokens=1500,
                    output_tokens=500,
                    cache_read_input_tokens=0,
                    cache_creation_input_tokens=0,
                ),
            )

        client = self

        class _Stream:
            """Mimics `async with client.messages.stream(...) as s`: text pieces, then the message."""

            def __init__(self, kwargs):
                self.kwargs = kwargs

            async def __aenter__(self):
                client.calls.append(self.kwargs)
                return self

            async def __aexit__(self, *exc):
                return False

            @property
            def text_stream(self):
                async def gen():
                    for piece in client.stream_pieces:
                        yield piece

                return gen()

            async def get_final_message(self):
                return SimpleNamespace(
                    stop_reason="end_turn",
                    model=self.kwargs["model"],
                    stop_details=None,
                    usage=SimpleNamespace(
                        input_tokens=800,
                        output_tokens=60,
                        cache_read_input_tokens=0,
                        cache_creation_input_tokens=0,
                    ),
                )

        def stream(**kw):
            if "output_format" in kw:
                return ParsedStream(self.messages.parse, kw)
            return _Stream(kw)

        self.messages = SimpleNamespace(parse=parse, stream=stream)
        self.beta = SimpleNamespace(
            messages=SimpleNamespace(
                parse=parse, stream=lambda **kw: ParsedStream(self.beta.messages.parse, kw)
            )
        )


@pytest.fixture
def fake_claude() -> FakeClaudeClient:
    return FakeClaudeClient()


@pytest.fixture
def ai_client(settings, fake_claude):
    with TestClient(create_app(settings, claude_client=fake_claude)) as c:
        yield c


@pytest.fixture
def ai_owner(ai_client) -> dict:
    r = ai_client.post("/api/auth/setup", json=OWNER)
    assert r.status_code == 201, r.text
    return r.json()
