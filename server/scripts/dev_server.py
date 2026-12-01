"""Runs the API on this computer with SQLite, for trying the Android app in an emulator.

    uv run python scripts/dev_server.py --data <folder> [--port 8000]

The emulator reaches it at http://10.0.2.2:8000 (debug builds allow plain HTTP to that address).
Claude features work when TALEGLOSS_ANTHROPIC_API_KEY is set; everything else works without it.
"""

import argparse
import asyncio
import os
import sys
from pathlib import Path


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--data", required=True, help="Folder for the database and files")
    parser.add_argument("--port", type=int, default=8000)
    args = parser.parse_args()

    data = Path(args.data).resolve()
    data.mkdir(parents=True, exist_ok=True)
    os.environ.setdefault(
        "TALEGLOSS_DATABASE_URL", f"sqlite+aiosqlite:///{(data / 'dev.db').as_posix()}"
    )
    os.environ.setdefault("TALEGLOSS_STORAGE_ROOT", str(data / "files"))
    sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

    from sqlalchemy.ext.asyncio import create_async_engine

    from talegloss.db.models import Base

    async def create() -> None:
        engine = create_async_engine(os.environ["TALEGLOSS_DATABASE_URL"])
        async with engine.begin() as conn:
            await conn.run_sync(Base.metadata.create_all)
        await engine.dispose()

    asyncio.run(create())

    import uvicorn

    from talegloss.main import create_app

    uvicorn.run(create_app(), host="0.0.0.0", port=args.port)


if __name__ == "__main__":
    main()
