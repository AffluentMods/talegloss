"""Narration: plans voice jobs for the GPU worker and stores the resulting audio.

Each sentence is synthesised separately and the clips are joined with short pauses, so sentence
start and end times are exact by construction. Voices are designed once from a description
(narrators) or from the story bible (characters), and the first clip of each voice is kept as a
reference so it sounds the same in every chapter.
"""

import uuid
from typing import Literal

from pydantic import BaseModel, Field
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.ai.models import ModelRole
from talegloss.books.generation_schemas import BookPlan
from talegloss.books.illustrate import slug
from talegloss.books.model import ChapterContent
from talegloss.db.models import Book, Chapter, Job, StoryBible
from talegloss.jobs.queue import enqueue
from talegloss.languages import get_language
from talegloss.providers.storage import Storage
from talegloss.voices import LANGUAGE_NAMES, NARRATORS  # noqa: E402


class SpeakerLabel(BaseModel):
    id: str = Field(description="Sentence id, unchanged")
    speaker: str = Field(
        description="'narrator', or the exact name of the character speaking this sentence"
    )


class SpeakerLabels(BaseModel):
    labels: list[SpeakerLabel]


class NarrateRequest(BaseModel):
    narrator: str | None = None
    mode: Literal["narrator", "dialogue"] = "narrator"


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


async def label_speakers(ctx, book: Book, names: list[str], content: ChapterContent) -> dict:
    """Finds which character says each sentence. Narration otherwise."""
    lang = get_language(book.language)
    listing = "\n".join(f"{s.id}\t{s.text}" for p in content.paragraphs for s in p.sentences)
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
        messages=[{"role": "user", "content": listing}],
        output_model=SpeakerLabels,
        user_id=book.user_id,
        max_tokens=8000,
    )
    return {lab.id: lab.speaker if lab.speaker in names else "narrator" for lab in result.labels}


async def plan_chapter_narration(ctx, session: AsyncSession, book: Book, index: int) -> dict:
    settings = book.meta.get("narration", {})
    narrator = settings.get("narrator") or default_narrator(book.language)
    mode = settings.get("mode", "narrator")
    chapter = await session.scalar(
        select(Chapter).where(Chapter.book_id == book.id, Chapter.index == index)
    )
    if chapter is None:
        return {"skipped": True}
    content = ChapterContent.model_validate(chapter.content)

    voices = {f"narrator-{narrator}": {"instruct": NARRATORS[book.language][narrator]["instruct"]}}
    speakers: dict[str, str] = {}
    if mode == "dialogue" and (cast := await book_cast(session, book)):
        speakers = await label_speakers(ctx, book, list(cast), content)
        for name in sorted(set(speakers.values()) - {"narrator"}):
            voices[f"char-{slug(name)}"] = {"instruct": cast[name]}

    stored = book.meta.get("voices", {})  # voice key -> reference clip storage key
    segments = []
    for p in content.paragraphs:
        for i, s in enumerate(p.sentences):
            who = speakers.get(s.id, "narrator")
            key = f"char-{slug(who)}" if who != "narrator" else f"narrator-{narrator}"
            segments.append({"id": s.id, "text": s.text, "voice": key, "paragraph_start": i == 0})
    for key in voices:
        if key in stored:
            voices[key]["reference"] = f"/api/worker/files/{stored[key]}"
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


async def queue_book_narration(session: AsyncSession, book: Book, req: NarrateRequest) -> int:
    narrator = req.narrator or default_narrator(book.language)
    if narrator not in NARRATORS.get(book.language, {}):
        raise ValueError(f"Unknown narrator {narrator} for {book.language}")
    book.meta = {
        **book.meta,
        "narration": {"narrator": narrator, "mode": req.mode, "status": "queued"},
    }
    indexes = list(
        await session.scalars(
            select(Chapter.index).where(Chapter.book_id == book.id).order_by(Chapter.index)
        )
    )
    for i in indexes:
        await enqueue(
            session, "narration.plan", {"book_id": str(book.id), "index": i}, user_id=book.user_id
        )
    return len(indexes)


async def store_narration(
    session: AsyncSession, storage: Storage, job: Job, data: bytes, info: dict
) -> dict:
    """Result handler for tts.chapter: audio file plus per-sentence timings and new voice references."""
    p = job.payload
    book = await session.get(Book, uuid.UUID(p["book_id"]))
    if book is None:
        raise ValueError("book deleted")
    ext = info.get("format", "m4a")
    if ext not in ("m4a", "ogg", "mp3", "wav"):
        raise ValueError("unsupported audio format")
    voice_tag = f"{p.get('mode', 'narrator')}-{p.get('narrator', '')}"
    key = f"books/{book.id}/audio/c{p['chapter_index']}-{voice_tag}-{str(job.id)[:8]}.{ext}"
    storage.put(key, data)

    import base64

    voices = dict(book.meta.get("voices", {}))
    for vkey, b64 in (info.get("references") or {}).items():
        if vkey in p["voices"] and vkey not in voices:
            ref_key = f"books/{book.id}/refs/voice-{vkey}.wav"
            storage.put(ref_key, base64.b64decode(b64))
            voices[vkey] = ref_key

    chapter = await session.scalar(
        select(Chapter).where(Chapter.book_id == book.id, Chapter.index == int(p["chapter_index"]))
    )
    if chapter is not None:
        segments = [
            {"id": s["id"], "start": float(s["start"]), "end": float(s["end"])}
            for s in info.get("segments", [])
            if float(s["end"]) >= float(s["start"]) >= 0
        ]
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
    narration = dict(book.meta.get("narration", {}))
    done = set(narration.get("chapters_done", [])) | {int(p["chapter_index"])}
    narration.update(
        chapters_done=sorted(done),
        status="done" if len(done) >= book.chapter_count else "narrating",
    )
    book.meta = {**book.meta, "voices": voices, "narration": narration}
    book.has_audio = True
    return {"key": key, "segments": len(info.get("segments", []))}
