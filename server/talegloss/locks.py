"""One at a time per key, within this process: a double tap waits for the first and then finds
its result, instead of paying for the same answer twice."""

import asyncio
from collections.abc import AsyncIterator, Hashable
from contextlib import asynccontextmanager

_locks: dict[Hashable, tuple[asyncio.Lock, int]] = {}


@asynccontextmanager
async def one_at_a_time(*key: Hashable) -> AsyncIterator[None]:
    lock, users = _locks.get(key, (None, 0))
    lock = lock or asyncio.Lock()
    _locks[key] = (lock, users + 1)
    try:
        async with lock:
            yield
    finally:
        lock, users = _locks[key]
        if users == 1:
            del _locks[key]
        else:
            _locks[key] = (lock, users - 1)
