"""Sessions, sign-in limits, invites, budgets and request sizes."""

import threading
from datetime import UTC, datetime, timedelta
from decimal import Decimal

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import create_engine, update

from talegloss import auth, limits
from talegloss.db.models import AiUsage, Invite, RefreshToken
from talegloss.main import create_app
from tests.conftest import OWNER, _create_tables, bearer, make_settings


def change(settings, statement):
    """Runs one statement straight on the test database."""
    engine = create_engine(settings.database_url.replace("+aiosqlite", ""))
    with engine.begin() as db:
        db.execute(statement)
    engine.dispose()


def refresh(client, token):
    return client.post("/api/auth/refresh", json={"refresh_token": token})


def login(client, device="", password=OWNER["password"], username="owner"):
    return client.post(
        "/api/auth/login",
        json={"username": username, "password": password, "device_name": device},
    )


# ---------- refresh ----------


def test_a_lost_reply_does_not_sign_the_device_out(client, owner):
    first = owner["refresh_token"]
    lost = refresh(client, first).json()  # this reply never reached the phone
    again = refresh(client, first)
    assert again.status_code == 200
    assert refresh(client, again.json()["refresh_token"]).status_code == 200
    assert client.get("/api/me", headers=bearer(lost)).status_code == 200


def test_reuse_after_the_grace_ends_only_that_session(client, owner, settings):
    tablet = login(client, "tablet").json()
    first = owner["refresh_token"]
    second = refresh(client, first).json()["refresh_token"]
    long_ago = datetime.now(UTC) - auth.REFRESH_GRACE - timedelta(seconds=5)
    change(
        settings,
        update(RefreshToken)
        .where(RefreshToken.token_hash == auth.hash_token(first))
        .values(rotated_at=long_ago),
    )
    assert refresh(client, first).status_code == 401
    assert refresh(client, second).status_code == 401  # the copied session is over
    assert refresh(client, tablet["refresh_token"]).status_code == 200  # the tablet isn't


def test_tokens_from_before_families_still_work(client, owner, settings):
    change(settings, update(RefreshToken).values(family_id=None))
    r = refresh(client, owner["refresh_token"])
    assert r.status_code == 200
    (s,) = client.get("/api/auth/sessions", headers=bearer(r.json())).json()
    assert s["current"] is True


def test_logout_ends_the_session_with_any_of_its_tokens_and_no_access_token(client, owner):
    newer = refresh(client, owner["refresh_token"]).json()
    r = client.post("/api/auth/logout", json={"refresh_token": owner["refresh_token"]})
    assert r.status_code == 204
    assert refresh(client, newer["refresh_token"]).status_code == 401
    assert client.post("/api/auth/logout", json={"refresh_token": "x"}).status_code == 204


def test_expired_tokens_are_cleared_but_the_session_keeps_its_start(client, owner, settings):
    now = owner
    for _ in range(3):
        now = refresh(client, now["refresh_token"]).json()
    old = datetime.now(UTC) - timedelta(days=1)
    change(
        settings,
        update(RefreshToken)
        .where(RefreshToken.token_hash != auth.hash_token(now["refresh_token"]))
        .values(expires_at=old),
    )
    before = client.get("/api/auth/sessions", headers=bearer(now)).json()
    now = refresh(client, now["refresh_token"]).json()
    after = client.get("/api/auth/sessions", headers=bearer(now)).json()
    assert [s["created_at"] for s in after] == [s["created_at"] for s in before]


# ---------- session list ----------


def test_sessions_can_be_seen_and_ended(client, owner):
    phone = login(client, "phone").json()
    tablet = login(client, "tablet").json()
    listed = client.get("/api/auth/sessions", headers=bearer(phone)).json()
    assert len(listed) == 3
    assert [s["device_name"] for s in listed if s["current"]] == ["phone"]
    gone = next(s["id"] for s in listed if s["device_name"] == "tablet")
    assert client.delete(f"/api/auth/sessions/{gone}", headers=bearer(phone)).status_code == 204
    assert refresh(client, tablet["refresh_token"]).status_code == 401
    assert client.delete(f"/api/auth/sessions/{gone}", headers=bearer(phone)).status_code == 404

    r = client.post("/api/auth/sessions/revoke-others", headers=bearer(phone))
    assert r.status_code == 204
    assert refresh(client, owner["refresh_token"]).status_code == 401
    assert refresh(client, phone["refresh_token"]).status_code == 200


def test_revoke_others_with_an_old_token_ends_nothing(client, owner):
    from talegloss.auth import TokenService

    tokens: TokenService = client.app.state.tokens
    user_id = tokens.user_id_from_access(owner["access_token"])
    old = {"Authorization": f"Bearer {tokens.access_token(user_id)}"}
    assert client.get("/api/me", headers=old).status_code == 200
    assert client.post("/api/auth/sessions/revoke-others", headers=old).status_code == 409
    assert refresh(client, owner["refresh_token"]).status_code == 200


def test_password_change_ends_every_other_session(client, owner):
    tablet = login(client, "tablet").json()
    phone = login(client, "phone").json()
    new = "a completely new one"
    url = "/api/auth/password"
    r = client.post(
        url, json={"current_password": "not it", "new_password": new}, headers=bearer(phone)
    )
    assert r.status_code == 403
    r = client.post(
        url,
        json={"current_password": OWNER["password"], "new_password": "short"},
        headers=bearer(phone),
    )
    assert r.status_code == 422
    r = client.post(
        url,
        json={"current_password": OWNER["password"], "new_password": new},
        headers=bearer(phone),
    )
    assert r.status_code == 200
    (only,) = client.get("/api/auth/sessions", headers=bearer(r.json())).json()
    assert only["device_name"] == "phone" and only["current"]
    for old in (owner, tablet, phone):
        assert refresh(client, old["refresh_token"]).status_code == 401
    assert refresh(client, r.json()["refresh_token"]).status_code == 200
    assert login(client).status_code == 401
    assert login(client, password=new).status_code == 200


# ---------- the limiter ----------


def test_wrong_passwords_sent_all_at_once_get_no_extra_tries(client, owner):
    codes = []

    def go():
        codes.append(login(client, password="wrong wrong wrong").status_code)

    threads = [threading.Thread(target=go) for _ in range(40)]
    for t in threads:
        t.start()
    for t in threads:
        t.join()
    assert codes.count(401) == 10 and codes.count(429) == 30


def test_one_account_is_limited_across_addresses(client, owner, monkeypatch):
    import itertools

    from talegloss.api import auth as routes

    n = itertools.count()
    monkeypatch.setattr(routes, "_client_key", lambda _: f"10.0.0.{next(n)}")
    codes = [login(client, password="wrong wrong wrong").status_code for _ in range(31)]
    assert codes == [401] * 30 + [429]
    assert login(client, username="someone-else").status_code == 401


def test_a_good_sign_in_is_not_counted(client, owner):
    assert [login(client).status_code for _ in range(12)] == [200] * 12


def test_ipv6_addresses_count_per_network():
    from types import SimpleNamespace

    from talegloss.api.auth import _client_key

    def key(host):
        return _client_key(SimpleNamespace(client=SimpleNamespace(host=host)))

    assert key("2001:db8:1:2::1") == key("2001:db8:1:2:ffff::9") != key("2001:db8:1:3::1")
    assert key("192.0.2.1") != key("192.0.2.2")


def test_the_limiter_forgets_and_stays_small():
    limiter = auth.LoginLimiter(max_failures=2, window_seconds=-1)
    assert all(limiter.attempt("a") for _ in range(5))
    limiter = auth.LoginLimiter()
    limiter.MAX_KEYS = 5
    for i in range(50):
        limiter.attempt(f"k{i}")
    assert len(limiter._attempts) <= 5


# ---------- invites and budgets ----------


def invite(client, h):
    r = client.post("/api/household/invites", headers=h)
    assert r.status_code == 201, r.text
    return r.json()["code"]


def join(client, code, username="maria", **extra):
    body = {
        "invite_code": code,
        "username": username,
        "password": "another long password",
        "display_name": "Maria",
        "languages": ["de-DE"],
        "levels": {"de-DE": "B1"},
        **extra,
    }
    return client.post("/api/auth/join", json=body)


def test_an_invite_lets_one_person_in_once(client, owner):
    h = bearer(owner)
    code = invite(client, h)
    r = join(client, code.lower().replace("-", " "))
    assert r.status_code == 201, r.text
    me = client.get("/api/me", headers=bearer(r.json())).json()
    assert me["is_owner"] is False and me["can_set_budget"] is False
    assert me["current_language"] == "de-DE" and me["languages"][0]["cefr_level"] == "B1"
    assert join(client, code, "pedro").status_code == 403
    assert client.get("/api/me", headers=h).json()["is_owner"] is True


def test_a_taken_username_leaves_the_invite_usable(client, owner):
    code = invite(client, bearer(owner))
    assert join(client, code, "Owner").status_code == 409
    assert join(client, code, "maria").status_code == 201


def test_old_and_made_up_invites_are_refused(client, owner, settings):
    code = invite(client, bearer(owner))
    change(settings, update(Invite).values(expires_at=datetime.now(UTC) - timedelta(minutes=1)))
    assert join(client, code).status_code == 403
    codes = [join(client, "AAAA-BBBB-CCCC").status_code for _ in range(10)]
    assert codes[-1] == 429


def test_only_the_owner_manages_the_household(client, owner):
    h = bearer(owner)
    member = bearer(join(client, invite(client, h)).json())
    assert client.post("/api/household/invites", headers=member).status_code == 403
    seen = client.get("/api/household", headers=member).json()
    assert [m["username"] for m in seen["members"]] == ["maria"]

    everyone = client.get("/api/household", headers=h).json()
    assert [m["username"] for m in everyone["members"]] == ["owner", "maria"]
    assert everyone["server_budget_usd"] is None
    maria = everyone["members"][1]
    url = f"/api/household/members/{maria['id']}"
    assert client.put(url, json={"monthly_budget_usd": 5}, headers=member).status_code == 403
    r = client.put(url, json={"monthly_budget_usd": 5}, headers=h)
    assert Decimal(r.json()["monthly_budget_usd"]) == 5

    prefs = "/api/me/preferences"
    assert client.put(prefs, json={"monthly_budget_usd": 50}, headers=member).status_code == 403
    # An older app sends the budget back unchanged along with something else.
    r = client.put(prefs, json={"monthly_budget_usd": 5, "daily_goal": 40}, headers=member)
    assert r.status_code == 200 and r.json()["daily_goal"] == 40
    assert client.put(prefs, json={"monthly_budget_usd": 50}, headers=h).status_code == 200


def test_daily_goal_is_kept_and_bounded(client, owner):
    h = bearer(owner)
    assert client.get("/api/me", headers=h).json()["daily_goal"] == 30
    assert client.put("/api/me/preferences", json={"daily_goal": 5}, headers=h).status_code == 422
    client.put("/api/me/preferences", json={"daily_goal": 80, "remember": False}, headers=h)
    assert client.get("/api/me", headers=h).json()["daily_goal"] == 80
    assert client.get("/api/progress", headers=h).json()["daily_goal"] == 80


async def test_the_server_budget_covers_everyone(tmp_path, fake_claude):
    s = make_settings(tmp_path, server_budget_usd="1.50")
    _create_tables_in_thread(s)
    from talegloss import budget

    try:
        with TestClient(create_app(s, claude_client=fake_claude)) as c:
            h = bearer(c.post("/api/auth/setup", json=OWNER).json())
            member = bearer(join(c, invite(c, h)).json())
            ask = {"selection": "da", "sentence": "Me da dos."}
            assert c.post("/api/tutor/explain", json=ask, headers=member).status_code == 200
            engine = create_engine(s.database_url.replace("+aiosqlite", ""))
            with engine.begin() as db:
                db.execute(
                    AiUsage.__table__.insert().values(
                        purpose="x", role="fast", model="m", cost_usd=Decimal("1.50")
                    )
                )
            engine.dispose()
            ask["sentence"] = "Me da tres."
            assert c.post("/api/tutor/explain", json=ask, headers=member).status_code == 402
            home = c.get("/api/household", headers=h).json()
            assert Decimal(home["server_budget_usd"]) == Decimal("1.50")
            assert Decimal(home["server_month_cost_usd"]) >= Decimal("1.50")
    finally:
        budget.set_server_budget(None)


def _create_tables_in_thread(s):
    t = threading.Thread(target=_create_tables, args=(s.database_url,))
    t.start()
    t.join()


# ---------- request sizes, docs ----------


def test_large_uploads_from_strangers_are_refused_unread(client, owner, monkeypatch):
    import starlette.formparsers as fp

    written = []

    class Spy(fp.SpooledTemporaryFile):
        def write(self, b):
            written.append(len(b))
            return super().write(b)

    monkeypatch.setattr(fp, "SpooledTemporaryFile", Spy)
    big = {"file": ("a.epub", b"x" * (3 * limits.MB))}
    for path in ("/api/books/import", "/api/speech/assess", "/api/worker/jobs/x/result"):
        assert client.post(path, files=big).status_code == 401
        bad = {b"Authorization": "Bearer é".encode()}
        assert client.post(path, files=big, headers=bad).status_code == 401
    assert client.post("/api/auth/login", content=b"x" * (2 * limits.MB)).status_code == 413
    assert sum(written) == 0


def test_a_body_without_a_length_is_counted_as_it_arrives(client, owner):
    def pieces():
        for _ in range(40):
            yield b" " * (limits.MB // 10)

    r = client.post(
        "/api/translate",
        content=pieces(),
        headers={**bearer(owner), "Content-Type": "application/json"},
    )
    assert r.status_code == 413
    assert "too large" in r.json()["detail"]


def test_signed_in_people_may_send_what_the_feature_needs(client, owner):
    ink = {"strokes": [[[1, 2, 3]] * 1000] * 200}  # about 2 MB
    r = client.post("/api/notebook", json={"body": "x", "ink": ink}, headers=bearer(owner))
    assert r.status_code == 201
    r = client.post(
        "/api/speech/assess",
        files={"file": ("r.m4a", b"x" * (6 * limits.MB))},
        data={"text": "hola"},
        headers=bearer(owner),
    )
    assert r.status_code == 413


@pytest.mark.parametrize("environment, code", [("production", 404), ("development", 200)])
def test_api_docs_are_only_for_development(tmp_path, environment, code):
    with TestClient(create_app(make_settings(tmp_path, environment=environment))) as c:
        assert c.get("/docs").status_code == code
        assert c.get("/openapi.json").status_code == code


def test_docs_are_off_and_empty_secrets_unset_by_default(monkeypatch):
    from talegloss.config import Settings

    monkeypatch.setenv("TALEGLOSS_JWT_SECRET", "")
    monkeypatch.setenv("TALEGLOSS_SERVER_BUDGET_USD", "")
    s = Settings(_env_file=None)
    assert s.environment != "development"
    assert s.jwt_secret is None and s.server_budget_usd is None
