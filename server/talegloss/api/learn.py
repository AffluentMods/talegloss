"""Reviews, courses, lessons and progress."""

import uuid
from datetime import UTC, datetime, timedelta, tzinfo
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from fastapi import APIRouter, Depends, Header, HTTPException, Path, Request, status
from pydantic import BaseModel, Field
from sqlalchemy import and_, case, func, not_, or_, select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.api.deps import claude, learner, require_budget
from talegloss.auth import current_user, get_session
from talegloss.db.models import (
    ActivityDay,
    Book,
    CourseOutline,
    Lesson,
    LessonProgress,
    ReadingProgress,
    User,
    UserPreferences,
    VocabularyItem,
    VocabularyReview,
)
from talegloss.languages import CEFR_LEVELS, LANGUAGES
from talegloss.learning import course as C
from talegloss.learning import memory
from talegloss.learning.srs import Card, preview, review, waited
from talegloss.locks import one_at_a_time

router = APIRouter(prefix="/api", tags=["learn"])

NEW_PER_DAY = 15
XP_PER_REVIEW = 1
XP_PER_LESSON = 10
DEFAULT_DAILY_GOAL = 30
# Scheduled this many days out, a word counts as known in the statistics.
KNOWN_WORD_DAYS = 21
# Where a word came from when the learner saved it themselves. The rest are added automatically
# from conversations, the journal and lessons.
PICKED_BY_HAND = ("manual", "book", "translate")


def _as_utc(dt: datetime) -> datetime:
    return dt if dt.tzinfo else dt.replace(tzinfo=UTC)


def _zone(tz: str | None) -> tzinfo:
    try:
        return ZoneInfo(tz) if tz else UTC
    except (ZoneInfoNotFoundError, ValueError, OSError):  # unknown, or not a zone name at all
        return UTC


def today(tz: str | None, at: datetime | None = None) -> str:
    return (at or datetime.now(UTC)).astimezone(_zone(tz)).strftime("%Y-%m-%d")


def day_start(tz: str | None) -> datetime:
    """When the learner's day began."""
    now = datetime.now(_zone(tz))
    return now.replace(hour=0, minute=0, second=0, microsecond=0).astimezone(UTC)


async def _activity(session: AsyncSession, user: User, tz: str | None) -> ActivityDay:
    """Today's activity, locked so two requests at once both count."""
    key = today(tz)
    find = (
        select(ActivityDay)
        .where(ActivityDay.user_id == user.id, ActivityDay.day == key)
        .with_for_update()
        .execution_options(populate_existing=True)
    )
    day = await session.scalar(find)
    if day is not None:
        return day
    try:
        async with session.begin_nested():
            day = ActivityDay(
                user_id=user.id,
                day=key,
                reviews=0,
                lessons=0,
                xp=0,
                words_read=0,
                seconds_listened=0,
            )
            session.add(day)
    except IntegrityError:  # another request started the day at the same moment
        day = (await session.scalars(find)).one()
    return day


# ---------- reviews ----------


class ReviewCard(BaseModel):
    id: uuid.UUID
    language: str
    term: str
    lemma: str
    meaning: str
    notes: str
    context_sentence: str
    context_translation: str
    state: str
    # The book the word was saved from, when it still exists.
    source_title: str = ""
    # Minutes until the card comes back for each rating: again, hard, good, easy.
    next_minutes: list[int] = []


class ReviewQueue(BaseModel):
    cards: list[ReviewCard]
    due_total: int
    new_available: int
    # These cards aren't due yet: there was nothing else, and more practice was asked for.
    ahead: bool = False


def _card(v: VocabularyItem) -> Card:
    return Card(v.state, float(v.stability or 0), float(v.difficulty or 0), v.reps, v.lapses)


def _waited(v: VocabularyItem, now: datetime) -> float:
    last = _as_utc(v.last_reviewed_at) if v.last_reviewed_at else None
    return waited(last, _as_utc(v.due_at), now)


class RatingIn(BaseModel):
    rating: int = Field(ge=1, le=4)
    # The app's own id for this rating. Sent again (a lost reply, an offline queue), it counts once.
    client_id: str | None = Field(default=None, min_length=1, max_length=64)


class RatingOut(BaseModel):
    state: str
    due_at: datetime
    interval_days: float


class UndoIn(BaseModel):
    client_id: str = Field(min_length=1, max_length=64)


# Known words are due like any other when their time comes.
def _is_due(now: datetime):
    return and_(VocabularyItem.state != "new", VocabularyItem.due_at <= now)


async def new_word_room(session: AsyncSession, user_id: uuid.UUID, tz: str | None) -> int:
    """How many new words may still be introduced: those started today use up the allowance."""
    introduced = (
        await session.scalar(
            select(func.count())
            .select_from(VocabularyItem)
            .where(VocabularyItem.user_id == user_id, VocabularyItem.introduced_at >= day_start(tz))
        )
        or 0
    )
    return max(0, NEW_PER_DAY - introduced)


async def due_counts(session: AsyncSession, user_id: uuid.UUID, tz: str | None) -> dict[str, int]:
    """Per language, what a review started now would hold: words due, plus new ones there is
    room for."""
    room = await new_word_room(session, user_id, tz)
    rows = await session.execute(
        select(
            VocabularyItem.language,
            func.count().filter(_is_due(datetime.now(UTC))),
            func.count().filter(VocabularyItem.state == "new"),
        )
        .where(VocabularyItem.user_id == user_id)
        .group_by(VocabularyItem.language)
    )
    return {language: ready + min(fresh, room) for language, ready, fresh in rows}


async def _review_cards(
    session: AsyncSession, user: User, items: list[VocabularyItem], now: datetime
) -> list[ReviewCard]:
    book_ids = set()
    for v in items:
        if v.source_type == "book" and v.source_ref:
            try:
                book_ids.add(uuid.UUID(v.source_ref.split(":")[0]))
            except ValueError:
                continue
    titles = (
        {
            str(i): t
            for i, t in await session.execute(
                select(Book.id, Book.title).where(Book.user_id == user.id, Book.id.in_(book_ids))
            )
        }
        if book_ids
        else {}
    )
    return [
        ReviewCard(
            id=v.id,
            language=v.language,
            term=v.term,
            lemma=v.lemma,
            meaning=v.meaning,
            notes=v.notes,
            context_sentence=v.context_sentence,
            context_translation=v.context_translation,
            state=v.state,
            source_title=(
                titles.get(v.source_ref.split(":")[0], "") if v.source_type == "book" else ""
            ),
            next_minutes=preview(_card(v), now, _waited(v, now)),
        )
        for v in items
    ]


@router.get("/review", response_model=ReviewQueue)
async def review_queue(
    language: str | None = None,
    limit: int = 30,
    ahead: bool = False,
    x_timezone: str | None = Header(default=None),
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> ReviewQueue:
    """The next cards. With `ahead`, when nothing is due, the ones that will be due soonest."""
    now = datetime.now(UTC)
    limit = max(1, min(limit, 200))
    mine = [VocabularyItem.user_id == user.id]
    if language:
        mine.append(VocabularyItem.language == language)
    due_total, new_total = (
        await session.execute(
            select(
                func.count().filter(_is_due(now)),
                func.count().filter(VocabularyItem.state == "new"),
            ).where(*mine)
        )
    ).one()
    items = list(
        await session.scalars(
            select(VocabularyItem)
            .where(*mine, _is_due(now))
            .order_by(VocabularyItem.due_at)
            .limit(limit)
        )
    )
    new_room = await new_word_room(session, user.id, x_timezone)
    if len(items) < limit and new_room:
        # Words the learner picked come before the ones added for them.
        by_hand = case((VocabularyItem.source_type.in_(PICKED_BY_HAND), 0), else_=1)
        items += await session.scalars(
            select(VocabularyItem)
            .where(*mine, VocabularyItem.state == "new")
            .order_by(by_hand, VocabularyItem.created_at)
            .limit(min(new_room, limit - len(items)))
        )
    early = ahead and not items
    if early:
        items = list(
            await session.scalars(
                select(VocabularyItem)
                .where(*mine, VocabularyItem.state != "new")
                .order_by(VocabularyItem.due_at)
                .limit(limit)
            )
        )
    return ReviewQueue(
        cards=await _review_cards(session, user, items, now),
        due_total=due_total,
        new_available=min(new_total, new_room),
        ahead=early and bool(items),
    )


SCHEDULE = ("state", "stability", "difficulty", "reps", "lapses")
TIMES = ("due_at", "last_reviewed_at", "introduced_at")


def _schedule(v: VocabularyItem) -> dict:
    times = {k: getattr(v, k) for k in TIMES}
    return {k: getattr(v, k) for k in SCHEDULE} | {
        k: _as_utc(t).isoformat() if t else None for k, t in times.items()
    }


async def _review_by_client_id(
    session: AsyncSession, user: User, client_id: str
) -> VocabularyReview | None:
    return await session.scalar(
        select(VocabularyReview)
        .where(VocabularyReview.user_id == user.id, VocabularyReview.client_id == client_id)
        .execution_options(populate_existing=True)
    )


async def _locked_item(
    session: AsyncSession, user: User, item_id: uuid.UUID
) -> VocabularyItem | None:
    return await session.scalar(
        select(VocabularyItem)
        .where(VocabularyItem.id == item_id, VocabularyItem.user_id == user.id)
        .with_for_update()
        .execution_options(populate_existing=True)
    )


@router.post("/review/undo", response_model=ReviewCard)
async def undo_rating(
    body: UndoIn,
    x_timezone: str | None = Header(default=None),
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> ReviewCard:
    """Puts a card back as it was before a rating. Asking twice does no harm."""
    done = await _review_by_client_id(session, user, body.client_id)
    item = await _locked_item(session, user, done.vocabulary_id) if done else None
    if done is None or item is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "There's no such review to undo.")
    done = await _review_by_client_id(session, user, body.client_id)  # as it is under the lock
    now = datetime.now(UTC)
    if done.before.get("undone"):
        return (await _review_cards(session, user, [item], now))[0]
    later = await session.scalars(
        select(VocabularyReview).where(
            VocabularyReview.vocabulary_id == item.id,
            VocabularyReview.reviewed_at > done.reviewed_at,
        )
    )
    if any(not (r.before or {}).get("undone") for r in later):
        raise HTTPException(
            status.HTTP_409_CONFLICT, "This word was reviewed again since, so it can't be undone."
        )
    before = done.before["schedule"]
    for k in SCHEDULE:
        setattr(item, k, before[k])
    for k in TIMES:
        setattr(item, k, datetime.fromisoformat(before[k]) if before[k] else None)
    # Kept, marked as undone: the same rating arriving late must not count after all.
    done.before = {**done.before, "undone": True}
    day = await session.scalar(
        select(ActivityDay)
        .where(
            ActivityDay.user_id == user.id,
            ActivityDay.day == today(x_timezone, _as_utc(done.reviewed_at)),
        )
        .with_for_update()
        .execution_options(populate_existing=True)
    )
    if day is not None:
        day.reviews = max(0, day.reviews - 1)
        day.xp = max(0, day.xp - XP_PER_REVIEW)
    await session.commit()
    return (await _review_cards(session, user, [item], now))[0]


@router.post("/review/{item_id}", response_model=RatingOut)
async def rate(
    item_id: uuid.UUID,
    body: RatingIn,
    x_timezone: str | None = Header(default=None),
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> RatingOut:
    item = await _locked_item(session, user, item_id)
    if item is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Not found")
    if body.client_id:
        done = await _review_by_client_id(session, user, body.client_id)
        if done is not None:
            return RatingOut.model_validate(done.before["answer"])
    now = datetime.now(UTC)
    before = _schedule(item)
    result = review(_card(item), body.rating, now, passed=_waited(item, now))
    for k in SCHEDULE:
        setattr(item, k, getattr(result.card, k))
    item.due_at = result.due
    item.last_reviewed_at = now
    item.introduced_at = item.introduced_at or now
    answer = RatingOut(
        state=item.state, due_at=item.due_at, interval_days=round(result.interval_days, 2)
    )
    session.add(
        VocabularyReview(
            user_id=user.id,
            vocabulary_id=item.id,
            language=item.language,
            rating=body.rating,
            interval_days=result.interval_days,
            reviewed_at=now,
            client_id=body.client_id,
            before={"schedule": before, "answer": answer.model_dump(mode="json")},
        )
    )
    try:
        await session.flush()
        day = await _activity(session, user, x_timezone)
        day.reviews += 1
        day.xp += XP_PER_REVIEW
        await session.commit()
    except IntegrityError:
        # The same rating, sent twice at the same moment.
        await session.rollback()
        await session.refresh(user)  # a rollback forgets what was loaded, the user too
        done = await _review_by_client_id(session, user, body.client_id) if body.client_id else None
        if done is None:
            raise
        return RatingOut.model_validate(done.before["answer"])
    return answer


# ---------- course ----------


class LessonSummary(BaseModel):
    unit_index: int
    lesson_index: int
    title: str
    focus: str
    completed: bool
    best_score: float


class UnitOut(BaseModel):
    index: int
    title: str
    situation: str
    grammar: str
    lessons: list[LessonSummary]


class CourseOut(BaseModel):
    language: str
    level: str
    units: list[UnitOut]
    next_lesson: LessonSummary | None


# Course outlines and lessons are shared and written once. Screens often ask for the same one at
# the same moment (Home and Learn after a language switch, a double tap), so writing goes one at a
# time per key: the second caller waits and reads what the first one wrote instead of paying again.
# Each wait and each model call is preceded by a commit, which gives the database connection back.


async def _outline(
    request: Request, session: AsyncSession, user: User, language: str, level: str
) -> C.Outline:
    row = await session.get(CourseOutline, (language, level))
    if row is not None:
        return C.Outline.model_validate(row.outline)
    await session.commit()
    async with one_at_a_time("outline", language, level):
        row = await session.get(CourseOutline, (language, level), populate_existing=True)
        if row is not None:
            return C.Outline.model_validate(row.outline)
        return await _write_outline(request, session, user, language, level)


async def _write_outline(
    request: Request, session: AsyncSession, user: User, language: str, level: str
) -> C.Outline:
    await require_budget(session, user)
    ctx = await learner(session, user, language)
    await session.commit()
    outline = await claude(request).structured(
        **C.outline_request(ctx.language, level), purpose="course.outline", user_id=user.id
    )
    for ui, u in enumerate(outline.units):
        u.index = ui
        for li, les in enumerate(u.lessons):
            les.index = li
    session.add(CourseOutline(language=language, level=level, outline=outline.model_dump()))
    try:
        await session.commit()
    except IntegrityError:
        # Written by another process meanwhile: use that one, so every learner sees the same course.
        await session.rollback()
        await session.refresh(user)
        row = await session.get(CourseOutline, (language, level), populate_existing=True)
        if row is None:
            raise
        return C.Outline.model_validate(row.outline)
    return outline


@router.get("/course", response_model=CourseOut)
async def get_course(
    request: Request,
    language: str | None = None,
    level: str | None = None,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> CourseOut:
    ctx = await learner(session, user, language)
    lvl = level if level in CEFR_LEVELS else ctx.level
    outline = await _outline(request, session, user, ctx.language.code, lvl)
    done = {
        (lesson.unit_index, lesson.lesson_index): p
        for lesson, p in (
            await session.execute(
                select(Lesson, LessonProgress)
                .join(LessonProgress, LessonProgress.lesson_id == Lesson.id)
                .where(
                    LessonProgress.user_id == user.id,
                    Lesson.language == ctx.language.code,
                    Lesson.level == lvl,
                )
            )
        ).all()
    }
    units, next_lesson = [], None
    for u in outline.units:
        lessons = []
        for les in u.lessons:
            p = done.get((u.index, les.index))
            s = LessonSummary(
                unit_index=u.index,
                lesson_index=les.index,
                title=les.title,
                focus=les.focus,
                completed=bool(p and p.completed_at),
                best_score=p.best_score if p else 0.0,
            )
            lessons.append(s)
            if next_lesson is None and not s.completed:
                next_lesson = s
        units.append(
            UnitOut(
                index=u.index,
                title=u.title,
                situation=u.situation,
                grammar=u.grammar,
                lessons=lessons,
            )
        )
    return CourseOut(language=ctx.language.code, level=lvl, units=units, next_lesson=next_lesson)


class LessonOut(BaseModel):
    id: uuid.UUID
    language: str
    level: str
    unit_index: int
    lesson_index: int
    content: C.LessonContent


def _lesson_out(row: Lesson) -> LessonOut:
    return LessonOut(
        id=row.id,
        language=row.language,
        level=row.level,
        unit_index=row.unit_index,
        lesson_index=row.lesson_index,
        content=C.LessonContent.model_validate(row.content),
    )


@router.get("/lessons/{language}/{level}/{unit}/{index}", response_model=LessonOut)
async def get_lesson(
    language: str,
    level: str,
    request: Request,
    unit: int = Path(ge=0),
    index: int = Path(ge=0),
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> LessonOut:
    if level not in CEFR_LEVELS:
        raise HTTPException(404, "Unknown level")
    if language not in LANGUAGES:
        raise HTTPException(404, f"Unsupported language {language}")
    find = (
        select(Lesson)
        .where(
            Lesson.language == language,
            Lesson.level == level,
            Lesson.unit_index == unit,
            Lesson.lesson_index == index,
        )
        .execution_options(populate_existing=True)
    )
    row = await session.scalar(find)
    if row is None:
        await session.commit()
        async with one_at_a_time("lesson", language, level, unit, index):
            row = await session.scalar(find)
            if row is None:
                content = await _write_lesson(
                    request, session, user, language, level, unit, index, "course.lesson"
                )
                row = Lesson(
                    language=language,
                    level=level,
                    unit_index=unit,
                    lesson_index=index,
                    title=content.title[:200],
                    content=content.model_dump(),
                )
                session.add(row)
                try:
                    await session.commit()
                except IntegrityError:  # written by another process meanwhile: use that one
                    await session.rollback()
                    row = (await session.scalars(find)).one()
    return _lesson_out(row)


@router.post("/lessons/{lesson_id}/regenerate", response_model=LessonOut)
async def regenerate_lesson(
    lesson_id: uuid.UUID,
    request: Request,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> LessonOut:
    """Writes the lesson again, for one with mistakes in it. Everyone's progress stays."""
    row = await session.get(Lesson, lesson_id)
    if row is None:
        raise HTTPException(404, "Not found")
    seen = row.content
    place = (row.language, row.level, row.unit_index, row.lesson_index)
    await session.commit()
    async with one_at_a_time("lesson", *place):
        await session.refresh(row)
        # Different already: someone else, or a second tap, has just had it rewritten.
        if _without_accepted(row.content) == _without_accepted(seen):
            content = await _write_lesson(
                request, session, user, *place, purpose="course.regenerate"
            )
            row.title = content.title[:200]
            row.content = content.model_dump()
            await session.commit()
    return _lesson_out(row)


def _without_accepted(content: dict) -> dict:
    """The lesson as it was written, without the answers approved since."""
    exercises = [{**ex, "accepted": []} for ex in content.get("exercises", [])]
    return {**content, "exercises": exercises}


async def _write_lesson(
    request: Request,
    session: AsyncSession,
    user: User,
    language: str,
    level: str,
    unit: int,
    index: int,
    purpose: str,
) -> C.LessonContent:
    outline = await _outline(request, session, user, language, level)
    try:
        u = outline.units[unit]
        les = u.lessons[index]
    except IndexError as e:
        raise HTTPException(404, "No such lesson") from e
    earlier = await session.scalars(
        select(Lesson.content)
        .where(
            Lesson.language == language,
            Lesson.level == level,
            or_(
                Lesson.unit_index < unit,
                (Lesson.unit_index == unit) & (Lesson.lesson_index < index),
            ),
        )
        .order_by(Lesson.unit_index, Lesson.lesson_index)
    )
    previous_vocab = [v["target"] for c in earlier for v in c.get("vocabulary", [])]
    ctx = await learner(session, user, language)
    for _ in range(2):
        await require_budget(session, user)
        await session.commit()
        written = await claude(request).structured(
            **C.lesson_request(ctx.language, level, u, les, previous_vocab),
            purpose=purpose,
            user_id=user.id,
        )
        content = C.cleaned(written)
        kept, lost = len(content.exercises), len(written.exercises) - len(content.exercises)
        if kept and (kept >= C.MIN_EXERCISES or not lost):
            return content
    raise HTTPException(502, "The lesson didn't come out right. Try again.")


class CheckIn(BaseModel):
    exercise: int = Field(ge=0)
    answer: str = Field(min_length=1, max_length=500)


@router.post("/lessons/{lesson_id}/check", response_model=C.AnswerCheck)
async def check_answer(
    lesson_id: uuid.UUID,
    body: CheckIn,
    request: Request,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> C.AnswerCheck:
    """For typed answers that don't match the accepted list: is it still correct?"""
    row = await session.get(Lesson, lesson_id)
    if row is None:
        raise HTTPException(404, "Not found")
    content = C.LessonContent.model_validate(row.content)
    try:
        ex = content.exercises[body.exercise]
    except IndexError as e:
        raise HTTPException(404, "No such exercise") from e
    if C.plain(body.answer) in {C.plain(a) for a in (ex.answer, *ex.accepted)} - {""}:
        return C.AnswerCheck(correct=True, feedback="Correct.")
    await require_budget(session, user)
    ctx = await learner(session, user, row.language)
    await session.commit()
    result = await claude(request).structured(
        **C.check_request(ctx.language, ex, body.answer), user_id=user.id
    )
    if (
        result.correct
        and ex.type in ("type_translation", "build_sentence", "fill_gap")
        and len(body.answer) <= 2 * len(ex.answer) + 20
    ):
        await _accept(session, row.id, body.exercise, ex.answer, body.answer.strip())
    return result


MAX_ACCEPTED = 30


async def _accept(
    session: AsyncSession, lesson_id: uuid.UUID, index: int, expected: str, answer: str
) -> None:
    """Remembers an approved answer, so the next learner who gives it is told at once, free."""
    row = await session.scalar(
        select(Lesson)
        .where(Lesson.id == lesson_id)
        .with_for_update()
        .execution_options(populate_existing=True)
    )
    exercises = list(row.content.get("exercises", [])) if row else []
    if index >= len(exercises) or exercises[index].get("answer") != expected:
        return  # the lesson was rewritten meanwhile
    accepted = exercises[index].get("accepted", [])
    if len(accepted) < MAX_ACCEPTED and answer not in accepted:
        exercises[index] = {**exercises[index], "accepted": [*accepted, answer]}
        row.content = {**row.content, "exercises": exercises}
    await session.commit()


class CompleteIn(BaseModel):
    correct: int = Field(ge=0)
    total: int = Field(ge=1)


class CompleteOut(BaseModel):
    xp: int
    best_score: float


@router.post("/lessons/{lesson_id}/complete", response_model=CompleteOut)
async def complete_lesson(
    lesson_id: uuid.UUID,
    body: CompleteIn,
    x_timezone: str | None = Header(default=None),
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> CompleteOut:
    row = await session.get(Lesson, lesson_id)
    if row is None:
        raise HTTPException(404, "Not found")
    score = min(1.0, body.correct / body.total)
    await session.commit()
    async with one_at_a_time("complete", user.id, lesson_id):
        p = await session.get(LessonProgress, (user.id, lesson_id), populate_existing=True)
        if p is None:
            p = LessonProgress(user_id=user.id, lesson_id=lesson_id, best_score=0.0, attempts=0)
            session.add(p)
        p.attempts += 1
        p.best_score = max(p.best_score, score)
        if score >= 0.6 and p.completed_at is None:
            p.completed_at = datetime.now(UTC)
        # Lesson words go into the review deck, with the lesson as their source.
        for v in C.LessonContent.model_validate(row.content).vocabulary:
            await memory.add_card(
                session,
                user.id,
                row.language,
                term=v.target,
                meaning=v.english,
                source_type="lesson",
                source_ref=str(row.id),
            )
        xp = round(XP_PER_LESSON * (0.5 + score))
        day = await _activity(session, user, x_timezone)
        day.lessons += 1
        day.xp += xp
        await session.commit()
    return CompleteOut(xp=xp, best_score=p.best_score)


# ---------- progress ----------


class ProgressOut(BaseModel):
    today_xp: int
    daily_goal: int
    streak_days: int
    reviews_due: int
    words_total: int
    words_known: int
    words_learning: int
    lessons_completed: int
    books_in_progress: int
    last_7_days: list[dict]


class ActivityIn(BaseModel):
    words_read: int = Field(default=0, ge=0, le=100000)
    seconds_listened: int = Field(default=0, ge=0, le=86400)


@router.post("/activity", status_code=status.HTTP_204_NO_CONTENT)
async def record_activity(
    body: ActivityIn,
    x_timezone: str | None = Header(default=None),
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> None:
    day = await _activity(session, user, x_timezone)

    def points() -> int:
        return day.words_read // 100 + day.seconds_listened // 300

    # From the day's total: many short reads add up instead of each rounding down to nothing.
    had = points()
    day.words_read += body.words_read
    day.seconds_listened += body.seconds_listened
    day.xp += points() - had
    await session.commit()


@router.get("/progress", response_model=ProgressOut)
async def progress(
    language: str | None = None,
    x_timezone: str | None = Header(default=None),
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> ProgressOut:
    days = {
        d.day: d
        for d in await session.scalars(
            select(ActivityDay)
            .where(ActivityDay.user_id == user.id)
            .order_by(ActivityDay.day.desc())
            .limit(400)
        )
    }
    key = today(x_timezone)
    cursor = datetime.strptime(key, "%Y-%m-%d")
    streak = 0
    if key not in days or days[key].xp == 0:
        cursor -= timedelta(days=1)  # today not done yet doesn't break the streak
    while (d := days.get(cursor.strftime("%Y-%m-%d"))) and d.xp > 0:
        streak += 1
        cursor -= timedelta(days=1)
    # Known: scheduled at least three weeks out.
    solid = and_(
        VocabularyItem.state.in_(("review", "known")), VocabularyItem.stability >= KNOWN_WORD_DAYS
    )
    words = select(
        func.count(),
        func.count().filter(solid),
        func.count().filter(and_(VocabularyItem.state != "new", not_(solid))),
    ).where(VocabularyItem.user_id == user.id)
    lessons = (
        select(func.count())
        .select_from(LessonProgress)
        .join(Lesson, Lesson.id == LessonProgress.lesson_id)
        .where(LessonProgress.user_id == user.id, LessonProgress.completed_at.is_not(None))
    )
    books = (
        select(func.count())
        .select_from(ReadingProgress)
        .join(Book, Book.id == ReadingProgress.book_id)
        .where(
            ReadingProgress.user_id == user.id,
            ReadingProgress.percent < 0.98,
            ReadingProgress.finished_at.is_(None),
        )
    )
    if language:
        words = words.where(VocabularyItem.language == language)
        lessons = lessons.where(Lesson.language == language)
        books = books.where(Book.language == language)
    words_total, words_known, words_learning = (await session.execute(words)).one()
    ready, fresh = (
        await session.execute(
            select(
                func.count().filter(_is_due(datetime.now(UTC))),
                func.count().filter(VocabularyItem.state == "new"),
            ).where(
                VocabularyItem.user_id == user.id,
                *([VocabularyItem.language == language] if language else []),
            )
        )
    ).one()
    reviews_due = ready + min(fresh, await new_word_room(session, user.id, x_timezone))
    prefs = await session.get(UserPreferences, user.id)
    goal = (
        int((prefs.settings or {}).get("daily_goal", DEFAULT_DAILY_GOAL))
        if prefs
        else DEFAULT_DAILY_GOAL
    )
    last7 = []
    for i in range(6, -1, -1):
        k = (datetime.strptime(key, "%Y-%m-%d") - timedelta(days=i)).strftime("%Y-%m-%d")
        d = days.get(k)
        last7.append(
            {
                "day": k,
                "xp": d.xp if d else 0,
                "reviews": d.reviews if d else 0,
                "lessons": d.lessons if d else 0,
            }
        )
    return ProgressOut(
        today_xp=days[key].xp if key in days else 0,
        daily_goal=goal,
        streak_days=streak,
        reviews_due=reviews_due,
        words_total=words_total,
        words_known=words_known,
        words_learning=words_learning,
        lessons_completed=await session.scalar(lessons) or 0,
        books_in_progress=await session.scalar(books) or 0,
        last_7_days=last7,
    )
