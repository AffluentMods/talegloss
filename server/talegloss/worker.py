"""Server-side job worker.   python -m talegloss.worker"""

import asyncio
import logging
import signal

import httpx

from talegloss.ai.claude import ClaudeService
from talegloss.ai.models import ModelRegistry
from talegloss.config import get_settings
from talegloss.db.session import make_engine, make_sessionmaker
from talegloss.jobs.handlers import JobContext
from talegloss.jobs.runner import run_one
from talegloss.providers.storage import LocalStorage

log = logging.getLogger("talegloss.worker")
IDLE_SECONDS = 2.0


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
        )
        log.info("worker started")
        while not stop.is_set():
            try:
                job = await run_one(ctx)
            except Exception:
                log.exception("worker loop error")
                job = None
            if job is not None:
                log.info("job %s %s -> %s", job.id, job.kind, job.status)
                continue
            try:
                await asyncio.wait_for(stop.wait(), timeout=IDLE_SECONDS)
            except TimeoutError:
                pass
    await engine.dispose()
    log.info("worker stopped")


if __name__ == "__main__":
    asyncio.run(main())
