"""What a job's end means for its book, wherever the job ran."""

import uuid

from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.books.state import (
    NARRATING,
    WRITING,
    lock_book,
    set_generation,
    set_narration,
    settle_generation,
    settle_narration,
)
from talegloss.db.models import Job
from talegloss.jobs import queue


async def lock_job(session: AsyncSession, job_id: uuid.UUID) -> Job | None:
    """The job as it is now, locked, after its book (see books/state.py for the order)."""
    job = await session.get(Job, job_id, populate_existing=True)
    if job is None:
        return None
    if job.payload.get("book_id"):
        await lock_book(session, uuid.UUID(job.payload["book_id"]))
    return await session.get(Job, job_id, populate_existing=True, with_for_update=True)


async def reap(session: AsyncSession, queue_name: str) -> None:
    """Ends jobs whose worker is gone for good, and tells their books. Commits."""
    lost = await queue.reap(session, queue_name)
    if not lost:
        return
    await session.commit()
    for job in lost:
        await ended_badly(session, job)
        await session.commit()


async def ended_badly(session: AsyncSession, job: Job) -> None:
    """Call after a job failed or was cancelled for good, so the book never waits for it."""
    if job.status not in ("failed", "cancelled") or not job.payload.get("book_id"):
        return
    book = await lock_book(session, uuid.UUID(job.payload["book_id"]))
    if book is None:
        return
    cancelled = job.status == "cancelled"
    error = job.message
    if job.kind in WRITING:
        if cancelled:
            set_generation(book, stage="cancelled", error="")
        await settle_generation(session, book, exclude=job.id, error=error)
    elif job.kind in NARRATING:
        if cancelled:
            set_narration(book, status="cancelled")
        await settle_narration(session, book, exclude=job.id, error=error)
    if book.status == "processing" and job.kind in (
        "import.book",
        "catalog.add",
        "book.plan",
        "book.chapter",
    ):
        book.status = "failed"
        book.status_message = "Stopped." if cancelled else error[:500]
