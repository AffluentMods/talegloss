"""What only a real Postgres shows: row locks and unique keys under requests at the same moment.

Skipped unless TALEGLOSS_TEST_POSTGRES holds the SQLAlchemy async URL of an empty throwaway
database; everything in it is deleted.
"""

import asyncio
import os
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import text
from sqlalchemy.ext.asyncio import create_async_engine

from talegloss.db import models  # noqa: F401
from talegloss.db.session import Base
from talegloss.main import create_app
from tests.conftest import OWNER, bearer, make_settings
from tests.test_learn import save
from tests.test_sessions import invite, join, refresh

URL = os.environ.get("TALEGLOSS_TEST_POSTGRES", "")
pytestmark = pytest.mark.skipif(not URL, reason="TALEGLOSS_TEST_POSTGRES is not set")


def run_sql(*statements):
    async def go():
        engine = create_async_engine(URL)
        out = []
        async with engine.begin() as db:
            for s in statements:
                r = await db.execute(text(s))
                out.append(r.all() if r.returns_rows else None)
        await engine.dispose()
        return out

    return asyncio.run(go())


@pytest.fixture(scope="module")
def schema():
    """The tables as the migrations make them."""
    from alembic import command
    from alembic.config import Config

    run_sql("DROP SCHEMA public CASCADE", "CREATE SCHEMA public")
    before = os.environ.get("TALEGLOSS_DATABASE_URL")
    os.environ["TALEGLOSS_DATABASE_URL"] = URL
    try:
        from talegloss.config import get_settings

        get_settings.cache_clear()
        config = Config(str(Path(__file__).parent.parent / "alembic.ini"))
        config.set_main_option("script_location", str(Path(__file__).parent.parent / "migrations"))
        command.upgrade(config, "head")
    finally:
        os.environ.pop("TALEGLOSS_DATABASE_URL")
        if before is not None:
            os.environ["TALEGLOSS_DATABASE_URL"] = before
        get_settings.cache_clear()


@pytest.fixture
def pg(schema, tmp_path):
    names = ", ".join(t.name for t in Base.metadata.sorted_tables)
    run_sql(f"TRUNCATE {names} CASCADE")
    with TestClient(create_app(make_settings(tmp_path, database_url=URL))) as c:
        yield c


@pytest.fixture
def tokens(pg):
    r = pg.post("/api/auth/setup", json=OWNER)
    assert r.status_code == 201, r.text
    return r.json()


def at_once(calls):
    with ThreadPoolExecutor(len(calls)) as pool:
        return [f.result() for f in [pool.submit(c) for c in calls]]


def test_parallel_refreshes_stay_one_session(pg, tokens):
    out = at_once([lambda: refresh(pg, tokens["refresh_token"])] * 8)
    assert [r.status_code for r in out] == [200] * 8
    listed = pg.get("/api/auth/sessions", headers=bearer(out[0].json())).json()
    assert len(listed) == 1


def test_signing_out_beats_a_refresh_at_the_same_moment(pg, tokens):
    for _ in range(10):
        body = {"username": OWNER["username"], "password": OWNER["password"]}
        t = pg.post("/api/auth/login", json=body).json()["refresh_token"]
        out = at_once(
            [lambda t=t: refresh(pg, t)] * 3
            + [lambda t=t: pg.post("/api/auth/logout", json={"refresh_token": t})]
        )
        for r in out[:3]:
            if r.status_code == 200:
                assert refresh(pg, r.json()["refresh_token"]).status_code == 401


def test_one_invite_lets_in_one_of_many(pg, tokens):
    code = invite(pg, bearer(tokens))
    out = at_once([lambda i=i: join(pg, code, f"guest{i}") for i in range(6)])
    assert sorted(r.status_code for r in out) == [201] + [403] * 5
    code = invite(pg, bearer(tokens))
    other = invite(pg, bearer(tokens))
    out = at_once([lambda c=c: join(pg, c, "same-name") for c in (code, other)])
    assert sorted(r.status_code for r in out) == [201, 409]


def test_ratings_at_once_all_count_and_repeats_do_not(pg, tokens):
    h = bearer(tokens)
    ids = [save(pg, h, f"p{i}")["id"] for i in range(6)]

    def rate(item, client_id):
        body = {"rating": 3, "client_id": client_id}
        return pg.post(f"/api/review/{item}", json=body, headers=h)

    # The first of the day, all at the same moment, each sent twice.
    out = at_once([lambda i=i: rate(i, f"r-{i}") for i in ids for _ in range(2)])
    assert [r.status_code for r in out] == [200] * 12
    day = pg.get("/api/progress", headers=h).json()["last_7_days"][-1]
    assert (day["reviews"], day["xp"]) == (6, 6)
    assert run_sql("SELECT count(*), max(reps) FROM vocabulary_reviews, vocabulary")[0][0][1] == 1
    assert run_sql("SELECT count(*) FROM vocabulary_reviews")[0][0][0] == 6

    # One client id used for two cards at once: one of them wins, nothing breaks.
    out = at_once([lambda i=i: rate(i, "same") for i in ids[:2]])
    assert [r.status_code for r in out] == [200, 200]
    assert run_sql("SELECT count(*) FROM vocabulary_reviews")[0][0][0] == 7


def test_undoing_twice_at_once_undoes_once(pg, tokens):
    h = bearer(tokens)
    a, b = (save(pg, h, t)["id"] for t in "ab")
    for item in (a, b):
        pg.post(f"/api/review/{item}", json={"rating": 3, "client_id": item}, headers=h)
    undo = [lambda: pg.post("/api/review/undo", json={"client_id": a}, headers=h)] * 4
    assert [r.status_code for r in at_once(undo)] == [200] * 4
    assert pg.get("/api/progress", headers=h).json()["today_xp"] == 1


def test_saving_and_reading_at_once(pg, tokens):
    h = bearer(tokens)
    assert len({w["id"] for w in at_once([lambda: save(pg, h, "x")] * 8)}) == 1
    read = [lambda: pg.post("/api/activity", json={"words_read": 50}, headers=h).status_code] * 8
    assert at_once(read) == [204] * 8
    assert pg.get("/api/progress", headers=h).json()["today_xp"] == 4


def test_losing_a_race_to_another_process_leaves_the_user_usable(pg, tokens, monkeypatch):
    """The locks only cover one process. The loser takes the winner's row and carries on."""
    from types import SimpleNamespace

    from sqlalchemy import select

    from talegloss.api import learn, translate
    from talegloss.db.models import AiResult, CourseOutline, User
    from talegloss.db.session import make_engine, make_sessionmaker
    from tests.test_learn import OUTLINE

    def result(user_id):
        return AiResult(
            user_id=user_id,
            kind="translate",
            cache_key="k",
            language="de-DE",
            input_text="a",
            result={},
        )

    async def go():
        engine = make_engine(URL)
        maker = make_sessionmaker(engine)

        async def written(**_):
            async with maker() as other:
                other.add(CourseOutline(language="de-DE", level="A1", outline=OUTLINE.model_dump()))
                await other.commit()
            return OUTLINE.model_copy(deep=True)

        async def allowed(*_):
            return None

        monkeypatch.setattr(learn, "claude", lambda _: SimpleNamespace(structured=written))
        monkeypatch.setattr(learn, "require_budget", allowed)
        async with maker() as session:
            user = await session.scalar(select(User))
            async with maker() as other:
                winner = result(user.id)
                other.add(winner)
                await other.commit()
            row = await translate._store(session, user, result(user.id))
            assert (row.id, user.username) == (winner.id, OWNER["username"])
            await learn._write_outline(None, session, user, "de-DE", "A1")
            assert user.username == OWNER["username"]
        await engine.dispose()

    asyncio.run(go())
