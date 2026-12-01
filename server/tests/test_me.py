from tests.conftest import bearer


def test_setup_creates_both_language_profiles(client, owner):
    me = client.get("/api/me", headers=bearer(owner)).json()
    assert {p["language"] for p in me["languages"]} == {"es-MX", "de-DE"}
    assert all(p["cefr_level"] == "A1" and p["active"] for p in me["languages"])
    assert me["current_language"] == "es-MX"


def test_languages_list_is_public(client):
    codes = [lang["code"] for lang in client.get("/api/languages").json()]
    assert codes == ["es-MX", "de-DE"]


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
        client.put("/api/me/languages/fr-FR", json={"cefr_level": "A1"}, headers=h).status_code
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
