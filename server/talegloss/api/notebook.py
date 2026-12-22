"""The notebook: journal entries and notes, typed or handwritten, that the AI can mark, turn into
flashcards, sort by topic and tidy into study sheets."""

import uuid
from datetime import UTC, datetime
from typing import Literal

from fastapi import APIRouter, Depends, HTTPException, Request, status
from pydantic import BaseModel, Field
from sqlalchemy import or_, select
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.ai import requests
from talegloss.ai.schemas import VocabItem
from talegloss.api.deps import claude, learner, require_budget
from talegloss.auth import current_user, get_session
from talegloss.db.models import NotebookEntry, User
from talegloss.learning import memory
from talegloss.locks import one_at_a_time

router = APIRouter(prefix="/api/notebook", tags=["notebook"])

Kind = Literal["journal", "note", "study"]
MAX_BODY = 20_000


class EntryIn(BaseModel):
    # Chosen by the app, so an entry sent again after a lost reply isn't saved twice.
    id: uuid.UUID | None = None
    kind: Kind = "journal"
    language: str | None = None
    title: str = Field(default="", max_length=200)
    body: str = Field(default="", max_length=MAX_BODY)
    # Handwriting: {"strokes": [[[x, y, t], ...], ...], "width": w, "height": h}
    ink: dict = {}


class EntryUpdate(BaseModel):
    title: str | None = Field(default=None, max_length=200)
    body: str | None = Field(default=None, max_length=MAX_BODY)
    ink: dict | None = None
    tags: list[str] | None = None


class EntrySummary(BaseModel):
    id: uuid.UUID
    kind: str
    language: str
    title: str
    excerpt: str
    tags: list[str]
    handwritten: bool
    checked: bool
    # Corrections whose wording falls inside the excerpt, so a list can show the marks in place.
    corrections: list[dict] = []
    correction_count: int = 0
    card_count: int = 0
    created_at: datetime
    updated_at: datetime


class Entry(EntrySummary):
    body: str
    ink: dict
    check: dict | None = None
    sheet: dict | None = None
    cards_added: list[str] = []
    source_id: uuid.UUID | None = None


class TagCount(BaseModel):
    tag: str
    count: int


def _summary(e: NotebookEntry) -> EntrySummary:
    extra = e.extra or {}
    text = e.body if e.kind != "study" else (extra.get("sheet") or {}).get("summary", "") or e.body
    excerpt = " ".join(text.split())[:160]
    fixes = (extra.get("check") or {}).get("corrections", [])
    return EntrySummary(
        id=e.id,
        kind=e.kind,
        language=e.language,
        title=e.title,
        excerpt=excerpt,
        tags=list(e.tags or []),
        handwritten=bool((e.ink or {}).get("strokes")),
        checked="check" in extra,
        corrections=[c for c in fixes if c.get("original") and c["original"] in excerpt],
        correction_count=len(fixes),
        card_count=len(extra.get("cards_added", [])),
        created_at=e.created_at,
        updated_at=e.updated_at,
    )


def _entry(e: NotebookEntry) -> Entry:
    extra = e.extra or {}
    return Entry(
        **_summary(e).model_dump(),
        body=e.body,
        ink=e.ink or {},
        check=extra.get("check"),
        sheet=extra.get("sheet"),
        cards_added=extra.get("cards_added", []),
        source_id=e.source_id,
    )


def _clean_tags(tags: list[str]) -> list[str]:
    out: list[str] = []
    for t in tags:
        t = " ".join(t.lower().split())[:40]
        if t and t not in out:
            out.append(t)
    return out[:6]


async def _owned(session: AsyncSession, user: User, entry_id: uuid.UUID) -> NotebookEntry:
    e = await session.get(NotebookEntry, entry_id)
    if e is None or e.user_id != user.id:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Not found")
    return e


async def _fresh(
    session: AsyncSession, user: User, entry_id: uuid.UUID, lock: bool = False
) -> NotebookEntry:
    """The entry as it is in the database now, not as this request first read it."""
    e = await session.get(NotebookEntry, entry_id, populate_existing=True, with_for_update=lock)
    if e is None or e.user_id != user.id:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Not found")
    return e


@router.get("", response_model=list[EntrySummary])
async def list_entries(
    language: str | None = None,
    kind: Kind | None = None,
    tag: str | None = None,
    q: str = "",
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> list[EntrySummary]:
    ctx = await learner(session, user, language)
    query = select(NotebookEntry).where(
        NotebookEntry.user_id == user.id, NotebookEntry.language == ctx.language.code
    )
    if kind:
        query = query.where(NotebookEntry.kind == kind)
    for term in q.split()[:6]:
        like = f"%{term}%"
        query = query.where(or_(NotebookEntry.title.ilike(like), NotebookEntry.body.ilike(like)))
    rows = list(await session.scalars(query.order_by(NotebookEntry.updated_at.desc()).limit(300)))
    if tag:
        rows = [e for e in rows if tag in (e.tags or [])]
    return [_summary(e) for e in rows]


@router.get("/tags", response_model=list[TagCount])
async def tags(
    language: str | None = None,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> list[TagCount]:
    ctx = await learner(session, user, language)
    counts: dict[str, int] = {}
    for t in await session.scalars(
        select(NotebookEntry.tags).where(
            NotebookEntry.user_id == user.id, NotebookEntry.language == ctx.language.code
        )
    ):
        for tag in t or []:
            counts[tag] = counts.get(tag, 0) + 1
    return [
        TagCount(tag=k, count=v) for k, v in sorted(counts.items(), key=lambda kv: (-kv[1], kv[0]))
    ]


@router.post("", response_model=Entry, status_code=status.HTTP_201_CREATED)
async def create(
    body: EntryIn, user: User = Depends(current_user), session: AsyncSession = Depends(get_session)
) -> Entry:
    if body.id is not None:
        sent_before = await session.get(NotebookEntry, body.id)
        if sent_before is not None:
            if sent_before.user_id != user.id:
                raise HTTPException(409, "That id is taken")
            again = EntryUpdate(title=body.title, body=body.body, ink=body.ink)
            return await update(body.id, again, user, session)
    ctx = await learner(session, user, body.language)
    now = datetime.now(UTC)
    e = NotebookEntry(
        id=body.id or uuid.uuid4(),
        user_id=user.id,
        language=ctx.language.code,
        kind=body.kind,
        title=body.title.strip(),
        body=body.body,
        ink=body.ink,
        created_at=now,
        updated_at=now,
    )
    session.add(e)
    await session.commit()
    return _entry(e)


@router.get("/{entry_id}", response_model=Entry)
async def get_entry(
    entry_id: uuid.UUID,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> Entry:
    return _entry(await _owned(session, user, entry_id))


@router.put("/{entry_id}", response_model=Entry)
async def update(
    entry_id: uuid.UUID,
    body: EntryUpdate,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> Entry:
    e = await _owned(session, user, entry_id)
    if body.title is not None:
        e.title = body.title.strip()
    if body.body is not None and body.body != e.body:
        e.body = body.body
        # The old marking no longer matches the text.
        e.extra = {k: v for k, v in (e.extra or {}).items() if k != "check"}
    if body.ink is not None:
        e.ink = body.ink
    if body.tags is not None:
        e.tags = _clean_tags(body.tags)
    e.updated_at = datetime.now(UTC)
    await session.commit()
    return _entry(e)


@router.delete("/{entry_id}", status_code=status.HTTP_204_NO_CONTENT)
async def delete_entry(
    entry_id: uuid.UUID,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> None:
    await session.delete(await _owned(session, user, entry_id))
    await session.commit()


@router.post("/{entry_id}/check", response_model=Entry)
async def check(
    entry_id: uuid.UUID,
    request: Request,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> Entry:
    """Marks the writing, tags it, remembers what it shows, and makes flashcards from it."""
    await _owned(session, user, entry_id)
    await session.commit()  # waiting and asking the AI both happen without a connection
    async with one_at_a_time("notebook", entry_id):
        e = await _fresh(session, user, entry_id)
        text = e.body
        if not text.strip():
            raise HTTPException(422, "Write something first.")
        if "check" in (e.extra or {}):
            return _entry(e)  # changing the text clears the marking, so this one still fits
        await require_budget(session, user)
        ctx = await learner(session, user, e.language)
        facts = await memory.known_facts(session, user.id)
        await session.commit()
        result = await claude(request).structured(
            **requests.writing_check(ctx.language, ctx.level, text, facts), user_id=user.id
        )
        e = await _fresh(session, user, entry_id, lock=True)
        if e.body != text:
            raise HTTPException(
                status.HTTP_409_CONFLICT,
                "The text changed while it was being checked. Check it again.",
            )
        result.corrections = [c for c in result.corrections if c.matches(text)]
        added = await memory.learn_from_turn(
            session,
            user.id,
            e.language,
            said=text[:500],
            corrections=result.corrections,
            vocabulary=[
                VocabItem(
                    text=c.term, lemma="", part_of_speech="", meaning=c.meaning, notes=c.example
                )
                for c in result.cards
            ],
            facts=result.learner_facts,
            source="journal",
            source_ref=str(e.id),
        )
        earlier = (e.extra or {}).get("cards_added", [])
        e.extra = {
            **(e.extra or {}),
            "check": result.model_dump(),
            "cards_added": [*earlier, *(t for t in added if t not in earlier)],
        }
        if not e.title and result.title:
            e.title = result.title[:200]
        if not e.tags:
            e.tags = _clean_tags(result.tags)
        e.updated_at = datetime.now(UTC)
        await session.commit()
    return _entry(e)


@router.post("/{entry_id}/study", response_model=Entry, status_code=status.HTTP_201_CREATED)
async def make_study_sheet(
    entry_id: uuid.UUID,
    request: Request,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> Entry:
    """Turns notes into a clean study sheet, saved as its own entry, with its words as flashcards."""
    await _owned(session, user, entry_id)
    await session.commit()
    async with one_at_a_time("notebook", entry_id):
        src = await _fresh(session, user, entry_id)
        if not src.body.strip():
            raise HTTPException(422, "There's nothing to turn into a study sheet yet.")
        made = await session.scalar(
            select(NotebookEntry)
            .where(
                NotebookEntry.user_id == user.id,
                NotebookEntry.source_id == src.id,
                NotebookEntry.kind == "study",
                NotebookEntry.created_at >= src.updated_at,
            )
            .order_by(NotebookEntry.created_at.desc())
            .limit(1)
        )
        if made is not None:
            return _entry(made)  # nothing changed since: the same sheet, not a second one
        return await _write_sheet(request, session, user, src)


async def _write_sheet(
    request: Request, session: AsyncSession, user: User, src: NotebookEntry
) -> Entry:
    await require_budget(session, user)
    ctx = await learner(session, user, src.language)
    await session.commit()
    sheet = await claude(request).structured(
        **requests.study_sheet(ctx.language, ctx.level, src.body), user_id=user.id
    )
    prefs = await memory.settings_for(session, user.id)
    added: list[str] = []
    if prefs.auto_cards:
        for v in sheet.vocabulary:
            if await memory.add_card(
                session,
                user.id,
                src.language,
                term=v.term,
                meaning=v.meaning,
                context=v.example,
                source_type="journal",
                source_ref=str(src.id),
            ):
                added.append(v.term)
    # A plain-text version, so the sheet shows up in search.
    text = "\n\n".join(
        [sheet.summary]
        + [f"{s.heading}\n" + "\n".join(f"- {p}" for p in s.points) for s in sheet.sections]
        + ["\n".join(f"{v.term}: {v.meaning}" for v in sheet.vocabulary)]
    )
    now = datetime.now(UTC)
    e = NotebookEntry(
        user_id=user.id,
        language=src.language,
        kind="study",
        title=sheet.title[:200],
        body=text[:MAX_BODY],
        tags=_clean_tags(sheet.tags or list(src.tags or [])),
        extra={"sheet": sheet.model_dump(), "cards_added": added},
        source_id=src.id,
        created_at=now,
        updated_at=now,
    )
    session.add(e)
    await session.commit()
    return _entry(e)
