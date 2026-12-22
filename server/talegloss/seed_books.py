"""Import validated library editions into an existing owner's shelf.

Running it again adds only new editions. Books already on the shelf keep their text and reading
progress; only the bundled cover and the cast for the audiobook are refreshed when they change.

With --update, books already on the shelf also get the current text. The reading position and
bookmarks move to the same sentence in the new text. An audiobook is kept when the words are
unchanged and removed when they are not, so that it can be made again. A book whose audiobook is
being made right now is left for the next run and named in the output.

Books the owner deleted from the shelf stay away unless --restore or --edition asks for them.
"""

import argparse
import asyncio
import hashlib
import re
import sys
from collections.abc import Iterable
from difflib import SequenceMatcher
from pathlib import Path
from uuid import NAMESPACE_URL, UUID, uuid5

from sqlalchemy import select
from sqlalchemy.dialects.postgresql import insert as pg_insert
from sqlalchemy.dialects.sqlite import insert as sqlite_insert
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.books.model import ChapterContent
from talegloss.books.state import (
    NARRATING,
    live_jobs,
    lock_book,
    removed_editions,
    set_removed_editions,
)
from talegloss.db.models import Book, Bookmark, Chapter, ReadingProgress, User
from talegloss.db.session import make_engine, make_sessionmaker
from talegloss.providers.storage import LocalStorage, Storage
from talegloss.validate_books import LIBRARY, Edition, LibraryError, load_edition, load_library


class BookBusy(RuntimeError):
    """This book can't be updated right now; the others can."""


async def _put_cover(
    db: AsyncSession, storage: Storage, book_id: UUID, edition: Edition
) -> list[str]:
    """Returns the files that are no longer needed."""
    if edition.cover is None:
        return []
    data = edition.cover.read_bytes()
    # The content is in the name, so a redrawn cover gets a new URL and no cache shows the old one.
    key = f"books/{book_id}/images/library-{hashlib.sha256(data).hexdigest()[:12]}.webp"
    book = await db.get(Book, book_id)
    if book is None or book.cover_key == key:
        return []
    if book.cover_key and "/library-" not in book.cover_key:
        return []  # the owner's own cover wins
    storage.put(key, data)
    old, book.cover_key = book.cover_key, key
    return [old] if old else []


def _cast(edition: Edition) -> list[dict]:
    return [member.model_dump() for member in edition.manifest.cast]


def _spoken(text: str) -> str:
    """The words alone: moving a quotation mark does not change what a narrator says."""
    return " ".join(re.findall(r"\w+", text.casefold()))


def _sentences(content: dict) -> list[tuple[str, str]]:
    paragraphs = ChapterContent.model_validate(content).paragraphs
    return [(s.id, _spoken(s.text)) for p in paragraphs for s in p.sentences]


def _texts(contents: Iterable[dict]) -> dict[str, str]:
    return {
        s.id: s.text
        for content in contents
        for p in ChapterContent.model_validate(content).paragraphs
        for s in p.sentences
    }


def _new_ids(old: list[tuple[str, str]], new: list[tuple[str, str]]) -> dict[str, str]:
    """Old sentence id to new. A rewritten sentence maps to the one now standing in its place."""
    ids: dict[str, str] = {}
    if not new:
        return ids
    matcher = SequenceMatcher(None, [t for _, t in old], [t for _, t in new], autojunk=False)
    for tag, a, a_end, b, b_end in matcher.get_opcodes():
        for i in range(a, a_end):
            if tag == "equal":
                j = b + i - a
            else:
                j = b + (i - a) * (b_end - b) // (a_end - a)
            ids[old[i][0]] = new[min(j, len(new) - 1)][0]
    return ids


async def _update_text(
    db: AsyncSession, book: Book, edition: Edition, word_counts: list[int]
) -> tuple[bool, list[str]]:
    """Puts the edition's current text into a book on the shelf.

    Returns whether anything changed, and the audio files that are no longer needed.
    """
    manifest = edition.manifest
    chapters = {
        c.index: c for c in await db.scalars(select(Chapter).where(Chapter.book_id == book.id))
    }
    contents = [chapter.model_dump() for chapter in edition.chapters]
    titles = [spec.title for spec in manifest.chapters]
    unchanged = [(c.title, c.content) for _, c in sorted(chapters.items())] == list(
        zip(titles, contents, strict=True)
    ) and (book.title, book.author, book.description) == (
        manifest.title,
        manifest.author,
        manifest.description,
    )
    if unchanged:
        return False, []
    if await live_jobs(db, book.id, NARRATING):
        raise BookBusy(f"{book.title}: its audiobook is being made")

    ids: dict[int, dict[str, str]] = {}
    old_text = _texts(c.content for c in chapters.values())
    new_text = _texts(contents)
    same_words = len(chapters) == len(contents)
    for index, content in enumerate(contents):
        old = _sentences(chapters[index].content) if index in chapters else []
        new = _sentences(content)
        ids[index] = _new_ids(old, new)
        same_words = same_words and [t for _, t in old] == [t for _, t in new]

    stale_audio: list[str] = []
    for index, chapter in chapters.items():
        audio = (chapter.extra or {}).get("audio")
        if audio and same_words:
            segments = [{**s, "id": ids[index].get(s["id"], s["id"])} for s in audio["segments"]]
            chapter.extra = {**chapter.extra, "audio": {**audio, "segments": segments}}
        elif audio:
            stale_audio.append(audio["key"])
            chapter.extra = {k: v for k, v in chapter.extra.items() if k != "audio"}
        if index >= len(contents):
            await db.delete(chapter)
    if not same_words:
        # A half narrated book cannot be finished from the app, so the whole audiobook goes.
        stale_audio += (book.meta.get("voices") or {}).values()
        book.meta = {k: v for k, v in book.meta.items() if k not in ("narration", "voices")}
        book.has_audio = False

    for index, (title, content, count) in enumerate(
        zip(titles, contents, word_counts, strict=True)
    ):
        chapter = chapters.get(index)
        if chapter is None:
            chapter = Chapter(book_id=book.id, index=index)
            db.add(chapter)
        chapter.title, chapter.content, chapter.word_count = title, content, count

    for model in (ReadingProgress, Bookmark):
        for place in await db.scalars(select(model).where(model.book_id == book.id)):
            before = old_text.get(place.sentence_id, "")
            if place.chapter_index >= len(contents):
                place.chapter_index, place.sentence_id = len(contents) - 1, ""
            else:
                place.sentence_id = ids[place.chapter_index].get(place.sentence_id, "")
            if model is Bookmark and place.excerpt and place.excerpt in before:
                place.excerpt = new_text.get(place.sentence_id, before)[:500]

    book.title, book.author = manifest.title, manifest.author
    book.description = manifest.description
    book.chapter_count, book.word_count = len(contents), sum(word_counts)
    return True, stale_audio


async def seed_books(
    database_url: str,
    username: str,
    editions: list[Edition],
    storage: Storage | None = None,
    update: bool = False,
    restore: bool = False,
    skipped: list[str] | None = None,
) -> tuple[int, int, int]:
    """Returns how many books were added, updated and left as they were.

    `skipped` collects a line for every book that was passed over and why. `restore` also brings
    back books the owner deleted.
    """
    skipped = [] if skipped is None else skipped
    engine = make_engine(database_url)
    created = updated = 0
    stale: list[str] = []
    try:
        insert = {"sqlite": sqlite_insert, "postgresql": pg_insert}[engine.dialect.name]
        async with make_sessionmaker(engine).begin() as db:
            user_id = await db.scalar(select(User.id).where(User.username == username))
            if user_id is None:
                raise LibraryError(f"Owner account {username!r} was not found")
            removed = await removed_editions(db, user_id)
            wanted = {f"{e.language}/{e.level}/{e.slug}" for e in editions}
            if restore and removed & wanted:
                await set_removed_editions(db, user_id, removed - wanted)
                removed -= wanted
            for edition in editions:
                key = f"{edition.language}/{edition.level}/{edition.slug}"
                if key in removed:
                    skipped.append(f"{edition.manifest.title}: deleted from the shelf")
                    continue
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
                    book = await lock_book(db, book_id)
                    if book is not None and update:
                        try:
                            changed, audio = await _update_text(db, book, edition, word_counts)
                        except BookBusy as exc:
                            skipped.append(str(exc))
                            continue
                        updated += changed
                        stale += audio
                    if book is not None and book.meta.get("cast", []) != _cast(edition):
                        book.meta = {**book.meta, "cast": _cast(edition)}
                    if storage is not None:
                        stale += await _put_cover(db, storage, book_id, edition)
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
                    stale += await _put_cover(db, storage, book_id, edition)
        # Only once the new text is safely stored.
        if storage is not None:
            for key in stale:
                storage.delete(key)
    finally:
        await engine.dispose()
    return created, updated, len(editions) - created - updated


def main() -> int:
    from talegloss.config import get_settings

    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--owner", required=True, help="Username of the existing destination account"
    )
    parser.add_argument("--library", type=Path, default=LIBRARY)
    parser.add_argument("--edition", type=Path, help="Seed only this language/level/slug directory")
    parser.add_argument(
        "--update",
        action="store_true",
        help="Also give books already on the shelf the current text",
    )
    parser.add_argument(
        "--restore", action="store_true", help="Also bring back library books that were deleted"
    )
    args = parser.parse_args()
    skipped: list[str] = []
    try:
        editions = [load_edition(args.edition)] if args.edition else load_library(args.library)
        settings = get_settings()
        created, updated, unchanged = asyncio.run(
            seed_books(
                settings.database_url,
                args.owner,
                editions,
                LocalStorage(settings.storage_root),
                update=args.update,
                restore=args.restore or args.edition is not None,
                skipped=skipped,
            )
        )
    except LibraryError as exc:
        print(exc, file=sys.stderr)
        return 1
    for line in skipped:
        print(f"Skipped {line}")
    print(f"Added {created} editions. Updated: {updated}. Left as they were: {unchanged}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
