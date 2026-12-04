"""What TaleGloss remembers about the learner, and the flashcards it makes on its own.

Conversations and journal checks feed this: facts the learner mentions about themselves, words
they meet, and mistakes they make. The tutor gets a short summary with every request, so it can
bring up their interests, reuse words they are learning and re-check old mistakes. Both
remembering and automatic flashcards can be turned off in Profile.
"""

import re
import uuid
from dataclasses import dataclass
from datetime import UTC, datetime

from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.db.models import LearnerMemory, UserPreferences, VocabularyItem

KINDS = ("fact", "interest", "word", "mistake", "grammar")
_PUNCT = re.compile(r"[^\w\s'’-]+", re.UNICODE)


def normalize(text: str) -> str:
    """The de-duplication key: lower case, no punctuation, single spaces."""
    return " ".join(_PUNCT.sub(" ", text.lower()).split())[:200]


@dataclass(frozen=True)
class MemorySettings:
    remember: bool = True
    auto_cards: bool = True


async def settings_for(session: AsyncSession, user_id: uuid.UUID) -> MemorySettings:
    prefs = await session.get(UserPreferences, user_id)
    s = (prefs.settings if prefs else None) or {}
    return MemorySettings(remember=s.get("remember", True), auto_cards=s.get("auto_cards", True))


async def remember(
    session: AsyncSession,
    user_id: uuid.UUID,
    language: str,
    kind: str,
    text: str,
    detail: str = "",
    source: str = "",
) -> LearnerMemory | None:
    """Adds a memory, or strengthens it if it is already there."""
    text = text.strip()
    key = normalize(text)
    if kind not in KINDS or not key:
        return None
    existing = await session.scalar(
        select(LearnerMemory).where(
            LearnerMemory.user_id == user_id,
            LearnerMemory.language == language,
            LearnerMemory.kind == kind,
            LearnerMemory.key == key,
        )
    )
    now = datetime.now(UTC)
    if existing is not None:
        existing.times += 1
        existing.last_seen_at = now
        if detail:
            existing.detail = detail
        return existing
    m = LearnerMemory(
        user_id=user_id,
        language=language,
        kind=kind,
        key=key,
        text=text[:2000],
        detail=detail[:2000],
        source=source,
        created_at=now,
        last_seen_at=now,
    )
    session.add(m)
    await session.flush()
    return m


async def add_card(
    session: AsyncSession,
    user_id: uuid.UUID,
    language: str,
    *,
    term: str,
    meaning: str,
    notes: str = "",
    context: str = "",
    context_translation: str = "",
    lemma: str = "",
    part_of_speech: str = "",
    source_type: str = "tutor",
    source_ref: str = "",
) -> bool:
    """Adds a flashcard unless one for the same term exists. True if it was added."""
    term = term.strip()[:200]
    if not term:
        return False
    exists = await session.scalar(
        select(func.count())
        .select_from(VocabularyItem)
        .where(
            VocabularyItem.user_id == user_id,
            VocabularyItem.language == language,
            func.lower(VocabularyItem.term) == term.lower(),
        )
    )
    if exists:
        return False
    session.add(
        VocabularyItem(
            user_id=user_id,
            language=language,
            term=term,
            lemma=lemma[:200],
            part_of_speech=part_of_speech[:32],
            meaning=meaning,
            notes=notes,
            context_sentence=context,
            context_translation=context_translation,
            source_type=source_type,
            source_ref=source_ref[:64],
        )
    )
    await session.flush()
    return True


async def learn_from_turn(
    session: AsyncSession,
    user_id: uuid.UUID,
    language: str,
    *,
    said: str,
    corrections: list,
    vocabulary: list,
    facts: list[str],
    source: str,
    source_ref: str = "",
) -> list[str]:
    """Records what a conversation turn or a journal check taught. Returns the new card terms."""
    prefs = await settings_for(session, user_id)
    added: list[str] = []
    if prefs.remember:
        for f in facts:
            await remember(session, user_id, language, "fact", f, source=source)
        for c in corrections:
            await remember(
                session,
                user_id,
                language,
                "mistake",
                f"{c.original} → {c.corrected}",
                detail=c.explanation,
                source=source,
            )
        for v in vocabulary:
            await remember(
                session, user_id, language, "word", v.text, detail=v.meaning, source=source
            )
    if prefs.auto_cards:
        for c in corrections:
            if await add_card(
                session,
                user_id,
                language,
                term=c.corrected,
                # The card's front is the right phrase, so its back is what it means; the grammar
                # point goes in the notes. Answers without a meaning keep the old behaviour.
                meaning=c.meaning or c.explanation,
                notes=(
                    f"You said: {c.original}. {c.explanation}"
                    if c.meaning
                    else f"You said: {c.original}"
                ),
                context=said,
                source_type=source,
                source_ref=source_ref,
            ):
                added.append(c.corrected)
        for v in vocabulary:
            if await add_card(
                session,
                user_id,
                language,
                term=v.text,
                meaning=v.meaning,
                notes=v.notes,
                lemma=v.lemma,
                part_of_speech=v.part_of_speech,
                source_type=source,
                source_ref=source_ref,
            ):
                added.append(v.text)
    return added


async def summary(session: AsyncSession, user_id: uuid.UUID, language: str) -> str:
    """A compact note of what to remember about this learner, for the tutor's context."""
    if not (await settings_for(session, user_id)).remember:
        return ""

    async def latest(kinds: tuple[str, ...], n: int, by_times: bool = False) -> list[LearnerMemory]:
        order = (
            (LearnerMemory.times.desc(), LearnerMemory.last_seen_at.desc())
            if by_times
            else (LearnerMemory.last_seen_at.desc(),)
        )
        return list(
            await session.scalars(
                select(LearnerMemory)
                .where(
                    LearnerMemory.user_id == user_id,
                    LearnerMemory.language == language,
                    LearnerMemory.kind.in_(kinds),
                )
                .order_by(*order)
                .limit(n)
            )
        )

    facts = await latest(("fact", "interest"), 12)
    mistakes = await latest(("mistake",), 6, by_times=True)
    learning = list(
        await session.scalars(
            select(VocabularyItem.term)
            .where(
                VocabularyItem.user_id == user_id,
                VocabularyItem.language == language,
                VocabularyItem.state != "known",
            )
            .order_by(VocabularyItem.created_at.desc())
            .limit(20)
        )
    )
    lines = []
    if facts:
        lines.append("About them: " + "; ".join(m.text for m in facts))
    if learning:
        lines.append("Words they are learning: " + ", ".join(learning))
    if mistakes:
        lines.append(
            "Mistakes they have made: "
            + "; ".join(f"{m.text}" + (f" (x{m.times})" if m.times > 1 else "") for m in mistakes)
        )
    return "\n".join(lines)
