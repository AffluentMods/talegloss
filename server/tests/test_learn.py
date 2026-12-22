import random
from datetime import UTC, datetime, timedelta

import pytest

from talegloss.learning.course import Exercise, LessonContent, LessonPlan, Outline, Pair, UnitPlan
from talegloss.learning.srs import Card, review
from tests.conftest import CANNED, bearer

NOW = datetime(2026, 12, 1, 12, tzinfo=UTC)


def rng():
    return random.Random(1)


# ---------- scheduler ----------


def test_new_card_learning_steps_then_graduates():
    c = Card("new", 0, 0, 0, 0)
    again = review(c, 1, NOW, rng())
    assert again.card.state == "learning" and again.due == NOW + timedelta(minutes=1)
    good = review(again.card, 3, NOW, rng())
    assert good.card.state == "review" and 0.9 <= good.interval_days <= 1.1


def test_intervals_grow_and_easy_grows_faster():
    c = review(Card("new", 0, 0, 0, 0), 3, NOW, rng()).card
    good = review(c, 3, NOW, rng())
    easy = review(c, 4, NOW, rng())
    hard = review(c, 2, NOW, rng())
    assert hard.interval_days < good.interval_days < easy.interval_days
    assert good.card.difficulty < hard.card.difficulty


def test_lapse_resets_and_counts():
    c = Card("review", 30.0, 5.0, 5, 0)
    r = review(c, 1, NOW, rng())
    assert (
        r.card.state == "learning" and r.card.lapses == 1 and r.card.stability == pytest.approx(9.0)
    )


def test_long_stability_becomes_known():
    r = review(Card("review", 120.0, 2.0, 10, 0), 4, NOW, rng())
    assert r.card.state == "known"


def test_rating_validated():
    with pytest.raises(ValueError):
        review(Card("new", 0, 0, 0, 0), 5, NOW)


# ---------- review API ----------


def save(client, h, term):
    return client.post(
        "/api/vocabulary",
        json={"language": "es-MX", "term": term, "meaning": term.upper()},
        headers=h,
    ).json()


def test_review_queue_and_rating(client, owner):
    h = bearer(owner)
    ids = [save(client, h, f"palabra{i}")["id"] for i in range(20)]
    q = client.get("/api/review", headers=h).json()
    assert len(q["cards"]) == 15  # new words per day
    assert q["due_total"] == 0

    r = client.post(f"/api/review/{ids[0]}", json={"rating": 3}, headers=h).json()
    assert r["state"] == "review" and 0.9 <= r["interval_days"] <= 1.1
    q2 = client.get("/api/review", headers=h).json()
    assert ids[0] not in [c["id"] for c in q2["cards"]]

    p = client.get("/api/progress", headers=h).json()
    assert p["today_xp"] == 1 and p["streak_days"] == 1
    assert p["words_total"] == 20 and p["words_learning"] == 1
    assert len(p["last_7_days"]) == 7


def test_every_review_count_matches_the_session(client, owner):
    """New words count too: saving the first ones must offer a review, not "nothing to review"."""
    h = bearer(owner)

    def counts():
        queue = client.get("/api/review?language=es-MX", headers=h).json()["cards"]
        progress = client.get("/api/progress?language=es-MX", headers=h).json()["reviews_due"]
        me = client.get("/api/me", headers=h).json()["languages"]
        return len(queue), progress, next(p["due"] for p in me if p["language"] == "es-MX")

    assert counts() == (0, 0, 0)
    ids = [save(client, h, f"palabra{i}")["id"] for i in range(3)]
    assert counts() == (3, 3, 3)
    client.post(f"/api/review/{ids[0]}", json={"rating": 4}, headers=h)
    assert counts() == (2, 2, 2)
    for i in range(20):
        save(client, h, f"otra{i}")
    queue, progress, me = counts()
    assert queue == progress == me <= 15


def test_rating_someone_elses_word_is_404(client, owner):
    h = bearer(owner)
    import uuid

    assert (
        client.post(f"/api/review/{uuid.uuid4()}", json={"rating": 3}, headers=h).status_code == 404
    )
    assert (
        client.post(
            f"/api/review/{save(client, h, 'x')['id']}", json={"rating": 9}, headers=h
        ).status_code
        == 422
    )


# ---------- course ----------

OUTLINE = Outline(
    units=[
        UnitPlan(
            index=i,
            title=f"Unit {i}",
            situation="taquería",
            grammar="presente",
            vocabulary_theme="food",
            lessons=[LessonPlan(index=j, title=f"L{j}", focus="ordering") for j in range(4)],
        )
        for i in range(8)
    ]
)
LESSON = LessonContent(
    title="Ordering tacos",
    intro="How to order politely.",
    vocabulary=[
        Pair(target="me da", english="can I have"),
        Pair(target="la salsa", english="the salsa"),
    ],
    exercises=[
        Exercise(
            type="build_sentence",
            instruction="Build the sentence",
            target="Me da dos tacos, por favor.",
            english="Can I have two tacos, please?",
            options=["Me", "da", "dos", "tacos,", "por", "favor.", "tres", "la"],
            answer="Me da dos tacos, por favor.",
            accepted=[],
            pairs=[],
            explanation="Me da = can I have.",
        ),
    ],
)


def test_course_and_lessons_are_generated_once_and_shared(ai_client, ai_owner, fake_claude):
    from talegloss.learning.course import AnswerCheck

    CANNED[Outline] = OUTLINE
    CANNED[LessonContent] = LESSON
    CANNED[AnswerCheck] = AnswerCheck(correct=True, feedback="Natural alternative.")
    h = bearer(ai_owner)

    course = ai_client.get("/api/course", headers=h).json()
    assert course["level"] == "A1" and len(course["units"]) == 8
    assert course["next_lesson"] == {
        "unit_index": 0,
        "lesson_index": 0,
        "title": "L0",
        "focus": "ordering",
        "completed": False,
        "best_score": 0.0,
    }
    ai_client.get("/api/course", headers=h)
    assert sum(1 for c in fake_claude.calls if c["output_format"] is Outline) == 1

    lesson = ai_client.get("/api/lessons/es-MX/A1/0/0", headers=h).json()
    assert lesson["content"]["title"] == "Ordering tacos"
    again = ai_client.get("/api/lessons/es-MX/A1/0/0", headers=h).json()
    assert again["id"] == lesson["id"]
    assert sum(1 for c in fake_claude.calls if c["output_format"] is LessonContent) == 1

    chk = ai_client.post(
        f"/api/lessons/{lesson['id']}/check",
        json={"exercise": 0, "answer": "Dame dos tacos"},
        headers=h,
    )
    assert chk.json()["correct"] is True

    done = ai_client.post(
        f"/api/lessons/{lesson['id']}/complete", json={"correct": 9, "total": 10}, headers=h
    ).json()
    assert done["xp"] == 14 and done["best_score"] == 0.9
    course = ai_client.get("/api/course", headers=h).json()
    assert course["units"][0]["lessons"][0]["completed"] is True
    assert course["next_lesson"]["lesson_index"] == 1
    # Lesson words joined the review deck.
    words = ai_client.get("/api/vocabulary", headers=h).json()
    assert {w["term"] for w in words} == {"me da", "la salsa"}
    assert all(w["source_type"] == "lesson" for w in words)

    assert ai_client.get("/api/lessons/es-MX/A1/9/0", headers=h).status_code == 404


def test_activity_counts_toward_streak(client, owner):
    h = {**bearer(owner), "X-Timezone": "America/Mexico_City"}
    client.post("/api/activity", json={"words_read": 450, "seconds_listened": 600}, headers=h)
    p = client.get("/api/progress", headers=h).json()
    assert p["today_xp"] == 6  # 450 words read (4 XP) + 10 minutes listened (2 XP)
    assert p["streak_days"] == 1


def test_simultaneous_requests_write_one_course_and_one_lesson(ai_client, ai_owner, fake_claude):
    """Home and Learn ask for a new language's course at the same moment: one paid call, no 500."""
    import asyncio
    from concurrent.futures import ThreadPoolExecutor

    CANNED[Outline] = OUTLINE
    CANNED[LessonContent] = LESSON
    h = bearer(ai_owner)
    for ns in (fake_claude.messages, fake_claude.beta.messages):
        quick = ns.parse

        async def slow(_quick=quick, **kwargs):
            await asyncio.sleep(0.3)  # long enough for the other request to arrive meanwhile
            return await _quick(**kwargs)

        ns.parse = slow

    def get(path):
        return ai_client.get(path, headers=h)

    with ThreadPoolExecutor(4) as pool:
        courses = list(pool.map(get, ["/api/course"] * 3))
    assert [r.status_code for r in courses] == [200, 200, 200]
    assert sum(1 for c in fake_claude.calls if c["output_format"] is Outline) == 1

    with ThreadPoolExecutor(4) as pool:
        lessons = list(pool.map(get, ["/api/lessons/es-MX/A1/0/1"] * 3))
    assert [r.status_code for r in lessons] == [200, 200, 200]
    assert len({r.json()["id"] for r in lessons}) == 1
    assert sum(1 for c in fake_claude.calls if c["output_format"] is LessonContent) == 1
