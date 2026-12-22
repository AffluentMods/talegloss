"""When each worker was last heard from, kept in system_state."""

from datetime import UTC, datetime, timedelta

from sqlalchemy.dialects.postgresql import insert as pg_insert
from sqlalchemy.dialects.sqlite import insert as sqlite_insert
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.db.models import SystemState

SERVER_WORKER = "server_worker"
GPU_WORKER = "gpu_worker"
WRITE_EVERY = timedelta(seconds=20)
# The PC polls every few seconds, and at most a minute apart after an error.
ONLINE_FOR = timedelta(seconds=150)


async def last_seen(session: AsyncSession, key: str) -> datetime | None:
    row = await session.get(SystemState, key, populate_existing=True)
    if row is None:
        return None
    t = row.updated_at
    return t if t.tzinfo else t.replace(tzinfo=UTC)


async def seen(session: AsyncSession, key: str) -> None:
    """Notes that a worker is alive. Commits."""
    t = datetime.now(UTC)
    last = await last_seen(session, key)
    if last is not None and t - last < WRITE_EVERY:
        return
    insert = {"sqlite": sqlite_insert, "postgresql": pg_insert}[session.bind.dialect.name]
    await session.execute(
        insert(SystemState)
        .values(key=key, value={}, updated_at=t)
        .on_conflict_do_update(index_elements=[SystemState.key], set_={"updated_at": t})
    )
    await session.commit()


def online(at: datetime | None) -> bool:
    return at is not None and datetime.now(UTC) - at < ONLINE_FOR
