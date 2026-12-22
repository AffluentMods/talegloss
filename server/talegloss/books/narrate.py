"""Narration: plans voice jobs for the GPU worker and stores the resulting audio.

Each sentence is synthesised separately and the clips are joined with short pauses, so sentence
start and end times are exact by construction. Voices are designed once from a description
(narrators) or from the story bible (characters), and the first clip of each voice is kept as a
reference so it sounds the same in every chapter.
"""

import base64
import re
import uuid
from typing import Literal

from pydantic import BaseModel, Field
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.ai.models import ModelRole
from talegloss.books.generation_schemas import BookPlan
from talegloss.books.illustrate import slug
from talegloss.books.model import ChapterContent
from talegloss.books.state import (
    NARRATING,
    enqueue_once,
    has_audio,
    live_jobs,
    lock_book,
    narration_out,
    set_narration,
    settle_narration,
)
from talegloss.db.models import Book, Chapter, Job, StoryBible
from talegloss.jobs.queue import JobCancelled, enqueue
from talegloss.languages import get_language
from talegloss.providers.storage import Storage
from talegloss.voices import LANGUAGE_NAMES, NARRATORS

WORDS = re.compile(r"\w")  # a sentence of punctuation alone has nothing to say


class SpeakerLabel(BaseModel):
    id: str = Field(description="Sentence id, unchanged")
    speaker: str = Field(
        description="'narrator', or the exact name of the character speaking this sentence"
    )


class SpeakerLabels(BaseModel):
    labels: list[SpeakerLabel]


class NarrateRequest(BaseModel):
    # Left out: what the book's audiobook already uses.
    narrator: str | None = None
    mode: Literal["narrator", "dialogue"] | None = None


def default_narrator(language: str) -> str:
    return next(iter(NARRATORS.get(language, NARRATORS["es-MX"])))


def accent(language: str) -> str:
    lang = get_language(language)
    if lang is None:
        return "natural accent"
    return f"natural {lang.name} accent as spoken in {lang.region}"


def character_instruct(plan: BookPlan, name: str, language: str) -> str:
    c = next((c for c in plan.characters if c.name == name), None)
    if c is None:
        return ""
    return (
        f"Voice of {c.name}, {c.age} years old, {c.role}. Personality: {c.personality}. "
        f"Speech: {c.speech_style}. {accent(language)}. Natural, expressive, not exaggerated."
    )


async def book_cast(session: AsyncSession, book: Book) -> dict[str, str]:
    """Each speaking character's name and voice: from the library manifest, or the story bible."""
    if cast := book.meta.get("cast"):
        return {
            c[
                "name"
            ]: f"{c['voice']} {accent(book.language)}. Natural, expressive, not exaggerated."
            for c in cast
        }
    if book.kind != "original":
        return {}
    bible = await session.get(StoryBible, book.id)
    if bible is None or not bible.plan:
        return {}
    plan = BookPlan.model_validate(bible.plan)
    return {c.name: character_instruct(plan, c.name, book.language) for c in plan.characters}


LABEL_BATCH = 200  # sentences per request, so the answer fits


async def label_speakers(
    ctx, session: AsyncSession, book: Book, job: Job, names: list[str], content: ChapterContent
) -> dict[str, str]:
    """Finds which character says each sentence. Narration otherwise."""
    lines = [f"{s.id}\t{s.text}" for p in content.paragraphs for s in p.sentences]
    out: dict[str, str] = {}
    for start in range(0, len(lines), LABEL_BATCH):
        out |= await _label(ctx, session, book, job, names, lines[start : start + LABEL_BATCH])
    return out


async def _label(ctx, session, book, job, names: list[str], lines: list[str]) -> dict[str, str]:
    from talegloss.books.generate import may_continue

    lang = get_language(book.language)
    await may_continue(ctx, session, book, job)
    result = await ctx.claude.structured(
        role=ModelRole.FAST,
        purpose="narration.speakers",
        system=(
            f"You prepare {lang.name} fiction for a multi-voice audiobook. For every sentence, say who "
            "speaks it aloud: 'narrator' for narration (including dialogue tags like 'dijo Lupita', "
            "and a narrator who tells the story as 'I'), "
            f"or exactly one of these character names for spoken dialogue: {', '.join(names)}. "
            "Return every sentence id in order."
        ),
        messages=[{"role": "user", "content": "\n".join(lines)}],
        before_retry=lambda: may_continue(ctx, session, book, job),
        output_model=SpeakerLabels,
        user_id=book.user_id,
        max_tokens=8000,
    )
    return {lab.id: lab.speaker if lab.speaker in names else "narrator" for lab in result.labels}


async def plan_chapter_narration(ctx, session: AsyncSession, book: Book, job: Job) -> dict:
    index = int(job.payload["index"])
    settings = book.meta.get("narration") or {}
    narrator = settings.get("narrator") or default_narrator(book.language)
    mode = settings.get("mode") or "narrator"
    chapter = await session.scalar(
        select(Chapter).where(Chapter.book_id == book.id, Chapter.index == index)
    )
    if chapter is None:
        return {"skipped": True}
    content = ChapterContent.model_validate(chapter.content)
    if not any(WORDS.search(s.text) for p in content.paragraphs for s in p.sentences):
        return await _nothing_to_read(session, book, job, index)

    voices = {f"narrator-{narrator}": {"instruct": NARRATORS[book.language][narrator]["instruct"]}}
    speakers: dict[str, str] = {}
    if mode == "dialogue" and (cast := await book_cast(session, book)):
        speakers = await label_speakers(ctx, session, book, job, list(cast), content)
        for name in sorted(set(speakers.values()) - {"narrator"}):
            voices[f"char-{slug(name)}"] = {"instruct": cast[name]}

    segments = []
    for p in content.paragraphs:
        spoken = [s for s in p.sentences if WORDS.search(s.text)]
        for i, s in enumerate(spoken):
            who = speakers.get(s.id, "narrator")
            key = f"char-{slug(who)}" if who != "narrator" else f"narrator-{narrator}"
            segments.append({"id": s.id, "text": s.text, "voice": key, "paragraph_start": i == 0})

    # Cancelling takes this lock first, so nothing is queued for a book that was just stopped.
    book = await lock_book(session, book.id)
    if book is None or await session.scalar(select(Job.cancel_requested).where(Job.id == job.id)):
        raise JobCancelled
    await enqueue(
        session,
        "tts.chapter",
        {
            "book_id": str(book.id),
            "chapter_index": index,
            "language": LANGUAGE_NAMES.get(book.language, "Auto"),
            "voices": voices,
            "segments": segments,
            "narrator": narrator,
            "mode": mode,
        },
        user_id=book.user_id,
        queue="gpu",
        max_attempts=3,
    )
    return {"segments": len(segments), "voices": list(voices)}


async def _nothing_to_read(session: AsyncSession, book: Book, job: Job, index: int) -> dict:
    """A chapter of pictures only: the audiobook is complete without it."""
    book = await lock_book(session, book.id)
    if book is None:
        raise JobCancelled
    empty = (book.meta.get("narration") or {}).get("chapters_empty", [])
    set_narration(book, chapters_empty=sorted({*empty, index}))
    await settle_narration(session, book, exclude=job.id)
    return {"segments": 0}


async def start_narration(session: AsyncSession, book: Book, req: NarrateRequest) -> list[Job]:
    """Makes the audiobook of a (locked) book, or what is missing of it.

    One that is being made already is left alone, whatever was asked for.
    """
    running = await live_jobs(session, book.id, NARRATING)
    if running:
        return running
    now = book.meta.get("narration") or {}
    narrator = req.narrator or now.get("narrator") or default_narrator(book.language)
    if narrator not in NARRATORS.get(book.language, {}):
        raise ValueError("There is no narrator with that name for this language.")
    if not book.word_count:
        raise ValueError("This book has no text to read aloud.")
    book.meta = {
        **book.meta,
        "narration": {
            "narrator": narrator,
            "mode": req.mode or now.get("mode") or "narrator",
            "status": "queued",
            "with_book": bool(now.get("with_book")),
        },
    }
    return await narrate_missing(session, book)


async def narrate_missing(session: AsyncSession, book: Book) -> list[Job]:
    """Queues the chapters that don't have this audiobook's recording yet."""
    n = book.meta.get("narration") or {}
    working = {
        j.payload.get("index", j.payload.get("chapter_index"))
        for j in await live_jobs(session, book.id, NARRATING)
    }
    rows = (
        await session.execute(
            select(Chapter.index, Chapter.extra)
            .where(Chapter.book_id == book.id)
            .order_by(Chapter.index)
        )
    ).all()
    jobs = []
    for index, extra in rows:
        if index in working or has_audio(extra, n):
            continue
        if job := await enqueue_once(session, book, "narration.plan", index):
            jobs.append(job)
    if jobs and narration_out(book)["status"] != "running":
        set_narration(book, status="queued", error="", last_error="")
    await settle_narration(session, book)
    return jobs


async def add_references(session: AsyncSession, job: Job) -> dict | None:
    """The payload of a claimed narration job with the voice clips the book has by now.

    The first chapter designs each voice and later ones copy it. They are planned together, before
    any clip exists, so this is looked up when the job is handed out. None means wait: another
    worker is designing one of these voices this moment.
    """
    p = job.payload
    book = await lock_book(session, uuid.UUID(p["book_id"]))
    if book is None:
        return p
    stored = book.meta.get("voices") or {}
    new = set(p["voices"]) - set(stored)
    for other in await live_jobs(session, book.id, ("tts.chapter",), exclude=job.id):
        if new and other.status == "running" and new & set(other.payload["voices"]):
            return None
    if (book.meta.get("narration") or {}).get("status") == "queued":
        set_narration(book, status="running")
    voices = {
        k: {**v, "reference": f"/api/worker/files/{stored[k]}"} if k in stored else v
        for k, v in p["voices"].items()
    }
    return {**p, "voices": voices}


def _clips(info: dict) -> dict[str, bytes]:
    """New voice clips: sent as files, or inside the JSON by older workers."""
    out = dict(info.get("clips") or {})
    for key, b64 in (info.get("references") or {}).items():
        try:
            out.setdefault(key, base64.b64decode(b64, validate=True))
        except (ValueError, TypeError) as e:
            raise ValueError("a voice clip could not be decoded") from e
    return out


async def store_narration(
    session: AsyncSession, storage: Storage, job: Job, data: bytes, info: dict
) -> dict:
    """Result handler for tts.chapter: audio file plus per-sentence timings and new voice references."""
    p = job.payload
    index = int(p["chapter_index"])
    ext = info.get("format", "m4a")
    if ext not in ("m4a", "ogg", "mp3", "wav"):
        raise ValueError("unsupported audio format")
    clips = _clips(info)
    known = {s["id"] for s in p["segments"]}
    segments = [
        {"id": s["id"], "start": float(s["start"]), "end": float(s["end"])}
        for s in info.get("segments", [])
        if s["id"] in known and float(s["end"]) >= float(s["start"]) >= 0
    ]
    book = await lock_book(session, uuid.UUID(p["book_id"]))
    chapter = book and await session.scalar(
        select(Chapter)
        .where(Chapter.book_id == book.id, Chapter.index == index)
        .execution_options(populate_existing=True)
    )
    if not chapter:
        raise ValueError("the book was deleted")

    voice_tag = f"{p.get('mode', 'narrator')}-{p.get('narrator', '')}"
    key = f"books/{book.id}/audio/c{index}-{voice_tag}-{str(job.id)[:8]}.{ext}"
    storage.put(key, data)
    voices = dict(book.meta.get("voices") or {})
    for vkey, clip in clips.items():
        if vkey in p["voices"] and vkey not in voices:
            ref_key = f"books/{book.id}/refs/voice-{vkey}.wav"
            storage.put(ref_key, clip)
            voices[vkey] = ref_key
    old = ((chapter.extra or {}).get("audio") or {}).get("key")
    if old and old != key:
        session.info.setdefault("delete_after_commit", []).append(old)
    chapter.extra = {
        **(chapter.extra or {}),
        "audio": {
            "key": key,
            "duration": float(info.get("duration", 0)),
            "segments": segments,
            "narrator": p.get("narrator"),
            "mode": p.get("mode"),
        },
    }
    book.meta = {**book.meta, "voices": voices}
    await settle_narration(session, book, exclude=job.id)
    return {"key": key, "segments": len(segments)}
