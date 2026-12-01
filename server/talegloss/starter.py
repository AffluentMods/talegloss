"""Queues a starter library of AI-written books for the owner, so the library isn't empty.

On the server:
    docker compose exec app python -m talegloss.starter            # queue the books
    docker compose exec app python -m talegloss.starter --list     # show what would be written

Uses the normal generation pipeline (plan, chapters, review, glosses, illustrations), so the books
appear in the library as they finish and respect the monthly budget.
"""

import argparse
import asyncio
import sys

from sqlalchemy import select

from talegloss.config import get_settings
from talegloss.db.models import Book, LanguageProfile, StoryBible, User
from talegloss.db.session import make_engine, make_sessionmaker
from talegloss.jobs.queue import enqueue
from talegloss.languages import LANGUAGES

# (language, level offset from your profile, format, chapters, genre, idea)
STARTER = [
    (
        "es-MX",
        0,
        "short_story",
        None,
        "everyday life",
        "A woman in Coyoacán opens a tiny taquería with her grandmother's recipes; on opening night only "
        "one customer comes, and he turns out to matter more than she thinks.",
    ),
    (
        "es-MX",
        0,
        "short_story",
        None,
        "comedy",
        "A man tries to get a simple document stamped at a government office in Mexico City and the day "
        "spirals into a series of absurd but warm encounters.",
    ),
    (
        "es-MX",
        0,
        "short_story",
        None,
        "mystery",
        "In a small town in Oaxaca, the bread from the local panadería keeps disappearing every night "
        "before dawn; a curious girl and her dog decide to find out why.",
    ),
    (
        "es-MX",
        1,
        "novella",
        5,
        "adventure",
        "Two friends from Guadalajara drive a borrowed vocho to Baja California for a wedding, and "
        "everything that can go wrong on the road does, in the best way.",
    ),
    (
        "de-DE",
        0,
        "short_story",
        None,
        "everyday life",
        "On her first day in Berlin, a young woman from abroad loses her phone on the U-Bahn and has to "
        "find her new flat by asking strangers for help.",
    ),
    (
        "de-DE",
        0,
        "short_story",
        None,
        "mystery",
        "In a quiet Bavarian village, the church bell rings at three in the morning every night, and "
        "nobody knows who is ringing it.",
    ),
]

# For languages without hand-written ideas above; {region} is the language's region.
GENERIC = [
    (
        0,
        "short_story",
        None,
        "everyday life",
        "A newcomer's first day in a big city in {region}: a lost bag, a kind stranger, and an "
        "unexpected invitation to dinner.",
    ),
    (
        0,
        "short_story",
        None,
        "mystery",
        "In a small town in {region}, something small goes missing every night, and a curious "
        "neighbour and her dog decide to find out why.",
    ),
]

LEVELS = ["A1", "A2", "B1", "B2", "C1"]


def plan_for(active: list[str]) -> list[tuple]:
    """The starter books for the languages being learned, in the order they were added."""
    out = []
    for code in active:
        own = [b for b in STARTER if b[0] == code]
        if own:
            out += own
        elif code in LANGUAGES:
            region = LANGUAGES[code].region
            out += [(code, *g[:4], g[4].format(region=region)) for g in GENERIC]
    return out


async def main() -> None:
    ap = argparse.ArgumentParser(description="Queue a starter library of AI-written books")
    ap.add_argument("--list", action="store_true", help="show the books without queueing them")
    ap.add_argument("--no-illustrations", action="store_true")
    ap.add_argument(
        "--narrate", action="store_true", help="also narrate them (runs on the GPU worker)"
    )
    ap.add_argument(
        "--language",
        action="append",
        help="only this language, e.g. it-IT (repeatable); default: every language you're learning",
    )
    args = ap.parse_args()

    engine = make_engine(get_settings().database_url)
    maker = make_sessionmaker(engine)
    async with maker() as session:
        user = await session.scalar(select(User).order_by(User.created_at).limit(1))
        if user is None:
            raise SystemExit("No account yet: create yours in the app first.")
        profiles = list(
            await session.scalars(
                select(LanguageProfile)
                .where(LanguageProfile.user_id == user.id, LanguageProfile.active.is_(True))
                .order_by(LanguageProfile.created_at)
            )
        )
        levels = {p.language: p.cefr_level for p in profiles}
        wanted = [p.language for p in profiles]
        if args.language:
            wanted = [c for c in args.language if c in LANGUAGES]
        queued = 0
        for lang, offset, fmt, chapters, genre, idea in plan_for(wanted):
            base = levels.get(lang, "A1")
            level = LEVELS[min(len(LEVELS) - 1, LEVELS.index(base) + offset)]
            label = f"{lang} {level} {fmt}{f' ({chapters} ch.)' if chapters else ''}, {genre}: {idea[:70]}…"
            if args.list:
                print(label)
                continue
            request = {
                "language": lang,
                "level": level,
                "genre": genre,
                "format": fmt,
                "chapters": chapters,
                "prompt": idea,
                "illustrate": not args.no_illustrations,
                "narrate": args.narrate,
                "sequel_of": None,
            }
            book = Book(
                user_id=user.id,
                kind="original",
                title="Writing your book…",
                language=lang,
                status="processing",
                level=level,
                license="Generated for you by TaleGloss",
                meta={"generation": {"stage": "queued"}, "request": request, "starter": True},
            )
            session.add(book)
            await session.flush()
            session.add(StoryBible(book_id=book.id, request=request))
            await enqueue(
                session, "book.plan", {"book_id": str(book.id)}, user_id=user.id, max_attempts=3
            )
            queued += 1
            print("queued:", label)
        await session.commit()
    await engine.dispose()
    if queued:
        print(
            f"\n{queued} books queued. They appear in your library as they're written "
            "(short stories in a few minutes each; illustrations when the PC's worker is on)."
        )


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    asyncio.run(main())
