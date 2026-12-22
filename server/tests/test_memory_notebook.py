from tests.conftest import bearer


def _turn(client, h, conv_id, text):
    r = client.post(
        f"/api/tutor/conversations/{conv_id}/messages", json={"content": text}, headers=h
    )
    assert r.status_code == 200, r.text
    return r.json()


def test_tutor_turns_feed_memory_and_cards(ai_client, ai_owner, fake_claude):
    h = bearer(ai_owner)
    conv = ai_client.post("/api/tutor/conversations", json={}, headers=h).json()
    msg = _turn(ai_client, h, conv["id"], "Hola, yo es Ana y tengo un perro")
    # The correction became a flashcard automatically.
    assert msg["cards_added"] == ["yo soy"]
    words = ai_client.get("/api/vocabulary", headers=h).json()
    # The back of the card is what the phrase means; the grammar point is in the notes.
    card = next(w for w in words if w["term"] == "yo soy")
    assert card["meaning"] == "I am"
    assert card["notes"] == "You said: yo es. ser: yo soy"

    mem = ai_client.get("/api/memory", headers=h).json()
    kinds = {(m["kind"], m["text"]) for m in mem}
    assert ("fact", "has a dog called Toby") in kinds
    assert ("mistake", "yo es → yo soy") in kinds

    # Memory reaches the next turn. The fake model repeats a correction absent from this turn.
    _turn(ai_client, h, conv["id"], "Me gusta el cine")
    last = fake_claude.calls[-1]["messages"][-1]["content"]
    assert "What you remember about the learner" in last
    assert "has a dog called Toby" in last and "yo soy" in last
    mem = ai_client.get("/api/memory", headers=h).json()
    mistake = next(m for m in mem if m["kind"] == "mistake")
    assert mistake["times"] == 1
    assert sum(1 for m in mem if m["kind"] == "mistake") == 1

    # Forgetting one, then everything.
    assert ai_client.delete(f"/api/memory/{mistake['id']}", headers=h).status_code == 204
    assert all(m["kind"] != "mistake" for m in ai_client.get("/api/memory", headers=h).json())
    assert ai_client.delete("/api/memory", headers=h).status_code == 204
    assert ai_client.get("/api/memory", headers=h).json() == []


def test_memory_and_auto_cards_can_be_turned_off(ai_client, ai_owner, fake_claude):
    h = bearer(ai_owner)
    me = ai_client.put(
        "/api/me/preferences", json={"remember": False, "auto_cards": False}, headers=h
    ).json()
    assert me["remember"] is False and me["auto_cards"] is False
    conv = ai_client.post("/api/tutor/conversations", json={}, headers=h).json()
    msg = _turn(ai_client, h, conv["id"], "yo es Ana")
    assert msg["cards_added"] == []
    assert ai_client.get("/api/memory", headers=h).json() == []
    assert "remember" not in fake_claude.calls[-1]["messages"][-1]["content"]


def test_journal_entry_check_tags_and_cards(ai_client, ai_owner, fake_claude):
    h = bearer(ai_owner)
    e = ai_client.post(
        "/api/notebook", json={"body": "Ayer fue a la playa con mi hermana."}, headers=h
    ).json()
    assert e["kind"] == "journal" and e["language"] == "es-MX" and not e["checked"]

    checked = ai_client.post(f"/api/notebook/{e['id']}/check", headers=h).json()
    assert checked["check"]["corrections"][0]["corrected"] == "fui"
    assert checked["title"] == "A day at the beach"
    assert checked["tags"] == ["travel", "past tense"]
    assert set(checked["cards_added"]) == {"fui", "la playa"}
    # Cards made from the journal show up in the word list and the review queue.
    words = ai_client.get("/api/vocabulary", headers=h)
    assert words.status_code == 200, words.text
    assert {w["source_type"] for w in words.json()} == {"journal"}
    assert ai_client.get("/api/review", headers=h).status_code == 200
    assert ("fact", "has a sister") in {
        (m["kind"], m["text"]) for m in ai_client.get("/api/memory", headers=h).json()
    }

    # The list shows the marks in place and what came of the check.
    listed = ai_client.get("/api/notebook", headers=h).json()[0]
    assert [c["corrected"] for c in listed["corrections"]] == ["fui"]
    assert (listed["correction_count"], listed["card_count"]) == (1, 2)

    # Sorting: by tag, by search, and the tag list.
    assert len(ai_client.get("/api/notebook?tag=travel", headers=h).json()) == 1
    assert ai_client.get("/api/notebook?tag=food", headers=h).json() == []
    assert len(ai_client.get("/api/notebook?q=playa", headers=h).json()) == 1
    assert {"tag": "travel", "count": 1} in ai_client.get("/api/notebook/tags", headers=h).json()

    # Editing the text drops the old marking.
    edited = ai_client.put(
        f"/api/notebook/{e['id']}", json={"body": "Ayer fui a la playa."}, headers=h
    ).json()
    assert edited["check"] is None


def test_notes_become_a_study_sheet(ai_client, ai_owner, fake_claude):
    h = bearer(ai_owner)
    note = ai_client.post(
        "/api/notebook",
        json={
            "kind": "note",
            "body": "ser = permanent?? estar = feelings, location",
            "ink": {"strokes": [[[0, 0, 0]]]},
        },
        headers=h,
    ).json()
    assert note["handwritten"] is True
    r = ai_client.post(f"/api/notebook/{note['id']}/study", headers=h)
    assert r.status_code == 201, r.text
    sheet = r.json()
    assert sheet["kind"] == "study" and sheet["source_id"] == note["id"]
    assert sheet["sheet"]["sections"][0]["heading"] == "Ser"
    assert sheet["cards_added"] == ["estar cansado"]
    assert "estar cansado: to be tired" in sheet["body"]
    kinds = [x["kind"] for x in ai_client.get("/api/notebook", headers=h).json()]
    assert sorted(kinds) == ["note", "study"]


def test_an_entry_sent_twice_is_saved_once(ai_client, ai_owner):
    h = bearer(ai_owner)
    entry = {"id": "0b0e7f3a-5b7e-4b39-9d7a-0c8f7c1f2a11", "body": "Hoy llueve."}
    first = ai_client.post("/api/notebook", json=entry, headers=h)
    second = ai_client.post("/api/notebook", json={**entry, "body": "Hoy no llueve."}, headers=h)
    assert first.status_code == second.status_code == 201, second.text
    assert first.json()["id"] == second.json()["id"] == entry["id"]
    entries = ai_client.get("/api/notebook", headers=h).json()
    assert [e["excerpt"] for e in entries] == ["Hoy no llueve."]
