from tests.conftest import OWNER, bearer


def test_conversation_round_trip(ai_client, ai_owner, fake_claude):
    h = bearer(ai_owner)
    conv = ai_client.post(
        "/api/tutor/conversations", json={"scenario": "friends"}, headers=h
    ).json()
    assert conv["language"] == "es-MX"

    r = ai_client.post(
        f"/api/tutor/conversations/{conv['id']}/messages",
        json={"content": "Hola, yo es Ana"},
        headers=h,
    )
    assert r.status_code == 200, r.text
    msg = r.json()
    assert msg["role"] == "assistant"
    assert msg["corrections"][0]["corrected"] == "yo soy"

    detail = ai_client.get(f"/api/tutor/conversations/{conv['id']}", headers=h).json()
    assert [m["role"] for m in detail["messages"]] == ["user", "assistant"]
    assert detail["title"] == "Weekend plans"

    # The second turn sends the first turn as history.
    ai_client.post(
        f"/api/tutor/conversations/{conv['id']}/messages",
        json={"content": "Me gusta el cine"},
        headers=h,
    )
    roles = [m["role"] for m in fake_claude.calls[1]["messages"]]
    assert roles == ["user", "assistant", "user"]
    assert "Correction mode: important" in fake_claude.calls[1]["messages"][-1]["content"]


def test_correction_mode_none_hides_corrections(ai_client, ai_owner):
    h = bearer(ai_owner)
    conv = ai_client.post(
        "/api/tutor/conversations", json={"correction_mode": "none"}, headers=h
    ).json()
    msg = ai_client.post(
        f"/api/tutor/conversations/{conv['id']}/messages", json={"content": "yo es"}, headers=h
    ).json()
    assert msg["corrections"] == []


def test_conversations_are_private(ai_client, ai_owner, settings):
    h = bearer(ai_owner)
    conv = ai_client.post("/api/tutor/conversations", json={}, headers=h).json()
    # A token for a different (fake) user id cannot read it.
    other = ai_client.app.state.tokens.access_token(__import__("uuid").uuid4())
    r = ai_client.get(
        f"/api/tutor/conversations/{conv['id']}", headers={"Authorization": f"Bearer {other}"}
    )
    assert r.status_code == 401  # unknown user


def test_unknown_scenario_rejected(ai_client, ai_owner):
    r = ai_client.post(
        "/api/tutor/conversations", json={"scenario": "space"}, headers=bearer(ai_owner)
    )
    assert r.status_code == 422


def test_save_vocabulary_upserts_and_lists(client, owner):
    h = bearer(owner)
    word = {
        "language": "es-MX",
        "term": "despierta",
        "lemma": "despertar",
        "meaning": "wakes up",
        "context_sentence": "El zorro se despierta temprano.",
        "source_type": "book",
    }
    first = client.post("/api/vocabulary", json=word, headers=h).json()
    assert first["state"] == "new"
    again = client.post("/api/vocabulary", json={**word, "meaning": "wakes (up)"}, headers=h).json()
    assert again["id"] == first["id"]
    assert again["meaning"] == "wakes (up)"

    items = client.get("/api/vocabulary?language=es-MX", headers=h).json()
    assert len(items) == 1 and items[0]["context_sentence"].startswith("El zorro")
    assert client.get("/api/vocabulary?language=de-DE", headers=h).json() == []

    assert client.delete(f"/api/vocabulary/{first['id']}", headers=h).status_code == 204
    assert client.get("/api/vocabulary", headers=h).json() == []


def test_vocabulary_rejects_unknown_language(client, owner):
    r = client.post("/api/vocabulary", json={"language": "xx", "term": "a"}, headers=bearer(owner))
    assert r.status_code == 404


def test_owner_constant_unchanged():
    assert OWNER["username"] == "owner"


def _events(body: str) -> list[tuple[str, dict]]:
    import json

    out = []
    for block in body.strip().split("\n\n"):
        lines = dict(line.split(": ", 1) for line in block.splitlines())
        out.append((lines["event"], json.loads(lines["data"])))
    return out


def test_voice_turn_streams_the_reply_then_feedback(ai_client, ai_owner, fake_claude):
    h = bearer(ai_owner)
    conv = ai_client.post("/api/tutor/conversations", json={"scenario": "free"}, headers=h).json()
    r = ai_client.post(
        f"/api/tutor/conversations/{conv['id']}/voice",
        json={"content": "hola yo es Ana"},
        headers=h,
    )
    assert r.status_code == 200, r.text
    assert r.headers["content-type"].startswith("text/event-stream")
    events = _events(r.text)
    kinds = [k for k, _ in events]
    assert kinds[-3:] == ["reply", "feedback", "done"]
    assert "say" in kinds and "delta" in kinds
    assert dict(events)["reply"]["text"] == "¡Hola, Ana! Mucho gusto. ¿De dónde eres?"
    assert dict(events)["feedback"]["corrections"][0]["corrected"] == "yo soy"

    # The spoken reply uses the standard model and the bilingual voice prompt.
    stream_call = next(c for c in fake_claude.calls if "output_format" not in c)
    assert stream_call["model"] == "claude-sonnet-5-5"
    assert "teach bilingually" in stream_call["system"][0]["text"]

    # Both turns are stored, so the text chat shows the conversation too.
    detail = ai_client.get(f"/api/tutor/conversations/{conv['id']}", headers=h).json()
    assert [m["content"] for m in detail["messages"]] == [
        "hola yo es Ana",
        "¡Hola, Ana! Mucho gusto. ¿De dónde eres?",
    ]
    assert detail["messages"][1]["corrections"][0]["corrected"] == "yo soy"
    assert detail["title"] == "hola yo es Ana"


def test_voice_turn_skips_feedback_when_corrections_are_off(ai_client, ai_owner, fake_claude):
    h = bearer(ai_owner)
    conv = ai_client.post(
        "/api/tutor/conversations", json={"correction_mode": "none"}, headers=h
    ).json()
    r = ai_client.post(
        f"/api/tutor/conversations/{conv['id']}/voice", json={"content": "hola"}, headers=h
    )
    events = dict(_events(r.text))
    assert events["feedback"]["corrections"] == []


def test_a_long_part_of_speech_is_trimmed_not_refused(client, owner):
    # From a word tap in live talk: the explanation names the part of speech in a phrase.
    word = {
        "language": "ja-JP",
        "term": "注文",
        "part_of_speech": "noun (suru-verb noun when used with する)",
        "source_type": "voice",
    }
    r = client.post("/api/vocabulary", json=word, headers=bearer(owner))
    assert r.status_code == 200, r.text
    assert r.json()["part_of_speech"] == "noun (suru-verb noun when used w"
