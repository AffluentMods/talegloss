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

from sqlalchemy import func, or_, select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.db.models import LearnerMemory, UserPreferences, VocabularyItem

KINDS = ("fact", "interest", "word", "mistake", "grammar")
_PUNCT = re.compile(r"[^\w\s'’-]+", re.UNICODE)


def normalize(text: str) -> str:
    """The de-duplication key: lower case, no punctuation, single spaces."""
    return " ".join(_PUNCT.sub(" ", text.lower()).split())[:200]


# Words that don't tell two facts about someone apart ("works as a nurse", "is a nurse").
_FILLER = set(
    "a an the is are was be been has have had having do does of in on at to for as and with who "
    "their his her its they he she it that this very really also currently works work working job "
    "called named name learner user".split()
)
_NEGATION = {"not", "no", "never", "without", "doesn't", "don't", "isn't", "hasn't", "didn't"}


def _gist(text: str) -> tuple[frozenset[str], bool]:
    words = normalize(text).replace("’", "'").split()
    return frozenset(w for w in words if w not in _FILLER | _NEGATION), any(
        w in _NEGATION for w in words
    )


def same_fact(a: str, b: str) -> bool:
    """Whether two notes about the learner say the same thing in slightly different words."""
    if normalize(a) == normalize(b):
        return True
    (x, not_x), (y, not_y) = _gist(a), _gist(b)
    if not x or not y or not_x != not_y:
        return False
    small, large = sorted((x, y), key=len)
    return x == y or (len(small) >= 2 and small <= large) or len(x & y) / len(x | y) >= 0.75


def remembered(user_id: uuid.UUID, language: str):
    """What applies while learning `language`: facts about the person hold in every language."""
    return (
        LearnerMemory.user_id == user_id,
        or_(LearnerMemory.language == language, LearnerMemory.kind.in_(("fact", "interest"))),
    )


async def known_facts(session: AsyncSession, user_id: uuid.UUID, limit: int = 40) -> list[str]:
    """The latest facts about the learner, so a request can ask for new ones only."""
    return list(
        await session.scalars(
            select(LearnerMemory.text)
            .where(LearnerMemory.user_id == user_id, LearnerMemory.kind.in_(("fact", "interest")))
            .order_by(LearnerMemory.last_seen_at.desc())
            .limit(limit)
        )
    )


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
    find = select(LearnerMemory).where(
        LearnerMemory.user_id == user_id,
        LearnerMemory.language == language,
        LearnerMemory.kind == kind,
        LearnerMemory.key == key,
    )
    existing = await session.scalar(find)
    if existing is None and kind in ("fact", "interest"):
        others = await session.scalars(
            select(LearnerMemory)
            .where(LearnerMemory.user_id == user_id, LearnerMemory.kind.in_(("fact", "interest")))
            .order_by(LearnerMemory.last_seen_at.desc())
            .limit(500)
        )
        existing = next((m for m in others if same_fact(m.text, text)), None)
        if existing is not None and len(text) > len(existing.text):
            existing.text = text[:2000]  # the fuller wording of the same thing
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
    try:
        async with session.begin_nested():
            session.add(m)
    except IntegrityError:  # another request noted the same thing at the same moment
        return await session.scalar(find)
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
    try:
        async with session.begin_nested():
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
    except IntegrityError:  # saved by another request at the same moment
        return False
    return True


# Automatic word cards one conversation may add. A long talk would otherwise fill the review queue
# with words nobody chose. Corrections always become cards.
MAX_WORD_CARDS = 12


async def _cards_from(session: AsyncSession, user_id: uuid.UUID, source_ref: str) -> int:
    return (
        await session.scalar(
            select(func.count())
            .select_from(VocabularyItem)
            .where(VocabularyItem.user_id == user_id, VocabularyItem.source_ref == source_ref)
        )
        or 0
    )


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
    max_word_cards: int | None = None,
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
        room = len(vocabulary)
        if max_word_cards is not None:
            room = max_word_cards - await _cards_from(session, user_id, source_ref)
        for v in vocabulary[: max(0, room)]:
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


async def summary(
    session: AsyncSession, user_id: uuid.UUID, language: str, max_mistakes: int = 6
) -> str:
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
                    *remembered(user_id, language),
                    LearnerMemory.kind.in_(kinds),
                )
                .order_by(*order)
                .limit(n)
            )
        )

    facts = await latest(("fact", "interest"), 12)
    mistakes = await latest(("mistake",), max_mistakes, by_times=True)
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
