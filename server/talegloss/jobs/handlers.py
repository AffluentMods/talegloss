"""What each job kind does. Handlers raise PermanentError for failures that retrying won't fix."""

import asyncio
import uuid
from collections.abc import Awaitable, Callable
from dataclasses import dataclass
from typing import Any

import httpx
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from talegloss.ai.claude import ClaudeService
from talegloss.books import catalog
from talegloss.books.ingest import store_parsed
from talegloss.books.parsers import ParseError, parse_file
from talegloss.books.state import lock_book
from talegloss.config import Settings
from talegloss.db.models import Book, Job
from talegloss.providers.storage import Storage


class PermanentError(RuntimeError):
    """Retrying will not help; the message is shown to the user."""


@dataclass
class JobContext:
    settings: Settings
    sessionmaker: async_sessionmaker[AsyncSession]
    storage: Storage
    http: httpx.AsyncClient
    claude: ClaudeService | None = None
    # Set when the worker is shutting down; long jobs stop at the next safe point.
    stopping: asyncio.Event | None = None


Handler = Callable[[JobContext, Job, AsyncSession], Awaitable[dict[str, Any]]]
HANDLERS: dict[str, Handler] = {}


def handler(kind: str):
    def register(fn: Handler) -> Handler:
        HANDLERS[kind] = fn
        return fn

    return register


DELETED = "The book was deleted."


async def _book(session: AsyncSession, job: Job) -> Book:
    book = await session.get(Book, uuid.UUID(job.payload["book_id"]))
    if book is None:
        raise PermanentError(DELETED)
    return book


async def _ingest(
    ctx: JobContext, session: AsyncSession, book: Book, data: bytes, filename: str
) -> dict:
    await session.commit()  # reading a big file takes a while; hold nothing open meanwhile
    try:
        # Off the event loop, so other jobs and the heartbeat keep going.
        parsed = await asyncio.to_thread(parse_file, data, filename)
    except ParseError as e:
        raise PermanentError(str(e)) from e
    if not await store_parsed(session, ctx.storage, book, parsed, fallback_language=book.language):
        raise PermanentError(DELETED)
    return {"book_id": str(book.id), "chapters": book.chapter_count, "words": book.word_count}


@handler("import.book")
async def import_book(ctx: JobContext, job: Job, session: AsyncSession) -> dict:
    book = await _book(session, job)
    try:
        data = ctx.storage.get(book.original_key)
    except FileNotFoundError as e:
        raise PermanentError("The uploaded file is gone. Add the book again.") from e
    return await _ingest(ctx, session, book, data, job.payload.get("filename", book.original_key))


@handler("catalog.add")
async def catalog_add(ctx: JobContext, job: Job, session: AsyncSession) -> dict:
    book_id = (await _book(session, job)).id
    await session.commit()
    data = await catalog.download_epub(ctx.http, job.payload["source_id"])
    book = await lock_book(session, book_id)
    if book is None:  # deleted during the download: leave no file behind
        raise PermanentError(DELETED)
    book.original_key = f"books/{book.id}/original.epub"
    ctx.storage.put(book.original_key, data)
    return await _ingest(ctx, session, book, data, "book.epub")


async def _generation_step(fn, ctx: JobContext, job: Job, session: AsyncSession) -> dict:
    from talegloss.ai.claude import ClaudeNotConfigured, ClaudeRefused
    from talegloss.books.generate import GenerationStopped

    book = await _book(session, job)
    try:
        return await fn(ctx, session, book, job)
    except (GenerationStopped, ClaudeRefused, ClaudeNotConfigured) as e:
        raise PermanentError(str(e)) from e


@handler("book.plan")
async def book_plan(ctx: JobContext, job: Job, session: AsyncSession) -> dict:
    from talegloss.books.generate import plan_book

    return await _generation_step(plan_book, ctx, job, session)


@handler("book.chapter")
async def book_chapter(ctx: JobContext, job: Job, session: AsyncSession) -> dict:
    from talegloss.books.generate import write_chapter

    return await _generation_step(write_chapter, ctx, job, session)


@handler("book.gloss")
async def book_gloss(ctx: JobContext, job: Job, session: AsyncSession) -> dict:
    from talegloss.books.generate import gloss_chapter

    return await _generation_step(gloss_chapter, ctx, job, session)


@handler("book.illustrations")
async def book_illustrations(ctx: JobContext, job: Job, session: AsyncSession) -> dict:
    from talegloss.books.illustrate import plan_chapter_images

    book = await _book(session, job)
    return {"queued": await plan_chapter_images(session, book, int(job.payload["index"]), job)}


@handler("narration.plan")
async def narration_plan(ctx: JobContext, job: Job, session: AsyncSession) -> dict:
    from talegloss.books.narrate import plan_chapter_narration

    return await _generation_step(plan_chapter_narration, ctx, job, session)


@handler("catalog.refresh")
async def catalog_refresh(ctx: JobContext, job: Job, session: AsyncSession) -> dict:
    return {"entries": await catalog.refresh(session, ctx.http)}
