"""Runs one claimed job to completion. Used by the worker loop and by tests."""

import asyncio
import logging
import uuid

from talegloss.ai.claude import ClaudeError
from talegloss.books.catalog import CatalogUnavailable
from talegloss.db.models import Job
from talegloss.jobs import queue
from talegloss.jobs.handlers import HANDLERS, JobContext, PermanentError
from talegloss.jobs.outcome import ended_badly, lock_job, reap

log = logging.getLogger(__name__)

HEARTBEAT_SECONDS = 60.0


async def run_one(
    ctx: JobContext, queue_name: str = "server", kinds: list[str] | None = None
) -> Job | None:
    """Claims and runs the next job. Returns it, or None if the queue was empty."""
    async with ctx.sessionmaker() as session:
        await reap(session, queue_name)
        job = await queue.claim(session, queue_name, kinds=kinds or list(HANDLERS))
        await session.commit()
        if job is None:
            return None
        job_id, kind = job.id, job.kind

    beat = asyncio.create_task(_beat(ctx, job_id))
    try:
        return await _run(ctx, job_id, kind)
    finally:
        beat.cancel()
        await asyncio.gather(beat, return_exceptions=True)


async def _beat(ctx: JobContext, job_id: uuid.UUID) -> None:
    """Shows that a long job is alive, so nobody else takes it over."""
    while True:
        await asyncio.sleep(HEARTBEAT_SECONDS)
        try:
            async with ctx.sessionmaker() as session:
                await queue.heartbeat(session, job_id)
        except Exception:
            log.warning("could not record a heartbeat for job %s", job_id, exc_info=True)


async def _run(ctx: JobContext, job_id: uuid.UUID, kind: str) -> Job | None:
    try:
        async with ctx.sessionmaker() as session:
            job = await session.get(Job, job_id)
            result = await HANDLERS[kind](ctx, job, session)
            await queue.succeed(session, job, result)
            # Inside the try: a result the database refuses is a failure like any other.
            await session.commit()
            return job
    except queue.JobPaused:
        return await _finish(ctx, job_id, paused=True)
    except queue.JobCancelled:
        return await _finish(ctx, job_id, error="cancelled")
    except PermanentError as e:
        return await _finish(ctx, job_id, error=str(e), shown=str(e))
    except Exception as e:
        log.exception("job %s (%s) failed", job_id, kind)
        return await _finish(
            ctx, job_id, error=f"{type(e).__name__}: {e}", retry=True, shown=_for_people(e)
        )


UNEXPECTED = "Something went wrong on the server. Try again; if it keeps failing, the server log has the details."


def _for_people(e: Exception) -> str:
    """What the app shows for an unexpected failure. Claude and catalog errors are already written
    for people; anything else (a bug, a missing package) keeps its details in the job and the log."""
    return str(e) if isinstance(e, ClaudeError | CatalogUnavailable) else UNEXPECTED


async def _finish(
    ctx: JobContext,
    job_id: uuid.UUID,
    *,
    error: str = "",
    retry: bool = False,
    shown: str = "",
    paused: bool = False,
) -> Job | None:
    """Records a job that didn't succeed, in a session of its own: the job's may be broken."""
    async with ctx.sessionmaker() as session:
        job = await lock_job(session, job_id)
        if job is None:  # its account was deleted
            return None
        if paused and not job.cancel_requested:
            await queue.pause(session, job)
        else:
            await queue.fail(session, job, error, retry=retry, shown=shown)
            await ended_badly(session, job)
        await session.commit()
        return job
