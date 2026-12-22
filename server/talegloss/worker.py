"""Server-side job worker.   python -m talegloss.worker

`python -m talegloss.worker --check` says whether a worker is alive (used as its health check).
"""

import argparse
import asyncio
import logging
import signal
import sys

import httpx

from talegloss.ai.claude import ClaudeService
from talegloss.ai.models import ModelRegistry
from talegloss.config import get_settings
from talegloss.db.session import make_engine, make_sessionmaker
from talegloss.jobs import presence
from talegloss.jobs.handlers import HANDLERS, JobContext
from talegloss.jobs.runner import run_one
from talegloss.providers.storage import LocalStorage

log = logging.getLogger("talegloss.worker")
IDLE_SECONDS = 2.0
# These never wait behind a chapter being written, which takes minutes.
QUICK = ["import.book", "catalog.add", "catalog.refresh", "narration.plan"]


async def _wait(stop: asyncio.Event, seconds: float) -> None:
    try:
        await asyncio.wait_for(stop.wait(), timeout=seconds)
    except TimeoutError:
        pass


async def _work(ctx: JobContext, kinds: list[str]) -> None:
    while not ctx.stopping.is_set():
        try:
            job = await run_one(ctx, kinds=kinds)
        except Exception:
            log.exception("worker loop error")
            job = None
        if job is not None:
            log.info("job %s %s -> %s", job.id, job.kind, job.status)
            continue
        await _wait(ctx.stopping, IDLE_SECONDS)


async def _pulse(ctx: JobContext) -> None:
    while not ctx.stopping.is_set():
        try:
            async with ctx.sessionmaker() as session:
                await presence.seen(session, presence.SERVER_WORKER)
        except Exception:
            log.warning("could not record the worker's heartbeat", exc_info=True)
        await _wait(ctx.stopping, 30)


async def main() -> None:
    logging.basicConfig(
        level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s: %(message)s"
    )
    settings = get_settings()
    engine = make_engine(settings.database_url)
    maker = make_sessionmaker(engine)
    stop = asyncio.Event()
    loop = asyncio.get_running_loop()
    for sig in (signal.SIGTERM, signal.SIGINT):
        try:
            loop.add_signal_handler(sig, stop.set)
        except NotImplementedError:  # Windows
            pass

    async with httpx.AsyncClient() as http:
        ctx = JobContext(
            settings=settings,
            sessionmaker=maker,
            storage=LocalStorage(settings.storage_root),
            http=http,
            claude=ClaudeService(settings, ModelRegistry(settings), maker),
            stopping=stop,
        )
        log.info("worker started")
        writing = [k for k in HANDLERS if k not in QUICK]
        await asyncio.gather(_work(ctx, QUICK), _work(ctx, writing), _pulse(ctx))
    await engine.dispose()
    log.info("worker stopped")


async def alive() -> bool:
    engine = make_engine(get_settings().database_url)
    try:
        async with make_sessionmaker(engine)() as session:
            return presence.online(await presence.last_seen(session, presence.SERVER_WORKER))
    except Exception:
        return False
    finally:
        await engine.dispose()


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description="TaleGloss job worker")
    ap.add_argument("--check", action="store_true", help="exit 0 if a worker is alive")
    if ap.parse_args().check:
        sys.exit(0 if asyncio.run(alive()) else 1)
    asyncio.run(main())
