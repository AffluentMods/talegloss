"""The live voice tutor: bilingual markup, spoken commands and session state.

These are the regression cases from real lessons: "más despacio" must repeat the same phrase
really slower, "otra vez" must repeat it, "hold on" must wait, English must be spoken by an
English voice, and the tutor must keep track of the exercise.
"""

import json

from talegloss.ai import voice_commands
from talegloss.ai.prompts import tutor_system, voice_system
from talegloss.ai.voice_markup import Control, MarkupStream, Say, strip_markup, to_markup
from talegloss.languages import LANGUAGES
from tests.conftest import bearer

# -- the markup parser ------------------------------------------------------------------------


def _parse(text: str, chunk: int | None = None):
    p = MarkupStream()
    out = []
    pieces = [text] if chunk is None else [text[i : i + chunk] for i in range(0, len(text), chunk)]
    for piece in pieces:
        out += p.feed(piece)
    out += p.finish()
    return p, out


def test_markup_splits_english_and_target_speech():
    p, out = _parse(
        'Todo means everything. <t>¿Con todo?</t> Try saying it: <t pace="slow">con todo, por favor</t>.'
    )
    says = [e for e in out if isinstance(e, Say)]
    assert [(s.lang, s.text, s.pace) for s in says] == [
        ("native", "Todo means everything.", None),
        ("target", "¿Con todo?", None),
        ("native", "Try saying it:", None),
        ("target", "con todo, por favor", "slow"),
    ]
    assert p.plain_text == "Todo means everything. ¿Con todo? Try saying it: con todo, por favor."


def test_translations_are_shown_under_their_line_and_not_spoken():
    p, out = _parse(
        "<t>二人です。</t><en>It's two people.</en> Futari is the reading. "
        "<t>いらっしゃいませ。</t><en>Welcome.</en>",
        chunk=3,
    )
    says = [(e.lang, e.text) for e in out if isinstance(e, Say)]
    assert says == [
        ("target", "二人です。"),
        ("translation", "It's two people."),
        ("native", "Futari is the reading."),
        ("target", "いらっしゃいませ。"),
        ("translation", "Welcome."),
    ]
    # The plain reply is what was said and the notes; translations live with their lines.
    assert p.plain_text == "二人です。 Futari is the reading. いらっしゃいませ。"
    assert to_markup([s for s in p.says if s.lang != "native"]).count("<en>") == 2
    assert strip_markup(p.marked_text) == "二人です。 Futari is the reading. いらっしゃいませ。"


def test_markup_survives_any_chunking():
    text = (
        '<speed value="slow"/><exercise>Ordering tacos: vendor asked ¿con todo?</exercise>'
        "Almost. <t>Quiero la roja.</t> Salsa is feminine, so roja ends in A."
    )
    whole = _parse(text)[1]
    for size in (1, 2, 3, 7):
        assert _parse(text, size)[1] == whole
    controls = [e for e in whole if isinstance(e, Control)]
    assert controls == [
        Control("speed", "slow"),
        Control("exercise", "Ordering tacos: vendor asked ¿con todo?"),
    ]
    # The exercise note is never spoken or shown.
    assert "Ordering" not in _parse(text)[0].plain_text


def test_markup_controls_and_paces():
    _, out = _parse(
        '<save term="incluye" meaning="it includes"/><corrections value="none"/>'
        '<t pace="syllables">in·clu·ye</t> <t pace="words">¿Qué incluye todo?</t>'
    )
    assert Control("save", "incluye", {"meaning": "it includes"}) in out
    assert Control("corrections", "none") in out
    says = [e for e in out if isinstance(e, Say)]
    assert [(s.text, s.pace) for s in says] == [
        ("in·clu·ye", "syllables"),
        ("¿Qué incluye todo?", "words"),
    ]


def test_untagged_non_latin_text_goes_to_the_target_voice():
    _, out = _parse("It means thank you. ありがとう。")
    says = [e for e in out if isinstance(e, Say)]
    assert [(s.lang, s.text) for s in says] == [
        ("native", "It means thank you."),
        ("target", "ありがとう。"),
    ]


def test_a_note_that_mentions_a_target_word_stays_a_note():
    # From a real reply: spoken by the Japanese voice, this read English out in Japanese.
    _, out = _parse("を marks the thing you want. You can also say just コーヒー、お願いします.")
    assert [e.lang for e in out if isinstance(e, Say)] == ["native", "native"]


def test_stray_angle_brackets_and_unknown_tags_are_not_spoken():
    p, out = _parse("Use <b>tú</b> with friends, and 3 < 5 always.")
    assert "<b>" not in p.plain_text and "3 < 5" in p.plain_text


def test_single_quoted_attributes_are_understood():
    _, out = _parse("Listen: <t pace='slow'>¿Con todo?</t> <speed value='slower'/>")
    says = [e for e in out if isinstance(e, Say)]
    assert [(s.text, s.lang, s.pace) for s in says][-1] == ("¿Con todo?", "target", "slow")
    assert Control("speed", "slower") in out
    assert all("<" not in s.text for s in says)


def test_stray_angle_bracket_does_not_swallow_the_next_tag():
    text = "So 3 < 5 and <t>hola</t> means hello."
    for size in (None, 1, 2, 5):
        p, out = _parse(text, size)
        says = [e for e in out if isinstance(e, Say)]
        assert ("hola", "target") in [(s.text, s.lang) for s in says]
        assert "3 < 5" in p.plain_text and "<t>" not in p.plain_text


def test_markup_round_trip_helpers():
    segs = [Say("Again:", "native"), Say("¿Con todo?", "target", "slow")]
    marked = to_markup(segs)
    assert marked == 'Again: <t pace="slow">¿Con todo?</t>'
    assert strip_markup(marked + "<exercise>note</exercise>") == "Again: ¿Con todo?"


# -- spoken commands ----------------------------------------------------------------------------


def test_commands_are_recognised_only_when_alone():
    c = voice_commands.classify
    assert c("Más despacio.") == "slower"
    assert c("más despacio por favor") == "slower"
    assert c("Speak slower please") == "slower"
    assert c("¿Cómo?") == "repeat"
    assert c("Otra vez") == "repeat"
    assert c("say it again") == "repeat"
    assert c("One word at a time") == "words"
    assert c("I'm thinking, hold on") == "wait"
    assert c("hold on, otra vez") is None  # two different asks: the tutor sorts it out
    assert c("Hold on") == "wait"
    assert c("un momento") == "wait"
    assert c("Say it normally") == "normal"
    assert c("más despacio y qué significa incluye") is None
    assert c("¿Qué significa incluye?") is None
    assert c("otra vez otra vez") == "repeat"


def test_speed_steps():
    assert voice_commands.step("normal", 1) == "slow"
    assert voice_commands.step("slow", 1) == "slower"
    assert voice_commands.step("slower", 1) == "slower"
    assert voice_commands.step("slower", -1) == "slow"


# -- prompts ------------------------------------------------------------------------------------


def test_voice_prompt_is_bilingual_and_never_wraps_up():
    s = voice_system(LANGUAGES["es-MX"])
    assert "The learner hears only Spanish" in s and "English is never spoken" in s
    assert "<t>" in s and "<en>" in s and "<speed" in s and "<wait/>" in s
    assert "Never ask whether they want to stop" in s
    assert "{" not in s  # every placeholder filled in
    de = voice_system(LANGUAGES["de-DE"])
    assert "German" in de


def test_text_tutor_no_longer_replies_only_in_the_target_language():
    s = tutor_system(LANGUAGES["es-MX"])
    assert "Reply mostly in" not in s
    assert "A1: explain, instruct and help in English" in s


# -- the voice endpoint -------------------------------------------------------------------------


def _events(body: str) -> list[tuple[str, dict]]:
    out = []
    for block in body.strip().split("\n\n"):
        lines = dict(line.split(": ", 1) for line in block.splitlines())
        out.append((lines["event"], json.loads(lines["data"])))
    return out


def _turn(client, h, conv_id, content, **extra):
    r = client.post(
        f"/api/tutor/conversations/{conv_id}/voice", json={"content": content, **extra}, headers=h
    )
    assert r.status_code == 200, r.text
    return _events(r.text)


def _stream_calls(fake):
    return [c for c in fake.calls if "output_format" not in c]


TACO_REPLY = [
    "<exercise>Ordering tacos: vendor asked ¿qué incluye todo?</exercise>",
    "Todo means everything. ",
    "<t>¿Qué incluye todo?</t>",
    " Now you try.",
]


def test_voice_turn_speaks_english_and_spanish_with_the_right_voices(
    ai_client, ai_owner, fake_claude
):
    h = bearer(ai_owner)
    conv = ai_client.post(
        "/api/tutor/conversations", json={"scenario": "restaurant"}, headers=h
    ).json()
    fake_claude.stream_pieces = TACO_REPLY
    events = _turn(ai_client, h, conv["id"], "what does todo mean")
    says = [d for k, d in events if k == "say"]
    assert [(s["lang"], s["text"]) for s in says] == [
        ("native", "Todo means everything."),
        ("target", "¿Qué incluye todo?"),
        ("native", "Now you try."),
    ]
    assert dict(events)["reply"]["text"] == "Todo means everything. ¿Qué incluye todo? Now you try."
    # The exercise note is private: never sent to the phone.
    assert not any(d.get("kind") == "exercise" for k, d in events if k == "control")

    # The text chat shows the plain reply; the tutor sees its own markup in the history.
    detail = ai_client.get(f"/api/tutor/conversations/{conv['id']}", headers=h).json()
    assert (
        detail["messages"][1]["content"] == "Todo means everything. ¿Qué incluye todo? Now you try."
    )

    # Next turn: the session note carries the exercise and the last Spanish line.
    fake_claude.stream_pieces = ["Right. <t>¿Con todo?</t>"]
    _turn(ai_client, h, conv["id"], "sí con todo")
    last = _stream_calls(fake_claude)[-1]["messages"]
    # The history keeps the markup, and its end is cached for the next turn.
    end = last[-2]["content"][0]
    assert "<t>¿Qué incluye todo?</t>" in end["text"]
    assert end["cache_control"] == {"type": "ephemeral"}
    # Live talk skips thinking where it can, for a quick first word.
    call = _stream_calls(fake_claude)[-1]
    assert call["output_config"] == {"effort": "low"}
    assert call["thinking"] == {"type": "between_tools"}
    note = last[-1]["content"]
    assert "Current exercise: Ordering tacos: vendor asked ¿qué incluye todo?" in note
    assert "Your last Spanish (Mexico) line: ¿Qué incluye todo?" in note
    assert "level A1" in note


def test_mas_despacio_repeats_the_same_phrase_slower_without_asking_claude(
    ai_client, ai_owner, fake_claude
):
    h = bearer(ai_owner)
    conv = ai_client.post(
        "/api/tutor/conversations", json={"scenario": "restaurant"}, headers=h
    ).json()
    fake_claude.stream_pieces = TACO_REPLY
    _turn(ai_client, h, conv["id"], "what does todo mean")
    calls = len(fake_claude.calls)

    events = _turn(ai_client, h, conv["id"], "Más despacio")
    assert len(fake_claude.calls) == calls  # answered without Claude
    assert ("control", {"kind": "speed", "value": "slow"}) in events
    says = [d for k, d in events if k == "say"]
    assert says == [{"text": "¿Qué incluye todo?", "lang": "target", "pace": None}]

    # Slower again from "slow": the slowest speed.
    events = _turn(ai_client, h, conv["id"], "más despacio", speed="slow")
    assert ("control", {"kind": "speed", "value": "slower"}) in events
    # And again at the slowest: one word at a time.
    events = _turn(ai_client, h, conv["id"], "más despacio", speed="slower")
    assert [d["pace"] for k, d in events if k == "say"] == ["words"]

    # "Otra vez" repeats the phrase, not the repeat.
    events = _turn(ai_client, h, conv["id"], "otra vez", speed="slower")
    assert [d["text"] for k, d in events if k == "say"] == ["¿Qué incluye todo?"]

    # "Word by word" uses the word pace.
    events = _turn(ai_client, h, conv["id"], "word by word")
    assert [d["pace"] for k, d in events if k == "say"] == ["words"]
    assert len(fake_claude.calls) == calls

    # The speed is remembered for the next real turn.
    fake_claude.stream_pieces = ["<t>¿Con todo?</t>"]
    _turn(ai_client, h, conv["id"], "sí")
    assert "Speaking speed: slower" in _stream_calls(fake_claude)[-1]["messages"][-1]["content"]


def test_hold_on_waits_and_stores_nothing(ai_client, ai_owner, fake_claude):
    h = bearer(ai_owner)
    conv = ai_client.post("/api/tutor/conversations", json={}, headers=h).json()
    events = _turn(ai_client, h, conv["id"], "Hold on")
    assert events[0] == ("control", {"kind": "wait", "value": ""})
    assert not [e for e in events if e[0] == "say"]
    assert fake_claude.calls == []
    detail = ai_client.get(f"/api/tutor/conversations/{conv['id']}", headers=h).json()
    assert detail["messages"] == []


def test_repeat_with_nothing_said_yet_goes_to_the_tutor(ai_client, ai_owner, fake_claude):
    h = bearer(ai_owner)
    conv = ai_client.post("/api/tutor/conversations", json={}, headers=h).json()
    fake_claude.stream_pieces = ["Sure. <t>¡Hola!</t>"]
    _turn(ai_client, h, conv["id"], "otra vez")
    assert len(_stream_calls(fake_claude)) == 1


def test_tutor_controls_change_speed_corrections_and_save_cards(ai_client, ai_owner, fake_claude):
    h = bearer(ai_owner)
    conv = ai_client.post("/api/tutor/conversations", json={}, headers=h).json()
    fake_claude.stream_pieces = [
        '<speed value="slower"/><corrections value="none"/>',
        '<save term="incluye" meaning="it includes"/>Saved. <t pace="syllables">in·clu·ye</t>',
    ]
    events = _turn(ai_client, h, conv["id"], "save incluye, stop correcting me and slow down")
    controls = [d for k, d in events if k == "control"]
    assert {"kind": "speed", "value": "slower"} in controls
    assert {"kind": "corrections", "value": "none"} in controls
    assert dict(events)["feedback"]["cards_added"][0] == "incluye"
    words = ai_client.get("/api/vocabulary", headers=h).json()
    assert any(w["term"] == "incluye" and w["source_type"] == "voice" for w in words)
    detail = ai_client.get(f"/api/tutor/conversations/{conv['id']}", headers=h).json()
    assert detail["correction_mode"] == "none"


def test_low_recognition_confidence_means_no_corrections(ai_client, ai_owner, fake_claude):
    h = bearer(ai_owner)
    conv = ai_client.post(
        "/api/tutor/conversations", json={"correction_mode": "every"}, headers=h
    ).json()
    events = _turn(ai_client, h, conv["id"], "hola yo es Ana", confidence=0.3)
    assert dict(events)["feedback"]["corrections"] == []
    note = _stream_calls(fake_claude)[-1]["messages"][-1]["content"]
    assert "confidence: low" in note


def test_repeat_means_the_last_spanish_line(ai_client, ai_owner, fake_claude):
    h = bearer(ai_owner)
    conv = ai_client.post("/api/tutor/conversations", json={}, headers=h).json()
    fake_claude.stream_pieces = [
        "A vendor says <t>¡Buenas!</t> Now order: <t>Dos tacos, por favor.</t> <t>¿Con todo?</t>"
    ]
    _turn(ai_client, h, conv["id"], "how do I order")
    events = _turn(ai_client, h, conv["id"], "otra vez")
    assert [d["text"] for k, d in events if k == "say"] == ["Dos tacos, por favor.", "¿Con todo?"]


def test_repeat_keeps_the_translation_with_its_line(ai_client, ai_owner, fake_claude):
    h = bearer(ai_owner)
    conv = ai_client.post("/api/tutor/conversations", json={}, headers=h).json()
    fake_claude.stream_pieces = [
        "<t>¿Con todo?</t><en>With everything?</en> They mean all the toppings."
    ]
    _turn(ai_client, h, conv["id"], "what do they ask")
    events = _turn(ai_client, h, conv["id"], "otra vez")
    says = [(d["lang"], d["text"]) for k, d in events if k == "say"]
    assert says == [("target", "¿Con todo?"), ("translation", "With everything?")]
    assert dict(events)["reply"]["text"] == "¿Con todo?"
