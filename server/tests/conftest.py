import asyncio
from pathlib import Path

import pytest
from fastapi.testclient import TestClient
from sqlalchemy.ext.asyncio import create_async_engine

from talegloss.config import Settings
from talegloss.db import models  # noqa: F401
from talegloss.db.session import Base
from talegloss.main import create_app


def make_settings(tmp_path: Path, **overrides) -> Settings:
    db = tmp_path / "test.db"
    values = {
        "database_url": f"sqlite+aiosqlite:///{db.as_posix()}",
        "storage_root": tmp_path / "data",
        "anthropic_api_key": None,
    }
    values.update(overrides)
    return Settings(**values)


def _create_tables(url: str) -> None:
    async def go() -> None:
        engine = create_async_engine(url)
        async with engine.begin() as conn:
            await conn.run_sync(Base.metadata.create_all)
        await engine.dispose()

    asyncio.run(go())


@pytest.fixture
def settings(tmp_path) -> Settings:
    s = make_settings(tmp_path)
    _create_tables(s.database_url)
    return s


@pytest.fixture
def client(settings):
    with TestClient(create_app(settings)) as c:
        yield c


OWNER = {"username": "owner", "password": "correct horse battery", "display_name": "A"}


@pytest.fixture
def owner(client) -> dict:
    """Run first-time setup; returns the token response."""
    r = client.post("/api/auth/setup", json=OWNER)
    assert r.status_code == 201, r.text
    return r.json()


def bearer(tokens: dict) -> dict:
    return {"Authorization": f"Bearer {tokens['access_token']}"}
