"""Import validated library editions into an existing owner's shelf.

Running it again adds only new editions. Books already on the shelf keep their text and reading
progress; only the bundled cover and the cast for the audiobook are refreshed when they change.
"""

import argparse
import asyncio
import hashlib
import sys
from pathlib import Path
from uuid import NAMESPACE_URL, UUID, uuid5

from sqlalchemy import select
from sqlalchemy.dialects.postgresql import insert as pg_insert
from sqlalchemy.dialects.sqlite import insert as sqlite_insert
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.db.models import Book, Chapter, User
from talegloss.db.session import make_engine, make_sessionmaker
from talegloss.providers.storage import LocalStorage, Storage
from talegloss.validate_books import LIBRARY, Edition, LibraryError, load_edition, load_library


async def _put_cover(db: AsyncSession, storage: Storage, book_id: UUID, edition: Edition) -> None:
    if edition.cover is None:
        return
    data = edition.cover.read_bytes()
    # The content is in the name, so a redrawn cover gets a new URL and no cache shows the old one.
    key = f"books/{book_id}/images/library-{hashlib.sha256(data).hexdigest()[:12]}.webp"
    book = await db.get(Book, book_id)
    if book is None or book.cover_key == key:
        return
    if book.cover_key and "/library-" not in book.cover_key:
        return  # the owner's own cover wins
    storage.put(key, data)
    book.cover_key = key


def _cast(edition: Edition) -> list[dict]:
    return [member.model_dump() for member in edition.manifest.cast]


async def seed_books(
    database_url: str, username: str, editions: list[Edition], storage: Storage | None = None
) -> tuple[int, int]:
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
                        meta={"library_edition": key, "cast": _cast(edition)},
                    )
                    .on_conflict_do_nothing(index_elements=[Book.id])
                    .returning(Book.id)
                )
                if await db.scalar(statement) is None:
                    book = await db.get(Book, book_id)
                    if book is not None and book.meta.get("cast", []) != _cast(edition):
                        book.meta = {**book.meta, "cast": _cast(edition)}
                    if storage is not None:
                        await _put_cover(db, storage, book_id, edition)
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
                if storage is not None:
                    await _put_cover(db, storage, book_id, edition)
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
        settings = get_settings()
        created, skipped = asyncio.run(
            seed_books(
                settings.database_url, args.owner, editions, LocalStorage(settings.storage_root)
            )
        )
    except LibraryError as exc:
        print(exc, file=sys.stderr)
        return 1
    print(f"Added {created} editions. Already present: {skipped}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
