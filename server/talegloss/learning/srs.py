"""Spaced repetition: a compact stability/difficulty scheduler in the spirit of FSRS.

Each card has a stability (days until recall drops to about 90%) and a difficulty (1 easy .. 10
hard). Ratings: 1 again, 2 hard, 3 good, 4 easy. New and lapsed cards go through short learning
steps first; graduated cards are scheduled `stability` days out, with a little fuzz so cards saved
together don't all come due on the same day.
"""

import random
from dataclasses import dataclass
from datetime import datetime, timedelta

LEARNING_STEPS = {1: timedelta(minutes=1), 2: timedelta(minutes=6)}
KNOWN_AFTER_DAYS = 180
MAX_INTERVAL_DAYS = 3650


@dataclass
class Card:
    state: str  # new, learning, review, known
    stability: float
    difficulty: float
    reps: int
    lapses: int


@dataclass
class Scheduled:
    card: Card
    due: datetime
    interval_days: float


def _clamp(v: float, lo: float, hi: float) -> float:
    return max(lo, min(hi, v))


def waited(last: datetime | None, due: datetime, now: datetime) -> float:
    """How much of the planned wait has passed: 1 once the card is due, less when it is early."""
    if last is None or now >= due or due <= last:
        return 1.0
    return _clamp((now - last) / (due - last), 0.0, 1.0)


def review(
    card: Card,
    rating: int,
    now: datetime,
    rng: random.Random | None = None,
    passed: float = 1.0,
) -> Scheduled:
    """`passed` is the part of the planned wait that is over (see `waited`). Remembering a word
    a day after the last time says little about remembering it for months, so an early review
    lengthens the wait less."""
    if rating not in (1, 2, 3, 4):
        raise ValueError("rating must be 1-4")
    rng = rng or random.Random()
    c = Card(**card.__dict__)
    c.reps += 1
    if c.difficulty == 0:
        c.difficulty = 5.0
    c.difficulty = _clamp(c.difficulty + (3 - rating) * 0.7, 1.0, 10.0)

    if c.state in ("new", "learning"):
        if rating in LEARNING_STEPS:
            c.state = "learning"
            return Scheduled(c, now + LEARNING_STEPS[rating], 0.0)
        # A word that slipped after months isn't new again: it keeps what the lapse left it.
        c.stability = max(c.stability, 1.0 if rating == 3 else 4.0)
        c.state = "review"
    else:
        if rating == 1:
            c.lapses += 1
            c.stability = max(0.5, c.stability * 0.3)
            c.state = "learning"
            return Scheduled(c, now + timedelta(minutes=10), 0.0)
        ease = (10.0 - c.difficulty) / 9.0  # 0 (hardest) .. 1 (easiest)
        growth = {2: 1.2, 3: 1.8 + 1.4 * ease, 4: 2.6 + 2.0 * ease}[rating]
        c.stability = c.stability * (1 + (growth - 1) * passed)
        # Only a label: a known word still comes back when it is due.
        c.state = "known" if c.stability >= KNOWN_AFTER_DAYS else "review"

    interval = _clamp(c.stability * rng.uniform(0.95, 1.05), 1.0, MAX_INTERVAL_DAYS)
    return Scheduled(c, now + timedelta(days=interval), interval)


class _Middle(random.Random):
    """No fuzz: the middle of every range."""

    def uniform(self, a: float, b: float) -> float:
        return (a + b) / 2


def preview(card: Card, now: datetime, passed: float = 1.0) -> list[int]:
    """Minutes until the card returns for each rating, again to easy, to show on the buttons."""
    return [
        round((review(card, rating, now, _Middle(), passed).due - now).total_seconds() / 60)
        for rating in (1, 2, 3, 4)
    ]
