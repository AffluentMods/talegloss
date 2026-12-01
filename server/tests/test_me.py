from tests.conftest import bearer


def test_setup_creates_both_language_profiles(client, owner):
    me = client.get("/api/me", headers=bearer(owner)).json()
    assert {p["language"] for p in me["languages"]} == {"es-MX", "de-DE"}
    assert all(p["cefr_level"] == "A1" and p["active"] for p in me["languages"])
    assert me["current_language"] == "es-MX"


def test_languages_list_is_public(client):
    codes = [lang["code"] for lang in client.get("/api/languages").json()]
    assert codes[:2] == ["es-MX", "de-DE"]
    assert {"fr-FR", "it-IT", "ru-RU", "ja-JP", "zh-CN"} <= set(codes)
    ja = next(lang for lang in client.get("/api/languages").json() if lang["code"] == "ja-JP")
    assert ja["native_name"] == "日本語" and ja["has_narration"] and ja["script"] == "cjk"


def test_update_level_and_current_language(client, owner):
    h = bearer(owner)
    r = client.put("/api/me/languages/de-DE", json={"cefr_level": "A2"}, headers=h)
    assert r.status_code == 200
    de = next(p for p in r.json()["languages"] if p["language"] == "de-DE")
    assert de["cefr_level"] == "A2"

    r = client.put(
        "/api/me/preferences",
        json={"current_language": "de-DE", "monthly_budget_usd": "40"},
        headers=h,
    )
    assert r.json()["current_language"] == "de-DE"
    assert r.json()["monthly_budget_usd"] == "40.00" or float(r.json()["monthly_budget_usd"]) == 40


def test_rejects_unknown_language_and_level(client, owner):
    h = bearer(owner)
    assert (
        client.put("/api/me/languages/xx-XX", json={"cefr_level": "A1"}, headers=h).status_code
        == 404
    )
    assert (
        client.put("/api/me/languages/es-MX", json={"cefr_level": "Z9"}, headers=h).status_code
        == 422
    )
    assert (
        client.put("/api/me/preferences", json={"current_language": "xx"}, headers=h).status_code
        == 404
    )


def test_usage_starts_empty(client, owner):
    u = client.get("/api/usage", headers=bearer(owner)).json()
    assert u["requests"] == 0
    assert float(u["cost_usd"]) == 0
    assert float(u["budget_usd"]) == 100


def test_missing_preferences_fall_back_to_a_language(client, owner, settings):
    """An account without a current language (e.g. created outside setup) still works."""
    import asyncio

    from sqlalchemy import delete
    from sqlalchemy.ext.asyncio import create_async_engine

    from talegloss.db.models import UserPreferences

    async def drop_prefs():
        engine = create_async_engine(settings.database_url)
        async with engine.begin() as conn:
            await conn.execute(delete(UserPreferences))
        await engine.dispose()

    asyncio.run(drop_prefs())
    r = client.post(
        "/api/vocabulary", json={"language": "es-MX", "term": "hola"}, headers=bearer(owner)
    )
    assert r.status_code == 200
    assert client.get("/api/review", headers=bearer(owner)).status_code == 200
    p = client.get("/api/progress", headers=bearer(owner))
    assert p.status_code == 200
    # The course needs a language: it must fall back to es-MX (then 503, no Claude in tests),
    # not fail with "Unsupported language None".
    course = client.get("/api/course", headers=bearer(owner))
    assert course.status_code == 503, course.text


def test_add_and_switch_to_a_new_language(client, owner):
    h = bearer(owner)
    r = client.put("/api/me/languages/it-IT", json={"cefr_level": "A2"}, headers=h)
    assert any(p["language"] == "it-IT" and p["cefr_level"] == "A2" for p in r.json()["languages"])
    r = client.put("/api/me/preferences", json={"current_language": "it-IT"}, headers=h)
    assert r.json()["current_language"] == "it-IT"
