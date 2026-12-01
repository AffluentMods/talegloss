from fastapi.testclient import TestClient
from pydantic import SecretStr

from talegloss.main import create_app
from tests.conftest import make_settings


async def _up() -> bool:
    return True


async def _down() -> bool:
    return False


def test_health_ok_without_claude_key(tmp_path):
    app = create_app(make_settings(tmp_path), db_ping=_up)
    with TestClient(app) as client:
        body = client.get("/api/health").json()
    assert body["status"] == "ok"
    assert body["database"] is True
    assert body["claude_configured"] is False
    assert set(body["models"]) == {"fast", "standard", "writer"}


def test_health_degraded_when_database_down(tmp_path):
    app = create_app(make_settings(tmp_path, anthropic_api_key=SecretStr("x")), db_ping=_down)
    with TestClient(app) as client:
        body = client.get("/api/health").json()
    assert body["status"] == "degraded"
    assert body["claude_configured"] is True


def test_health_never_returns_the_key(tmp_path):
    settings = make_settings(tmp_path, anthropic_api_key=SecretStr("sk-ant-secret"))
    with TestClient(create_app(settings, db_ping=_up)) as client:
        text = client.get("/api/health").text
    assert "sk-ant-secret" not in text
