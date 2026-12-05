"""Runs one claimed job to completion. Used by the worker loop and by tests."""

import logging
import traceback
import uuid

from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.ai.claude import ClaudeError
from talegloss.db.models import Book, Job
from talegloss.jobs import queue
from talegloss.jobs.handlers import HANDLERS, JobContext, PermanentError

log = logging.getLogger(__name__)


async def run_one(ctx: JobContext, queue_name: str = "server") -> Job | None:
    """Claims and runs the next job. Returns it, or None if the queue was empty."""
    async with ctx.sessionmaker() as session:
        job = await queue.claim(session, queue_name, kinds=list(HANDLERS))
        if job is None:
            return None
        await session.commit()
        job_id = job.id

    async with ctx.sessionmaker() as session:
        job = await session.get(Job, job_id)
        fn = HANDLERS[job.kind]
        try:
            result = await fn(ctx, job, session)
            await queue.succeed(session, job, result)
        except PermanentError as e:
            await session.rollback()
            await _record_failure(session, job_id, str(e), retry=False)
            return job
        except Exception as e:
            log.exception("job %s (%s) failed", job_id, job.kind)
            await session.rollback()
            await _record_failure(
                session,
                job_id,
                f"{type(e).__name__}: {e}",
                retry=True,
                trace=traceback.format_exc(),
                shown=_for_people(e),
            )
            return job
        await session.commit()
        return job


UNEXPECTED = "Something went wrong on the server. Try again; if it keeps failing, the server log has the details."


def _for_people(e: Exception) -> str:
    """What the app shows for an unexpected failure. Claude errors are already written for
    people; anything else (a bug, a missing package) keeps its details in the job and the log."""
    return str(e) if isinstance(e, ClaudeError) else UNEXPECTED


async def _record_failure(
    session: AsyncSession, job_id, error: str, *, retry: bool, trace: str = "", shown: str = ""
) -> None:
    job = await session.get(Job, job_id)
    await queue.fail(session, job, error, retry=retry)
    if job.status in ("failed", "cancelled") and "book_id" in job.payload:
        book = await session.get(Book, uuid.UUID(job.payload["book_id"]))
        if book is not None and book.status == "processing":
            book.status = "failed"
            book.status_message = book.status_message or (shown or error)[:500]
        if book is not None and job.kind.startswith("book."):
            gen = dict(book.meta.get("generation", {}))
            gen.update(
                stage="stopped",
                error=(shown or error)[:500],
                failed_step=job.kind,
                failed_payload=job.payload,
            )
            book.meta = {**book.meta, "generation": gen}
    if trace:
        log.debug(trace)
    await session.commit()
