"""A small job queue in Postgres.

Workers claim the oldest runnable job with SELECT ... FOR UPDATE SKIP LOCKED, so several workers
never take the same job. Failed jobs are retried with backoff until max_attempts.
"""

import uuid
from datetime import UTC, datetime, timedelta
from typing import Any

from sqlalchemy import or_, select, update
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.db.models import Job

STALE_AFTER = timedelta(minutes=10)  # running jobs without a heartbeat this long are reclaimed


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
) -> Job:
    job = Job(kind=kind, payload=payload, user_id=user_id, queue=queue, max_attempts=max_attempts)
    session.add(job)
    await session.flush()
    return job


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
                (Job.status == "running") & (Job.heartbeat_at < t - STALE_AFTER),
            ),
        )
        .order_by(Job.created_at)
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
    await session.flush()
    return job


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
    if message is not None:
        values["message"] = message[:2000]
    await session.execute(update(Job).where(Job.id == job_id).values(**values))
    cancelled = await session.scalar(select(Job.cancel_requested).where(Job.id == job_id))
    await session.commit()
    return not cancelled


async def succeed(session: AsyncSession, job: Job, result: dict[str, Any] | None = None) -> None:
    job.status = "succeeded"
    job.progress = 1.0
    job.result = result or {}
    job.finished_at = now()


async def fail(session: AsyncSession, job: Job, error: str, *, retry: bool = True) -> None:
    job.error = error[:4000]
    if retry and job.attempts < job.max_attempts and not job.cancel_requested:
        job.status = "queued"
        job.run_after = now() + timedelta(seconds=30 * 2 ** (job.attempts - 1))
    else:
        job.status = "cancelled" if job.cancel_requested else "failed"
        job.finished_at = now()
