"""Import validated library editions into an existing owner's shelf."""

import argparse
import asyncio
import sys
from pathlib import Path
from uuid import NAMESPACE_URL, uuid5

from sqlalchemy import select
from sqlalchemy.dialects.postgresql import insert as pg_insert
from sqlalchemy.dialects.sqlite import insert as sqlite_insert

from talegloss.db.models import Book, Chapter, User
from talegloss.db.session import make_engine, make_sessionmaker
from talegloss.validate_books import LIBRARY, Edition, LibraryError, load_edition, load_library


async def seed_books(database_url: str, username: str, editions: list[Edition]) -> tuple[int, int]:
    engine = make_engine(database_url)
    created = 0
    try:
        insert = {"sqlite": sqlite_insert, "postgresql": pg_insert}[engine.dialect.name]
        async with make_sessionmaker(engine).begin() as db:
            user_id = await db.scalar(select(User.id).where(User.username == username))
            if user_id is None:
                raise LibraryError(f"Owner account {username!r} was not found")
            for edition in editions:
                key = f"{edition.language}/{edition.level}/{edition.slug}"
                book_id = uuid5(NAMESPACE_URL, f"talegloss:library/{user_id}/{key}")
                word_counts = [
                    sum(len(s.text.split()) for p in chapter.paragraphs for s in p.sentences)
                    for chapter in edition.chapters
                ]
                statement = (
                    insert(Book)
                    .values(
                        id=book_id,
                        user_id=user_id,
                        kind="original",
                        title=edition.manifest.title,
                        author=edition.manifest.author,
                        description=edition.manifest.description,
                        language=edition.language,
                        level=edition.level,
                        status="ready",
                        chapter_count=len(edition.chapters),
                        word_count=sum(word_counts),
                        has_translations=True,
                        meta={"library_edition": key},
                    )
                    .on_conflict_do_nothing(index_elements=[Book.id])
                    .returning(Book.id)
                )
                if await db.scalar(statement) is None:
                    continue
                created += 1
                db.add_all(
                    Chapter(
                        book_id=book_id,
                        index=index,
                        title=spec.title,
                        word_count=word_count,
                        content=chapter.model_dump(),
                    )
                    for index, (spec, word_count, chapter) in enumerate(
                        zip(edition.manifest.chapters, word_counts, edition.chapters, strict=True)
                    )
                )
    finally:
        await engine.dispose()
    return created, len(editions) - created


def main() -> int:
    from talegloss.config import get_settings

    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--owner", required=True, help="Username of the existing destination account"
    )
    parser.add_argument("--library", type=Path, default=LIBRARY)
    parser.add_argument("--edition", type=Path, help="Seed only this language/level/slug directory")
    args = parser.parse_args()
    try:
        editions = [load_edition(args.edition)] if args.edition else load_library(args.library)
        created, skipped = asyncio.run(
            seed_books(get_settings().database_url, args.owner, editions)
        )
    except LibraryError as exc:
        print(exc, file=sys.stderr)
        return 1
    print(f"Added {created} editions. Already present: {skipped}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
