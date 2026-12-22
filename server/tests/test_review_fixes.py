"""Reviews, activity, progress and lessons: one test per bug found in the review."""

import uuid
from concurrent.futures import ThreadPoolExecutor
from datetime import UTC, datetime, timedelta

import pytest
from sqlalchemy import create_engine, select, update

from talegloss.db.models import VocabularyItem
from talegloss.learning import course as C
from talegloss.learning.srs import Card, _Middle, review, waited
from tests.conftest import CANNED, bearer
from tests.test_learn import LESSON, NOW, OUTLINE, save


def db(settings, statement):
    engine = create_engine(settings.database_url.replace("+aiosqlite", ""))
    with engine.begin() as c:
        out = c.execute(statement)
        rows = out.all() if out.returns_rows else None
    engine.dispose()
    return rows


def rate(client, h, item, rating=3, **extra):
    r = client.post(f"/api/review/{item}", json={"rating": rating, **extra}, headers=h)
    assert r.status_code == 200, r.text
    return r.json()


def queue(client, h, **params):
    return client.get("/api/review", params=params, headers=h).json()


# ---------- the schedule ----------


def test_relearning_after_a_slip_does_not_start_from_zero():
    lapsed = review(Card("review", 170.0, 5.0, 9, 0), 1, NOW, _Middle())
    assert lapsed.card.state == "learning"
    back = review(lapsed.card, 3, NOW, _Middle())
    assert back.interval_days == pytest.approx(51)
    # A card that never got anywhere still starts at a day.
    assert review(Card("learning", 0, 5, 1, 0), 3, NOW, _Middle()).interval_days == 1


def test_early_practice_lengthens_the_wait_less():
    last, due = NOW, NOW + timedelta(days=10)
    assert waited(last, due, NOW + timedelta(days=1)) == pytest.approx(0.1)
    assert waited(last, due, due) == waited(None, due, NOW) == 1
    card = Card("review", 10.0, 5.0, 3, 0)
    early = review(card, 3, NOW, _Middle(), 0.1).interval_days
    on_time = review(card, 3, NOW, _Middle()).interval_days
    assert 10 < early < 12 < on_time


# ---------- what a session holds ----------


def test_new_words_per_day_count_whatever_the_rating(client, owner):
    h = bearer(owner)
    for i in range(40):
        save(client, h, f"p{i}")
    seen = 0
    while cards := queue(client, h)["cards"]:
        for c in cards:
            rate(client, h, c["id"], 3)
            seen += 1
    assert seen == 15


def test_slipped_words_do_not_use_up_new_ones(client, owner):
    h = bearer(owner)
    ids = [save(client, h, f"p{i}")["id"] for i in range(20)]
    rate(client, h, ids[0], 3)
    for _ in range(3):
        rate(client, h, ids[0], 1)
    assert queue(client, h)["new_available"] == 14


def test_words_picked_by_hand_come_first(client, owner):
    h = bearer(owner)
    for i in range(20):
        client.post(
            "/api/vocabulary",
            json={"language": "es-MX", "term": f"auto{i}", "source_type": "voice"},
            headers=h,
        )
    save(client, h, "elegida")
    assert queue(client, h)["cards"][0]["term"] == "elegida"


def test_known_words_come_back_when_due(client, owner, settings):
    h = bearer(owner)
    item = save(client, h, "x")["id"]
    past = datetime.now(UTC) - timedelta(days=1)
    db(
        settings,
        update(VocabularyItem).values(
            state="known", stability=200, difficulty=5, due_at=past, introduced_at=past
        ),
    )
    assert [c["id"] for c in queue(client, h)["cards"]] == [item]
    due = {p["language"]: p["due"] for p in client.get("/api/me", headers=h).json()["languages"]}
    assert due["es-MX"] == 1
    p = client.get("/api/progress", headers=h).json()
    assert p["reviews_due"] == 1 and p["words_known"] == 1


def test_practise_ahead_only_when_nothing_is_due(client, owner):
    h = bearer(owner)
    a, b = save(client, h, "a")["id"], save(client, h, "b")["id"]
    assert queue(client, h, ahead=True)["ahead"] is False  # new words are waiting
    rate(client, h, a, 4)
    rate(client, h, b, 3)
    assert queue(client, h) == {"cards": [], "due_total": 0, "new_available": 0, "ahead": False}
    q = queue(client, h, ahead=True)
    assert q["ahead"] is True and [c["id"] for c in q["cards"]] == [b, a]  # soonest first


# ---------- the same rating twice, and undo ----------


def test_a_rating_sent_twice_counts_once(client, owner):
    h = bearer(owner)
    item = save(client, h, "x")["id"]
    first = rate(client, h, item, 3, client_id="r1")
    assert rate(client, h, item, 3, client_id="r1") == first
    p = client.get("/api/progress", headers=h).json()
    assert p["today_xp"] == 1 and p["last_7_days"][-1]["reviews"] == 1


def test_undo_puts_the_card_back(client, owner, settings):
    h = bearer(owner)
    item = save(client, h, "x")["id"]
    rate(client, h, item, 3, client_id="r1")
    before = db(settings, select(VocabularyItem))
    rate(client, h, item, 1, client_id="r2")

    def undo(client_id):
        return client.post("/api/review/undo", json={"client_id": client_id}, headers=h)

    assert undo("r1").status_code == 409  # rated again since
    r = undo("r2")
    assert r.status_code == 200 and r.json()["id"] == item and r.json()["state"] == "review"
    assert db(settings, select(VocabularyItem)) == before
    assert undo("r2").status_code == 200  # a repeated undo changes nothing
    assert client.get("/api/progress", headers=h).json()["today_xp"] == 1
    # The undone rating, resent late, stays undone.
    rate(client, h, item, 1, client_id="r2")
    assert db(settings, select(VocabularyItem)) == before
    # And the first one can be undone too: the word is new again, and doesn't use up the day.
    assert undo("r1").json()["state"] == "new"
    assert queue(client, h)["new_available"] == 1
    assert undo("nope").status_code == 404


# ---------- activity and progress ----------


def test_small_reads_add_up(client, owner):
    h = bearer(owner)
    for _ in range(5):
        client.post("/api/activity", json={"words_read": 60, "seconds_listened": 100}, headers=h)
    assert client.get("/api/progress", headers=h).json()["today_xp"] == 3 + 1


@pytest.mark.parametrize("zone", ["../x", "America", "/etc/passwd", "Nowhere/City", "\\x"])
def test_odd_time_zones_mean_utc(client, owner, zone):
    h = {**bearer(owner), "X-Timezone": zone}
    assert client.get("/api/progress", headers=h).status_code == 200
    assert client.get("/api/review", headers=h).status_code == 200


def test_every_saved_word_is_listed_and_counted(client, owner):
    h = bearer(owner)
    for i in range(5):
        save(client, h, f"p{i}")
    r = client.get("/api/vocabulary?limit=2&offset=4", headers=h)
    assert len(r.json()) == 1 and r.headers["X-Total-Count"] == "5"
    blank = {"language": "es-MX", "term": "  "}
    assert client.post("/api/vocabulary", json=blank, headers=h).status_code == 422


# ---------- lessons ----------


@pytest.fixture
def course(ai_client, ai_owner, fake_claude):
    CANNED[C.Outline], CANNED[C.LessonContent] = OUTLINE, LESSON
    CANNED[C.AnswerCheck] = C.AnswerCheck(correct=True, feedback="Fine.")
    return ai_client, bearer(ai_owner), fake_claude


def written(fake):
    return sum(1 for c in fake.calls if c.get("output_format") is C.LessonContent)


def test_progress_is_per_language(course):
    client, h, _ = course
    lesson = client.get("/api/lessons/es-MX/A1/0/0", headers=h).json()
    url = f"/api/lessons/{lesson['id']}/complete"
    client.post(url, json={"correct": 9, "total": 10}, headers=h)

    def done(**params):
        return client.get("/api/progress", params=params, headers=h).json()["lessons_completed"]

    assert (done(language="es-MX"), done(language="de-DE"), done()) == (1, 0, 1)


def test_lessons_that_cannot_exist_cost_nothing(course):
    client, h, fake = course
    for path in ("es-MX/A1/-1/-1", "es-MX/A1/0/-1", "xx-XX/A1/0/0", "es-MX/Z9/0/0"):
        assert client.get(f"/api/lessons/{path}", headers=h).status_code in (404, 422)
    assert fake.calls == []


def exercise(**changes):
    base = {
        "type": "choose_translation",
        "instruction": "i",
        "target": "hola",
        "english": "hello",
        "options": ["hello", "cat", "dog", "car"],
        "answer": "hello",
        "accepted": [],
        "pairs": [],
        "explanation": "",
    }
    return C.Exercise(**{**base, **changes})


def test_exercises_nobody_can_answer_are_dropped():
    pair = C.Pair(target="a", english="b")
    bad = [
        exercise(answer="goodbye"),
        exercise(type="fill_gap", target="no gap here"),
        exercise(type="build_sentence", answer="Me da dos", options=["Me", "dos", "tres"]),
        exercise(type="match_pairs", pairs=[pair]),
        exercise(type="match_pairs", pairs=[pair, pair]),
        exercise(type="listen_type", answer=" "),
    ]
    assert [C.usable(e) for e in bad] == [None] * len(bad)
    good = [
        exercise(answer="Hello"),  # the option differs only in case: use the option
        exercise(type="fill_gap", target="___ da", options=["Me", "Te"], answer="Me"),
        exercise(type="build_sentence", answer="Me da dos.", options=["dos", "Me", "da", "tres"]),
        # Written without spaces, with tiles that overlap.
        exercise(
            type="build_sentence", answer="水をください。", options=["ください", "水", "を", "水を"]
        ),
        exercise(type="match_pairs", pairs=[pair, C.Pair(target="c", english="d")]),
    ]
    fixed = [C.usable(e) for e in good]
    assert None not in fixed and fixed[0].answer == "hello"


def test_one_bad_reason_does_not_cost_the_lesson():
    reasons = [
        {"option": "cat", "reason": "An animal."},
        {"option": "hello", "reason": "This is the right one."},
        {"option": "bird", "reason": "Not an option."},
    ]
    ex = C.usable(exercise(wrong_option_reasons=reasons))
    assert [r.option for r in ex.wrong_option_reasons] == ["cat"]


def test_a_lesson_can_be_written_again(course):
    client, h, fake = course
    lesson = client.get("/api/lessons/es-MX/A1/0/0", headers=h).json()
    CANNED[C.LessonContent] = LESSON.model_copy(update={"title": "Better"})
    r = client.post(f"/api/lessons/{lesson['id']}/regenerate", headers=h)
    assert r.status_code == 200
    assert r.json()["id"] == lesson["id"] and r.json()["content"]["title"] == "Better"
    now = client.get("/api/lessons/es-MX/A1/0/0", headers=h).json()
    assert now["content"]["title"] == "Better" and written(fake) == 2
    r = client.post(f"/api/lessons/{uuid.uuid4()}/regenerate", headers=h)
    assert r.status_code == 404


def test_approved_answers_are_remembered_and_free(course):
    client, h, fake = course
    lesson = client.get("/api/lessons/es-MX/A1/0/0", headers=h).json()
    url = f"/api/lessons/{lesson['id']}/check"

    def check(answer):
        r = client.post(url, json={"exercise": 0, "answer": answer}, headers=h)
        return r.json()["correct"]

    def asked():
        return [c for c in fake.calls if c.get("output_format") is C.AnswerCheck]

    assert check("me da dos tacos por favor") and asked() == []  # only punctuation differs
    assert check("Dame dos tacos") and len(asked()) == 1
    assert check("dame dos tacos!") and len(asked()) == 1
    # Thinking is off: with it, 500 tokens could run out before the answer.
    assert asked()[0]["thinking"] == {"type": "disabled"}
    again = client.get("/api/lessons/es-MX/A1/0/0", headers=h).json()
    assert again["content"]["exercises"][0]["accepted"] == ["Dame dos tacos"]


def test_finishing_a_lesson_twice_at_once_is_fine(course):
    client, h, _ = course
    lesson = client.get("/api/lessons/es-MX/A1/0/0", headers=h).json()
    url = f"/api/lessons/{lesson['id']}/complete"

    def finish(_):
        return client.post(url, json={"correct": 1, "total": 1}, headers=h).status_code

    with ThreadPoolExecutor(3) as pool:
        assert list(pool.map(finish, range(3))) == [200] * 3
