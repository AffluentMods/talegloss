from tests.conftest import bearer


def test_translate_calls_claude_once_then_caches(ai_client, ai_owner, fake_claude):
    h = bearer(ai_owner)
    r = ai_client.post("/api/translate", json={"text": "Está bien guapo."}, headers=h)
    assert r.status_code == 200, r.text
    body = r.json()
    assert body["cached"] is False
    assert body["language"] == "es-MX"
    assert body["result"]["natural_translation"] == "He's really handsome."

    # Same text, different spacing: served from cache, no new Claude call.
    again = ai_client.post("/api/translate", json={"text": "Está  bien guapo. "}, headers=h).json()
    assert again["cached"] is True
    assert len(fake_claude.calls) == 1

    call = fake_claude.calls[0]
    assert call["model"] == "claude-sonnet-5-5"
    assert "Mexican Spanish" in call["system"][0]["text"]
    assert "Learner level: A1" in call["messages"][0]["content"]


def test_translate_uses_german_when_asked(ai_client, ai_owner, fake_claude):
    ai_client.post(
        "/api/translate",
        json={"text": "Guten Morgen", "language": "de-DE"},
        headers=bearer(ai_owner),
    )
    assert "Standard German" in fake_claude.calls[0]["system"][0]["text"]


def test_usage_is_recorded_and_reported(ai_client, ai_owner):
    h = bearer(ai_owner)
    ai_client.post("/api/translate", json={"text": "hola"}, headers=h)
    usage = ai_client.get("/api/usage", headers=h).json()
    assert usage["requests"] == 1
    assert usage["by_purpose"][0]["purpose"] == "translate"
    assert float(usage["cost_usd"]) > 0


def test_budget_blocks_new_requests_but_not_cached_ones(ai_client, ai_owner, fake_claude):
    h = bearer(ai_owner)
    ai_client.post("/api/translate", json={"text": "hola"}, headers=h)
    ai_client.put("/api/me/preferences", json={"monthly_budget_usd": "0"}, headers=h)

    blocked = ai_client.post("/api/translate", json={"text": "adiós"}, headers=h)
    assert blocked.status_code == 402
    assert "budget" in blocked.json()["detail"]

    cached = ai_client.post("/api/translate", json={"text": "hola"}, headers=h)
    assert cached.status_code == 200
    assert len(fake_claude.calls) == 1


def test_history_list_get_hide_clear(ai_client, ai_owner):
    h = bearer(ai_owner)
    first = ai_client.post("/api/translate", json={"text": "uno"}, headers=h).json()
    ai_client.post("/api/translate", json={"text": "dos"}, headers=h)
    items = ai_client.get("/api/translations", headers=h).json()
    assert [i["input_text"] for i in items] == ["dos", "uno"]

    detail = ai_client.get(f"/api/translations/{first['id']}", headers=h)
    assert detail.status_code == 200

    ai_client.delete(f"/api/translations/{first['id']}", headers=h)
    assert [i["input_text"] for i in ai_client.get("/api/translations", headers=h).json()] == [
        "dos"
    ]

    ai_client.delete("/api/translations", headers=h)
    assert ai_client.get("/api/translations", headers=h).json() == []


def test_explain_word_in_context_is_cached(ai_client, ai_owner, fake_claude):
    h = bearer(ai_owner)
    body = {"selection": "da", "sentence": "Me da dos más, por favor."}
    r = ai_client.post("/api/tutor/explain", json=body, headers=h)
    assert r.status_code == 200
    assert r.json()["result"]["lemma"] == "dar"
    assert fake_claude.calls[0]["model"] == "claude-haiku-5-5"
    # A tapped word is waited on: no thinking, low effort.
    assert fake_claude.calls[0]["thinking"] == {"type": "disabled"}
    assert fake_claude.calls[0]["output_config"] == {"effort": "low"}
    assert ai_client.post("/api/tutor/explain", json=body, headers=h).json()["cached"] is True
    # Explanations stay out of the translation history.
    assert ai_client.get("/api/translations", headers=h).json() == []


def test_translate_validates_input(ai_client, ai_owner):
    h = bearer(ai_owner)
    assert ai_client.post("/api/translate", json={"text": ""}, headers=h).status_code == 422
    assert ai_client.post("/api/translate", json={"text": "x" * 2001}, headers=h).status_code == 422
    assert (
        ai_client.post(
            "/api/translate", json={"text": "hi", "language": "xx-XX"}, headers=h
        ).status_code
        == 404
    )


def test_translate_without_claude_key_is_503(client, owner):
    r = client.post("/api/translate", json={"text": "hola"}, headers=bearer(owner))
    assert r.status_code == 503
