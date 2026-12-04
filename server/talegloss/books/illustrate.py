"""Plans illustrations for AI-written books and turns finished images into book content.

Images are made by the GPU worker on the PC. The server only queues 'gpu' jobs and stores results:
character references first (one per main character), then the cover and chapter illustrations,
which pass those references to the image model so characters stay consistent.
"""

import hashlib
import re
import unicodedata
import uuid

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.books.generation_prompts import illustration_prompt
from talegloss.books.generation_schemas import BookPlan
from talegloss.books.ingest import to_webp
from talegloss.books.model import ChapterContent, Paragraph
from talegloss.db.models import Book, Chapter, Job, StoryBible
from talegloss.jobs.queue import enqueue
from talegloss.providers.storage import Storage

MAX_PER_CHAPTER = 8
SCENE_SIZE = (1152, 864)
COVER_SIZE = (864, 1296)
REF_SIZE = (864, 1152)
_ANIMAL = re.compile(
    r"\b(fox|dog|cat|horse|bird|wolf|bear|rabbit|mouse|owl|cow|goat|pig|donkey|lion|tiger|deer|"
    r"zorro|perro|gato|caballo|pájaro|lobo|oso|conejo|ratón|búho|Fuchs|Hund|Katze|Pferd|Vogel|Wolf|Bär|Hase)\b",
    re.I,
)


def slug(name: str) -> str:
    """A file-safe key for a character name, distinct for every distinct name.

    Latin names keep their readable slug ("José" -> "jose"), so keys made before this change stay
    the same. Names whose letters can't be written in ASCII (Japanese, Korean, Chinese, Cyrillic)
    get a short hash of the name, otherwise every such character would share one key and so one
    reference image and one narration voice.
    """
    folded = "".join(c for c in unicodedata.normalize("NFKD", name) if not unicodedata.combining(c))
    s = re.sub(r"[^a-z0-9]+", "-", folded.encode("ascii", "ignore").decode().lower()).strip("-")
    if folded.isascii() and s:
        return s
    digest = hashlib.sha256(name.strip().encode("utf-8")).hexdigest()[:10]
    return f"{s}-{digest}" if s else f"character-{digest}"


def seed_for(*parts: object) -> int:
    return int(hashlib.sha256("|".join(map(str, parts)).encode()).hexdigest()[:8], 16)


def reference_prompt(plan: BookPlan, name: str) -> str:
    c = next(c for c in plan.characters if c.name == name)
    animal = bool(_ANIMAL.search(f"{c.role} {c.appearance}"))
    pose = (
        "standing naturally on all four legs, seen from the side, its natural posture for its species"
        if animal
        else "standing, facing the viewer, relaxed neutral pose, full body"
    )
    return (
        f"Character reference of {c.name}: {c.appearance}. {pose}. Centered, plain off-white background, "
        f"no other characters. Style: {plan.art_direction}. No text, no letters, no watermark."
    )


async def plan_book_images(session: AsyncSession, book: Book, plan: BookPlan) -> int:
    """Queues character references and the cover, once per book."""
    if book.meta.get("images_planned"):
        return 0
    main = [c.name for c in plan.characters][:4]
    for name in main:
        w, h = REF_SIZE
        await enqueue(
            session,
            "image.generate",
            {
                "book_id": str(book.id),
                "purpose": "reference",
                "character": name,
                "prompt": reference_prompt(plan, name),
                "width": w,
                "height": h,
                "seed": seed_for(book.id, "ref", name),
                "references": [],
            },
            user_id=book.user_id,
            queue="gpu",
            max_attempts=3,
        )
    w, h = COVER_SIZE
    cover_scene = (
        f"Book cover illustration for '{plan.title}': {plan.description} The main characters together in "
        f"a key moment, in {plan.setting}."
    )
    await enqueue(
        session,
        "image.generate",
        {
            "book_id": str(book.id),
            "purpose": "cover",
            "prompt": illustration_prompt(plan, cover_scene, main),
            "width": w,
            "height": h,
            "seed": seed_for(book.id, "cover"),
            "references": main,
        },
        user_id=book.user_id,
        queue="gpu",
        max_attempts=3,
    )
    book.meta = {**book.meta, "images_planned": True}
    return len(main) + 1


async def plan_chapter_images(session: AsyncSession, book: Book, index: int) -> int:
    bible = await session.get(StoryBible, book.id)
    chapter = await session.scalar(
        select(Chapter).where(Chapter.book_id == book.id, Chapter.index == index)
    )
    if bible is None or chapter is None:
        return 0
    plan = BookPlan.model_validate(bible.plan)
    queued = await plan_book_images(session, book, plan)
    content = ChapterContent.model_validate(chapter.content)
    text_count = sum(1 for p in content.paragraphs if p.kind == "text")
    planned = (chapter.extra or {}).get("illustrations", [])[:MAX_PER_CHAPTER]
    w, h = SCENE_SIZE
    for n, ill in enumerate(planned):
        after = max(0, min(int(ill.get("after_paragraph", 0)), text_count - 1))
        names = [
            c for c in ill.get("characters", []) if any(ch.name == c for ch in plan.characters)
        ]
        await enqueue(
            session,
            "image.generate",
            {
                "book_id": str(book.id),
                "purpose": "scene",
                "chapter_index": index,
                "after_paragraph": after,
                "slot": n,
                "prompt": illustration_prompt(plan, ill.get("scene", ""), names),
                "width": w,
                "height": h,
                "seed": seed_for(book.id, index, n),
                "references": names,
            },
            user_id=book.user_id,
            queue="gpu",
            max_attempts=3,
        )
        queued += 1
    return queued


def reference_keys(book: Book, names: list[str]) -> list[tuple[str, str]]:
    refs = book.meta.get("references", {})
    return [(n, refs[n]) for n in names if n in refs]


async def store_image(session: AsyncSession, storage: Storage, job: Job, data: bytes) -> str:
    """Saves a finished image and attaches it to the book. Returns the storage key."""
    p = job.payload
    book = await session.get(Book, uuid.UUID(p["book_id"]))
    if book is None:
        raise ValueError("book deleted")
    webp = to_webp(data, 1600)
    if webp is None:
        raise ValueError("the image could not be decoded")
    purpose = p["purpose"]
    if purpose == "reference":
        key = f"books/{book.id}/refs/{slug(p['character'])}.webp"
        storage.put(key, webp)
        book.meta = {
            **book.meta,
            "references": {**book.meta.get("references", {}), p["character"]: key},
        }
    elif purpose == "cover":
        key = f"books/{book.id}/cover-{seed_for(job.id) % 100000}.webp"
        storage.put(key, webp)
        book.cover_key = key
    else:
        key = f"books/{book.id}/images/c{p['chapter_index']}-{p['slot']}.webp"
        storage.put(key, webp)
        chapter = await session.scalar(
            select(Chapter).where(
                Chapter.book_id == book.id, Chapter.index == int(p["chapter_index"])
            )
        )
        if chapter is not None:
            content = ChapterContent.model_validate(chapter.content)
            pid = f"c{p['chapter_index']}i{p['slot']}"
            if not any(par.id == pid for par in content.paragraphs):
                # Insert after the planned text paragraph. Ids are strings, so existing sentence ids
                # (and anything that references them) are unaffected by the shift in position.
                text_seen, insert_at = -1, len(content.paragraphs)
                for i, par in enumerate(content.paragraphs):
                    if par.kind == "text":
                        text_seen += 1
                        if text_seen == int(p["after_paragraph"]):
                            insert_at = i + 1
                            while (
                                insert_at < len(content.paragraphs)
                                and content.paragraphs[insert_at].kind == "image"
                            ):
                                insert_at += 1
                            break
                content.paragraphs.insert(insert_at, Paragraph(id=pid, kind="image", image_key=key))
                chapter.content = content.model_dump()
        book.has_illustrations = True
    return key
