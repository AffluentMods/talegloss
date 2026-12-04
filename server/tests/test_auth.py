import os

from fastapi.testclient import TestClient

from talegloss.main import create_app
from tests.conftest import OWNER, bearer


def test_setup_once_then_login(client):
    assert client.get("/api/auth/status").json() == {"setup_required": True}
    r = client.post("/api/auth/setup", json=OWNER)
    assert r.status_code == 201
    assert client.get("/api/auth/status").json() == {"setup_required": False}

    again = client.post("/api/auth/setup", json={**OWNER, "username": "intruder"})
    assert again.status_code == 409

    r = client.post(
        "/api/auth/login", json={"username": OWNER["username"], "password": OWNER["password"]}
    )
    assert r.status_code == 200
    assert client.get("/api/me", headers=bearer(r.json())).status_code == 200


def test_setup_needs_the_setup_code(client):
    for code in ["", "abcd-1234-ef57"]:
        r = client.post("/api/auth/setup", json={**OWNER, "setup_code": code})
        assert r.status_code == 403
    assert client.get("/api/auth/status").json() == {"setup_required": True}
    # Dashes and case don't matter, so the code is easy to type on a phone.
    r = client.post("/api/auth/setup", json={**OWNER, "setup_code": "ABCD1234EF56"})
    assert r.status_code == 201


def test_setup_code_guessing_is_rate_limited(client):
    for _ in range(20):
        r = client.post("/api/auth/setup", json={**OWNER, "setup_code": "0000-0000-0000"})
        if r.status_code == 429:
            break
    assert r.status_code == 429
    # Blocked even with the right code until the window passes.
    assert client.post("/api/auth/setup", json=OWNER).status_code == 429


def test_generated_setup_code_is_kept_and_private(tmp_path):
    from talegloss.auth import load_setup_code
    from tests.conftest import make_settings

    s = make_settings(tmp_path, setup_code=None)
    code = load_setup_code(s)
    assert len(code.replace("-", "")) == 12
    assert load_setup_code(s) == code
    path = s.storage_root / ".setup_code"
    if os.name != "nt":
        assert path.stat().st_mode & 0o077 == 0


def test_setup_rejects_short_password(client):
    r = client.post("/api/auth/setup", json={**OWNER, "password": "short"})
    assert r.status_code == 422


def test_wrong_password_and_unknown_user_look_the_same(client, owner):
    a = client.post(
        "/api/auth/login", json={"username": OWNER["username"], "password": "nope nope nope"}
    )
    b = client.post("/api/auth/login", json={"username": "nobody", "password": "nope nope nope"})
    assert a.status_code == b.status_code == 401
    assert a.json() == b.json()


def test_login_rate_limited_after_repeated_failures(client, owner):
    for _ in range(10):
        client.post(
            "/api/auth/login", json={"username": OWNER["username"], "password": "wrong password"}
        )
    r = client.post(
        "/api/auth/login", json={"username": OWNER["username"], "password": OWNER["password"]}
    )
    assert r.status_code == 429


def test_me_requires_a_valid_token(client, owner):
    assert client.get("/api/me").status_code == 401
    assert client.get("/api/me", headers={"Authorization": "Bearer junk"}).status_code == 401


def test_refresh_rotates_and_reuse_revokes_everything(client, owner):
    first = owner["refresh_token"]
    r = client.post("/api/auth/refresh", json={"refresh_token": first})
    assert r.status_code == 200
    second = r.json()["refresh_token"]
    assert second != first

    # Replaying the used token is treated as theft: every session ends.
    assert client.post("/api/auth/refresh", json={"refresh_token": first}).status_code == 401
    assert client.post("/api/auth/refresh", json={"refresh_token": second}).status_code == 401


def test_logout_revokes_refresh_token(client, owner):
    r = client.post(
        "/api/auth/logout", json={"refresh_token": owner["refresh_token"]}, headers=bearer(owner)
    )
    assert r.status_code == 204
    assert (
        client.post("/api/auth/refresh", json={"refresh_token": owner["refresh_token"]}).status_code
        == 401
    )


def test_jwt_secret_persists_across_restarts(settings):
    with TestClient(create_app(settings)) as c:
        tokens = c.post("/api/auth/setup", json=OWNER).json()
    secret_file = settings.storage_root / ".jwt_secret"
    assert secret_file.is_file()
    if os.name != "nt":
        assert oct(secret_file.stat().st_mode & 0o777) == "0o600"
    with TestClient(create_app(settings)) as c:
        assert c.get("/api/me", headers=bearer(tokens)).status_code == 200


def test_setup_code_file_is_deleted_after_setup(tmp_path):
    from talegloss.auth import load_setup_code
    from tests.conftest import _create_tables, make_settings

    s = make_settings(tmp_path, setup_code=None)
    _create_tables(s.database_url)
    code = load_setup_code(s)
    path = s.storage_root / ".setup_code"
    assert path.is_file()
    with TestClient(create_app(s)) as c:
        assert c.post("/api/auth/setup", json={**OWNER, "setup_code": code}).status_code == 201
    assert not path.exists()


def test_no_setup_code_file_once_an_account_exists(tmp_path):
    from tests.conftest import _create_tables, make_settings

    s = make_settings(tmp_path, setup_code=None)
    _create_tables(s.database_url)
    path = s.storage_root / ".setup_code"
    with TestClient(create_app(s)) as c:
        code = path.read_text(encoding="utf-8").strip()  # written at startup, no account yet
        assert c.post("/api/auth/setup", json={**OWNER, "setup_code": code}).status_code == 201
    assert not path.exists()
    with TestClient(create_app(s)) as c:  # restart with an account: no new code file
        assert c.get("/api/auth/status").json() == {"setup_required": False}
    assert not path.exists()
