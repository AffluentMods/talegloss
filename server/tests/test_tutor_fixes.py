"""The tutor, what it remembers, and the evals: one test per bug found in the review."""

import pytest
from sqlalchemy import event

from talegloss.ai import voice_commands
from talegloss.ai.schemas import QuickTranslation, VocabItem, VoiceCheck
from talegloss.ai.voice_markup import MarkupStream, Say
from talegloss.learning.memory import same_fact
from tests.conftest import CANNED, bearer
from tests.test_voice_tutor import _stream_calls, _turn


def start(client, h, **body):
    r = client.post("/api/tutor/conversations", json=body, headers=h)
    assert r.status_code == 201, r.text
    return r.json()["id"]


def write(client, h, conv, text):
    url = f"/api/tutor/conversations/{conv}/messages"
    r = client.post(url, json={"content": text}, headers=h)
    assert r.status_code == 200, r.text
    return r.json()


def texts(call):
    return [
        m["content"] if isinstance(m["content"], str) else m["content"][0]["text"]
        for m in call["messages"]
    ]


# ---------- spoken commands ----------


@pytest.mark.parametrize(
    "said, last, kind",
    [
        ("Perdón", "¿Cómo se dice sorry?", None),
        ("Normal.", "¿Cómo estuvo tu día?", None),
        ("Como.", "¿Qué haces a las dos?", None),
        ("Despacio.", "Maneja despacio.", None),
        ("Otra vez", "Dilo otra vez, por favor.", None),
        ("Otra vez", "¿Con todo?", "repeat"),
        ("Más despacio", "¿Con todo?", "slower"),
        ("Hold on", "¿Con todo?", "wait"),
        ("Despacio", "Dos tacos.", "slower"),
        ("Perdón", "", "repeat"),
        ("Come", "", None),
    ],
)
def test_an_answer_is_not_taken_for_a_command(said, last, kind):
    assert voice_commands.classify(said, "es-MX", last) == kind


def test_a_one_word_answer_reaches_the_tutor(ai_client, ai_owner, fake_claude):
    h = bearer(ai_owner)
    conv = start(ai_client, h)
    fake_claude.stream_pieces = ["<t>¿Cómo dices sorry?</t><en>How do you say sorry?</en>"]
    _turn(ai_client, h, conv, "hola")
    _turn(ai_client, h, conv, "Perdón")
    assert len(_stream_calls(fake_claude)) == 2


# ---------- history ----------


def test_silent_turns_leave_no_empty_messages(ai_client, ai_owner, fake_claude):
    h = bearer(ai_owner)
    conv = start(ai_client, h)
    fake_claude.stream_pieces = ["<wait/>"]
    events = _turn(ai_client, h, conv, "espera tantito que estoy pensando la respuesta")
    assert events[-1] == ("done", {"message": None})
    fake_claude.stream_pieces = []
    assert _turn(ai_client, h, conv, "hola que tal")[-1][0] == "error"
    fake_claude.stream_pieces = ["<t>Hola.</t>"]
    _turn(ai_client, h, conv, "sigo aqui")
    write(ai_client, h, conv, "ok")
    detail = ai_client.get(f"/api/tutor/conversations/{conv}", headers=h).json()
    assert all(m["content"].strip() for m in detail["messages"])
    for call in (_stream_calls(fake_claude)[-1], fake_claude.calls[-1]):
        assert all(t.strip() for t in texts(call))


def test_a_long_talk_keeps_a_cacheable_start(ai_client, ai_owner, fake_claude):
    h = bearer(ai_owner)
    conv = start(ai_client, h)
    for i in range(35):
        fake_claude.stream_pieces = [f"<t>linea {i}</t>"]
        _turn(ai_client, h, conv, f"digo {i}")
    sent = [texts(c)[:-1] for c in _stream_calls(fake_claude)]
    moved = sum(b[: len(a)] != a for a, b in zip(sent, sent[1:], strict=False))
    assert moved == 2 and max(map(len, sent)) == 40 and len(sent[-1]) >= 20
    assert all(s[0].startswith("digo") for s in sent[1:])


# ---------- cards ----------


def words(*terms):
    return VoiceCheck(
        corrections=[],
        new_vocabulary=[
            VocabItem(text=t, lemma="", part_of_speech="", meaning="x", notes="") for t in terms
        ],
    )


def test_voice_cards_are_few_and_really_said(ai_client, ai_owner, fake_claude, monkeypatch):
    h = bearer(ai_owner)
    conv = start(ai_client, h)
    fake_claude.stream_pieces = ["<t>Uno dos tres.</t>"]
    monkeypatch.setitem(CANNED, VoiceCheck, words("inventada", "Uno", "dos", "tres"))
    added = dict(_turn(ai_client, h, conv, "hola amigo"))["feedback"]["cards_added"]
    assert added == ["Uno", "dos"]
    check = [c for c in fake_claude.calls if c.get("output_format") is VoiceCheck][-1]
    assert check["thinking"] == {"type": "disabled"}
    for i in range(10):
        fake_claude.stream_pieces = [f"<t>a{i} b{i}</t>"]
        monkeypatch.setitem(CANNED, VoiceCheck, words(f"a{i}", f"b{i}"))
        _turn(ai_client, h, conv, f"hola {i}")
    assert len(ai_client.get("/api/vocabulary", headers=h).json()) == 12


# ---------- speech ----------


def test_abbreviations_do_not_split_a_line():
    p = MarkupStream("es-MX")
    out = p.feed("<t>Buenos días, Sr. García. ¿Cómo está?</t> Mr. Smith is here. Yes. ")
    assert [e.text for e in out + p.finish() if isinstance(e, Say)] == [
        "Buenos días, Sr. García.",
        "¿Cómo está?",
        "Mr. Smith is here.",
        "Yes.",
    ]


# ---------- connections ----------


def test_no_database_connection_is_held_while_the_ai_answers(ai_client, ai_owner, fake_claude):
    h = bearer(ai_owner)
    held, out = [], set()
    pool = ai_client.app.state.engine.sync_engine.pool
    event.listen(pool, "checkout", lambda _dbapi, record, _proxy: out.add(id(record)))
    event.listen(pool, "checkin", lambda _dbapi, record: out.discard(id(record)))
    for ns in (fake_claude.messages, fake_claude.beta.messages):
        quick = ns.parse

        async def parse(_quick=quick, **kwargs):
            held.append(len(out))
            return await _quick(**kwargs)

        ns.parse = parse
    conv = start(ai_client, h)
    write(ai_client, h, conv, "yo es Ana")
    _turn(ai_client, h, conv, "hola amigo")
    ai_client.post("/api/translate", json={"text": "hola"}, headers=h)
    assert len(held) == 3 and set(held) == {0}


# ---------- new features ----------


def test_a_message_is_translated_once(ai_client, ai_owner, fake_claude):
    CANNED[QuickTranslation] = QuickTranslation(translation="Cool! And you?", note="")
    h = bearer(ai_owner)
    conv = start(ai_client, h)
    m = write(ai_client, h, conv, "hola")
    for _ in range(2):
        url = f"/api/tutor/conversations/{conv}/messages/{m['id']}/translate"
        assert ai_client.post(url, headers=h).json() == {"translation": "Cool! And you?"}
    assert sum(c.get("output_format") is QuickTranslation for c in fake_claude.calls) == 1
    detail = ai_client.get(f"/api/tutor/conversations/{conv}", headers=h).json()
    shown = detail["messages"][1]
    assert shown["translation"] == "Cool! And you?" and shown["corrections"] == m["corrections"]
    other = start(ai_client, h)
    url = f"/api/tutor/conversations/{other}/messages/{m['id']}/translate"
    assert ai_client.post(url, headers=h).status_code == 404


def test_practising_past_mistakes(ai_client, ai_owner, fake_claude):
    h = bearer(ai_owner)
    write(ai_client, h, start(ai_client, h), "yo es Ana")
    _turn(ai_client, h, start(ai_client, h, scenario="mistakes"), "listo, empecemos")
    note = _stream_calls(fake_claude)[-1]["messages"][-1]["content"]
    assert "past mistakes" in note and "yo es → yo soy" in note


# ---------- memory ----------


@pytest.mark.parametrize(
    "a, b, same",
    [
        ("works as a nurse", "is a nurse", True),
        ("has a dog called Toby", "has a dog named Toby.", True),
        ("lives in Berlin", "lives in Munich", False),
        ("has a sister", "has a brother", False),
        ("sister is a nurse", "is a nurse", False),
        ("likes spicy food", "doesn't like spicy food", False),
        ("二人の子供がいる", "犬がいる", False),
    ],
)
def test_the_same_fact_in_other_words(a, b, same):
    assert same_fact(a, b) is same


def test_facts_are_kept_once_and_shared_by_languages(ai_client, ai_owner, fake_claude, monkeypatch):
    h = bearer(ai_owner)

    def say(language, *facts):
        check = VoiceCheck(corrections=[], new_vocabulary=[], learner_facts=list(facts))
        monkeypatch.setitem(CANNED, VoiceCheck, check)
        _turn(ai_client, h, start(ai_client, h, language=language), "hola amigo")

    def facts(language):
        rows = ai_client.get("/api/memory", params={"language": language}, headers=h).json()
        return [(m["text"], m["times"]) for m in rows if m["kind"] == "fact"]

    say("es-MX", "has a dog called Toby")
    say("de-DE", "has a dog named Toby")
    assert facts("es-MX") == facts("de-DE") == [("has a dog called Toby", 2)]
    say("de-DE")
    assert "Toby" in _stream_calls(fake_claude)[-1]["messages"][-1]["content"]
    check = [c for c in fake_claude.calls if c.get("output_format") is VoiceCheck][-1]
    assert "Already known about the learner: has a dog called Toby" in texts(check)[0]


# ---------- evals ----------


def test_evals_send_what_the_routes_send(ai_client, ai_owner, fake_claude):
    from talegloss.evals.__main__ import cases

    by_purpose = {c.purpose: c.request for c in cases() if c.language == "es-MX"}
    h = bearer(ai_owner)
    ai_client.post("/api/translate", json={"text": "hola"}, headers=h)
    sent, wanted = fake_claude.calls[-1], by_purpose["translate"]
    assert sent["system"][0]["text"] == wanted["system"]
    assert sent["max_tokens"] == wanted["max_tokens"]
    _turn(ai_client, h, start(ai_client, h), "hola amigo")
    sent, wanted = _stream_calls(fake_claude)[-1], by_purpose["tutor.voice"]
    assert texts(sent)[-1].startswith("[Session\n")
    assert wanted["messages"][-1]["content"].startswith("[Session\n")
    assert sent["max_tokens"] == wanted["max_tokens"]


def test_evals_check_that_a_voice_reply_can_be_spoken():
    from talegloss.evals.__main__ import voice_problems

    good = ["<t>¿Con todo?</t><en>With everything?</en> Toppings.", "<wait/>"]
    assert [voice_problems(g, "es-MX") for g in good] == [[], []]
    for bad in (
        "With everything?",
        "<t>¿Con todo?</t> Toppings.",
        "<t>¿Con todo?<en>With everything?</en>",
        "<b>x</b><t>Hola</t><en>Hi</en>",
        "<wait/><t>Hola</t><en>Hi</en>",
    ):
        assert voice_problems(bad, "es-MX"), bad
