"""What a book is doing right now: writing, translating, drawing, narrating, stopped.

Several processes change the same book: the server's worker while it writes, and the API when the
PC delivers a picture or a recording. Every change to `book.meta` or to a chapter therefore starts
with `lock_book`, which reads the current row and holds it until the commit. Whoever also needs a
job's row takes the book first, so two of them can't wait for each other.
"""

import uuid
from typing import Any

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.db.models import Book, Chapter, Job, StoryBible, SystemState
from talegloss.jobs.queue import enqueue, request_cancel

WRITING = ("book.plan", "book.chapter", "book.gloss")
DRAWING = ("book.illustrations", "image.generate")
NARRATING = ("narration.plan", "tts.chapter")
WRITING_STAGES = ("queued", "planning", "writing", "finishing")
STOPPED = "This stopped before it was finished. Try again."


async def lock_book(session: AsyncSession, book_id: uuid.UUID) -> Book | None:
    """The book as it is now, locked against other writers until the next commit."""
    await session.flush()
    # FOR NO KEY UPDATE: saving a reading position (which refers to the book) isn't held up.
    return await session.get(
        Book, book_id, populate_existing=True, with_for_update={"key_share": True}
    )


async def live_jobs(
    session: AsyncSession,
    book_id: uuid.UUID,
    kinds: tuple[str, ...] | None = None,
    exclude: uuid.UUID | None = None,
) -> list[Job]:
    """Jobs for this book that are waiting or running and haven't been told to stop."""
    q = select(Job).where(
        Job.status.in_(("queued", "running")),
        Job.cancel_requested.is_(False),
        Job.payload["book_id"].as_string() == str(book_id),
    )
    if kinds:
        q = q.where(Job.kind.in_(kinds))
    if exclude:
        q = q.where(Job.id != exclude)
    return list(await session.scalars(q.order_by(Job.created_at)))


async def enqueue_once(
    session: AsyncSession, book: Book, kind: str, index: int | None = None
) -> Job | None:
    """Queues one step of a book, unless that step is already waiting or running."""
    for job in await live_jobs(session, book.id, (kind,)):
        if job.payload.get("index") == index:
            return None
    payload: dict[str, Any] = {"book_id": str(book.id)}
    if index is not None:
        payload["index"] = index
    return await enqueue(session, kind, payload, user_id=book.user_id, max_attempts=3)


async def cancel_jobs(session: AsyncSession, book_id: uuid.UUID) -> list[Job]:
    jobs = await live_jobs(session, book_id)
    for job in jobs:
        await session.refresh(job, with_for_update=True)
        await request_cancel(session, job)
    return jobs


async def cancel_book(session: AsyncSession, book: Book) -> int:
    """Stops everything being made for a (locked) book and keeps what is finished."""
    jobs = await cancel_jobs(session, book.id)
    kinds = {j.kind for j in jobs}
    gen = book.meta.get("generation") or {}
    if gen and (gen.get("stage") in WRITING_STAGES or kinds & {*WRITING, *DRAWING}):
        set_generation(book, stage="cancelled", error="", last_error="")
    if narration_out(book)["status"] in ("queued", "running"):
        set_narration(book, status="cancelled", error="", last_error="")
    if book.status == "processing":
        book.status, book.status_message = "failed", "Stopped."
    return len(jobs)


# ---------- writing ----------


def set_generation(book: Book, **values) -> None:
    """Changes the writing status of a locked book."""
    gen = {**(book.meta.get("generation") or {}), **values}
    book.meta = {**book.meta, "generation": gen}


def translated(content: dict) -> bool:
    return all(
        (s.get("translation") or "").strip()
        for p in content.get("paragraphs", [])
        for s in p.get("sentences", [])
    )


async def missing_steps(session: AsyncSession, book: Book) -> list[tuple[str, int | None]]:
    """What is left to write and translate, worked out from the chapters themselves."""
    await session.flush()
    bible = await session.get(StoryBible, book.id)
    if bible is None:
        return []
    if not bible.plan:
        return [("book.plan", None)]
    gave_up = set((book.meta.get("generation") or {}).get("gloss_incomplete", []))
    written: set[int] = set()
    steps: list[tuple[str, int | None]] = []
    for index, content in await session.execute(
        select(Chapter.index, Chapter.content)
        .where(Chapter.book_id == book.id)
        .order_by(Chapter.index)
    ):
        written.add(index)
        if index not in gave_up and not translated(content):
            steps.append(("book.gloss", index))
    unwritten = [i for i in range(len(bible.plan.get("chapters", []))) if i not in written]
    if unwritten:
        steps.append(("book.chapter", unwritten[0]))  # each chapter queues the next
    return steps


async def settle_generation(
    session: AsyncSession, book: Book, *, exclude: uuid.UUID | None = None, error: str = ""
) -> None:
    """Sets the stage after a step of a locked book ended."""
    gen = book.meta.get("generation") or {}
    if not gen or gen.get("stage") in ("done", "cancelled"):
        return  # only `resume` takes a cancelled book further
    if not await missing_steps(session, book):
        set_generation(book, stage="done", error="", last_error="")
    elif await live_jobs(session, book.id, WRITING, exclude):
        if error:
            set_generation(book, last_error=error)
    else:
        set_generation(
            book, stage="stopped", error=error or gen.get("last_error") or STOPPED, last_error=""
        )


# ---------- narration ----------

# How books narrated before these names existed are stored.
_OLD_NARRATION = {"narrating": "running", "done": "ready"}


def set_narration(book: Book, **values) -> None:
    book.meta = {**book.meta, "narration": {**(book.meta.get("narration") or {}), **values}}


def narration_out(book: Book) -> dict:
    """The audiobook's state as the app reads it."""
    n = book.meta.get("narration") or {}
    status = n.get("status") or "none"
    status = _OLD_NARRATION.get(status, status)
    done = [i for i in n.get("chapters_done", []) if i < book.chapter_count]
    silent = [i for i in n.get("chapters_empty", []) if i < book.chapter_count]
    return {
        "status": status,
        "error": n.get("error", "") if status == "failed" else "",
        "chapters_ready": len(done),
        "chapters_total": book.chapter_count - len(silent),
        "chapters_done": done,
        "narrator": n.get("narrator"),
        "mode": n.get("mode"),
    }


def has_audio(extra: dict | None, narration: dict) -> bool:
    """Whether a chapter already has the recording this audiobook asks for."""
    audio = (extra or {}).get("audio") or {}
    return bool(audio.get("key")) and all(
        audio.get(k) in (None, narration.get(k)) for k in ("narrator", "mode")
    )


async def settle_narration(
    session: AsyncSession, book: Book, *, exclude: uuid.UUID | None = None, error: str = ""
) -> None:
    """Sets the audiobook's status after one of its jobs ended, from the chapters themselves."""
    n = book.meta.get("narration") or {}
    if not n:
        return
    await session.flush()
    rows = (
        await session.execute(
            select(Chapter.index, Chapter.extra)
            .where(Chapter.book_id == book.id)
            .order_by(Chapter.index)
        )
    ).all()
    done = [i for i, extra in rows if has_audio(extra, n)]
    book.has_audio = any((extra or {}).get("audio") for _, extra in rows)
    left = {i for i, _ in rows} - set(done) - set(n.get("chapters_empty", []))
    gen = book.meta.get("generation") or {}
    more_coming = bool(n.get("with_book")) and gen.get("stage") in WRITING_STAGES
    live = await live_jobs(session, book.id, NARRATING, exclude)
    note = error or n.get("last_error", "")
    if not left and not more_coming:
        status = "ready"
    elif narration_out(book)["status"] == "cancelled":
        status = "cancelled"
    elif live or more_coming:
        status = "running" if done or n.get("status") == "running" else "queued"
    else:
        status = "failed"
    finished = status in ("ready", "failed", "cancelled")
    set_narration(
        book,
        status=status,
        chapters_done=done,
        error=(note or STOPPED) if status == "failed" else "",
        last_error="" if finished else note,
    )


# ---------- library books taken off the shelf ----------


def _removed_key(user_id: uuid.UUID) -> str:
    return f"removed_library:{user_id}"


async def removed_editions(session: AsyncSession, user_id: uuid.UUID) -> set[str]:
    row = await session.get(SystemState, _removed_key(user_id))
    return set(row.value.get("editions", [])) if row else set()


async def set_removed_editions(session: AsyncSession, user_id: uuid.UUID, keys: set[str]) -> None:
    key = _removed_key(user_id)
    row = await session.get(SystemState, key)
    if row is None:
        row = SystemState(key=key)
        session.add(row)
    row.value = {"editions": sorted(keys)}
