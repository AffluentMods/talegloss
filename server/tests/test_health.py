import asyncio

from fastapi.testclient import TestClient
from pydantic import SecretStr

from talegloss.main import create_app
from tests.conftest import make_settings


async def _up() -> bool:
    return True


async def _down() -> bool:
    return False


def test_health_is_ok_while_the_worker_reports_in(settings):
    from talegloss.db.session import make_engine, make_sessionmaker
    from talegloss.jobs import presence

    async def pulse():
        engine = make_engine(settings.database_url)
        async with make_sessionmaker(engine)() as session:
            await presence.seen(session, presence.SERVER_WORKER)
            await presence.seen(session, presence.SERVER_WORKER)  # a second report is no error
        await engine.dispose()

    with TestClient(create_app(settings)) as client:
        quiet = client.get("/api/health")
        asyncio.run(pulse())
        alive = client.get("/api/health")
    # Without a worker, reading still works, so the container must stay up.
    assert quiet.status_code == 200
    assert quiet.json() == {"status": "degraded", "database": True, "worker": False}
    assert alive.json() == {"status": "ok", "database": True, "worker": True}


def test_health_is_503_when_the_database_is_down(tmp_path):
    with TestClient(create_app(make_settings(tmp_path), db_ping=_down)) as client:
        r = client.get("/api/health")
    assert r.status_code == 503
    assert r.json() == {"status": "degraded", "database": False, "worker": False}


def test_health_never_returns_the_key(tmp_path):
    settings = make_settings(tmp_path, anthropic_api_key=SecretStr("sk-ant-secret"))
    with TestClient(create_app(settings, db_ping=_up)) as client:
        text = client.get("/api/health").text
    assert "sk-ant-secret" not in text
