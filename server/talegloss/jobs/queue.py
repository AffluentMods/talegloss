"""A small job queue in Postgres.

Workers claim the most urgent runnable job (oldest first within a priority) with
SELECT ... FOR UPDATE SKIP LOCKED, so several workers never take the same job. Failed jobs are
retried with backoff until max_attempts.
"""

import uuid
from datetime import UTC, datetime, timedelta
from typing import Any

from sqlalchemy import and_, func, or_, select, update
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.db.models import Job

STALE_AFTER = timedelta(minutes=10)  # running jobs without a heartbeat this long are reclaimed

# Higher runs first. Someone is waiting in front of the screen for the top ones.
PRIORITY = {
    "speech.assess": 100,
    "import.book": 50,
    "catalog.add": 50,
    "catalog.refresh": 40,
    "narration.plan": 10,
}


class JobCancelled(RuntimeError):
    """The person asked for this to stop."""


class JobPaused(RuntimeError):
    """The worker is shutting down; the job goes back in the queue."""


def now() -> datetime:
    return datetime.now(UTC)


async def enqueue(
    session: AsyncSession,
    kind: str,
    payload: dict[str, Any],
    *,
    user_id: uuid.UUID | None = None,
    queue: str = "server",
    max_attempts: int = 3,
    priority: int | None = None,
) -> Job:
    job = Job(
        kind=kind,
        payload=payload,
        user_id=user_id,
        queue=queue,
        max_attempts=max_attempts,
        priority=PRIORITY.get(kind, 0) if priority is None else priority,
    )
    session.add(job)
    await session.flush()
    return job


async def reap(session: AsyncSession, queue: str) -> list[Job]:
    """Ends jobs whose worker went away and that must not run again: the last attempt is used up,
    or they were cancelled. Without this a job that kills its worker would run for ever."""
    q = select(Job).where(
        Job.queue == queue,
        Job.status == "running",
        Job.heartbeat_at < now() - STALE_AFTER,
        or_(Job.attempts >= Job.max_attempts, Job.cancel_requested.is_(True)),
    )
    if session.bind.dialect.name == "postgresql":
        q = q.with_for_update(skip_locked=True)
    jobs = list(await session.scalars(q))
    for job in jobs:
        await fail(
            session,
            job,
            "the worker stopped responding",
            retry=False,
            shown="This stopped before it was finished. Try again.",
        )
    return jobs


async def claim(session: AsyncSession, queue: str, kinds: list[str] | None = None) -> Job | None:
    """Takes the next runnable job and marks it running. Caller commits."""
    t = now()
    q = (
        select(Job)
        .where(
            Job.queue == queue,
            Job.cancel_requested.is_(False),
            or_(
                (Job.status == "queued") & (Job.run_after <= t),
                (Job.status == "running")
                & (Job.heartbeat_at < t - STALE_AFTER)
                & (Job.attempts < Job.max_attempts),
            ),
        )
        .order_by(Job.priority.desc(), Job.created_at, Job.id)
        .limit(1)
    )
    if kinds:
        q = q.where(Job.kind.in_(kinds))
    if session.bind.dialect.name == "postgresql":
        q = q.with_for_update(skip_locked=True)
    job = await session.scalar(q)
    if job is None:
        return None
    job.status = "running"
    job.attempts += 1
    job.started_at = t
    job.heartbeat_at = t
    job.error = ""
    job.message = ""
    await session.flush()
    return job


async def position(session: AsyncSession, job: Job) -> int:
    """1 for the job that runs next, 0 for one that is running or finished."""
    if job.status != "queued":
        return 0
    ahead = await session.scalar(
        select(func.count())
        .select_from(Job)
        .where(
            Job.queue == job.queue,
            Job.status == "queued",
            Job.id != job.id,
            or_(
                Job.priority > job.priority,
                and_(Job.priority == job.priority, Job.created_at < job.created_at),
            ),
        )
    )
    return (ahead or 0) + 1


async def heartbeat(
    session: AsyncSession,
    job_id: uuid.UUID,
    progress: float | None = None,
    message: str | None = None,
) -> bool:
    """Records progress. Returns False if the job was cancelled, so the handler can stop."""
    values: dict[str, Any] = {"heartbeat_at": now()}
    if progress is not None:
        values["progress"] = max(0.0, min(1.0, progress))
    if message:
        values["message"] = message[:2000]
    await session.execute(
        update(Job).where(Job.id == job_id, Job.status == "running").values(**values)
    )
    cancelled = await session.scalar(select(Job.cancel_requested).where(Job.id == job_id))
    await session.commit()
    return not cancelled


async def succeed(session: AsyncSession, job: Job, result: dict[str, Any] | None = None) -> None:
    job.status = "succeeded"
    job.progress = 1.0
    job.result = result or {}
    job.finished_at = now()


async def fail(
    session: AsyncSession, job: Job, error: str, *, retry: bool = True, shown: str = ""
) -> None:
    """`error` is for the log and the database; `shown` is what the app may show a person."""
    job.error = error.replace("\x00", "")[:4000]
    if retry and job.attempts < job.max_attempts and not job.cancel_requested:
        job.status = "queued"
        job.run_after = now() + timedelta(seconds=30 * 2 ** (job.attempts - 1))
    else:
        job.status = "cancelled" if job.cancel_requested else "failed"
        job.message = "" if job.cancel_requested else shown[:2000]
        job.finished_at = now()


async def pause(session: AsyncSession, job: Job) -> None:
    """Back in the queue as if it had not been started."""
    job.status = "queued"
    job.attempts = max(0, job.attempts - 1)
    job.run_after = now()


async def request_cancel(session: AsyncSession, job: Job) -> None:
    """A waiting job ends now; a running one stops at its next safe point."""
    if job.status not in ("queued", "running"):
        return
    job.cancel_requested = True
    if job.status == "queued":
        job.status = "cancelled"
        job.finished_at = now()
