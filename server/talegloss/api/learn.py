"""Reviews, courses, lessons and progress."""

import asyncio
import uuid
from collections import defaultdict
from datetime import UTC, datetime, timedelta
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from fastapi import APIRouter, Depends, Header, HTTPException, Request, status
from pydantic import BaseModel, Field
from sqlalchemy import func, or_, select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.ai.models import ModelRole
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
from talegloss.languages import CEFR_LEVELS
from talegloss.learning import course as C
from talegloss.learning.srs import Card, preview, review

router = APIRouter(prefix="/api", tags=["learn"])

NEW_PER_DAY = 15
XP_PER_REVIEW = 1
XP_PER_LESSON = 10
DEFAULT_DAILY_GOAL = 30


def _as_utc(dt: datetime) -> datetime:
    return dt if dt.tzinfo else dt.replace(tzinfo=UTC)


def today(tz: str | None) -> str:
    try:
        zone = ZoneInfo(tz) if tz else UTC
    except ZoneInfoNotFoundError:
        zone = UTC
    return datetime.now(zone).strftime("%Y-%m-%d")


async def _activity(session: AsyncSession, user: User, tz: str | None) -> ActivityDay:
    key = today(tz)
    day = await session.get(ActivityDay, (user.id, key))
    if day is None:
        day = ActivityDay(
            user_id=user.id, day=key, reviews=0, lessons=0, xp=0, words_read=0, seconds_listened=0
        )
        session.add(day)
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


def _card(v: VocabularyItem) -> Card:
    return Card(v.state, float(v.stability or 0), float(v.difficulty or 0), v.reps, v.lapses)


class RatingIn(BaseModel):
    rating: int = Field(ge=1, le=4)


class RatingOut(BaseModel):
    state: str
    due_at: datetime
    interval_days: float


async def new_word_room(session: AsyncSession, user_id: uuid.UUID, now: datetime) -> int:
    """How many new words may still be introduced: those started today use up the allowance."""
    introduced = (
        await session.scalar(
            select(func.count(func.distinct(VocabularyReview.vocabulary_id))).where(
                VocabularyReview.user_id == user_id,
                VocabularyReview.reviewed_at >= now - timedelta(hours=24),
                VocabularyReview.interval_days == 0,
            )
        )
        or 0
    )
    return max(0, NEW_PER_DAY - introduced)


@router.get("/review", response_model=ReviewQueue)
async def review_queue(
    language: str | None = None,
    limit: int = 30,
    x_timezone: str | None = Header(default=None),
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> ReviewQueue:
    now = datetime.now(UTC)
    base = select(VocabularyItem).where(
        VocabularyItem.user_id == user.id, VocabularyItem.state != "known"
    )
    if language:
        base = base.where(VocabularyItem.language == language)
    due_q = base.where(VocabularyItem.state != "new", VocabularyItem.due_at <= now)
    due = list(
        await session.scalars(due_q.order_by(VocabularyItem.due_at).limit(max(1, min(limit, 200))))
    )
    due_total = await session.scalar(select(func.count()).select_from(due_q.subquery())) or 0

    new_room = await new_word_room(session, user.id, now)
    new_q = base.where(VocabularyItem.state == "new")
    new_total = await session.scalar(select(func.count()).select_from(new_q.subquery())) or 0
    fresh = list(
        await session.scalars(
            new_q.order_by(VocabularyItem.created_at).limit(min(new_room, max(0, limit - len(due))))
        )
    )

    book_ids = set()
    for v in due + fresh:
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

    cards = [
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
            next_minutes=preview(_card(v), now),
        )
        for v in due + fresh
    ]
    return ReviewQueue(cards=cards, due_total=due_total, new_available=min(new_total, new_room))


@router.post("/review/{item_id}", response_model=RatingOut)
async def rate(
    item_id: uuid.UUID,
    body: RatingIn,
    x_timezone: str | None = Header(default=None),
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> RatingOut:
    item = await session.get(VocabularyItem, item_id)
    if item is None or item.user_id != user.id:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Not found")
    now = datetime.now(UTC)
    result = review(
        _card(item),
        body.rating,
        now,
    )
    c = result.card
    item.state, item.stability, item.difficulty, item.reps, item.lapses = (
        c.state,
        c.stability,
        c.difficulty,
        c.reps,
        c.lapses,
    )
    item.due_at = result.due
    item.last_reviewed_at = now
    session.add(
        VocabularyReview(
            user_id=user.id,
            vocabulary_id=item.id,
            language=item.language,
            rating=body.rating,
            interval_days=result.interval_days,
        )
    )
    day = await _activity(session, user, x_timezone)
    day.reviews += 1
    day.xp += XP_PER_REVIEW
    await session.commit()
    return RatingOut(
        state=item.state, due_at=item.due_at, interval_days=round(result.interval_days, 2)
    )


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
# the same moment (Home and Learn after a language switch, a double tap), so creation is serialised
# per key: the second caller waits and reads what the first one wrote instead of paying again.
_creating: defaultdict[tuple, asyncio.Lock] = defaultdict(asyncio.Lock)


async def _outline(
    request: Request, session: AsyncSession, user: User, language: str, level: str
) -> C.Outline:
    row = await session.get(CourseOutline, (language, level))
    if row is not None:
        return C.Outline.model_validate(row.outline)
    async with _creating[("outline", language, level)]:
        row = await session.get(CourseOutline, (language, level), populate_existing=True)
        if row is not None:
            return C.Outline.model_validate(row.outline)
        return await _write_outline(request, session, user, language, level)


async def _write_outline(
    request: Request, session: AsyncSession, user: User, language: str, level: str
) -> C.Outline:
    await require_budget(session, user)
    ctx = await learner(session, user, language)
    outline = await claude(request).structured(
        role=ModelRole.STANDARD,
        purpose="course.outline",
        system=C.course_system(ctx.language, level),
        messages=[{"role": "user", "content": C.outline_prompt(level)}],
        output_model=C.Outline,
        user_id=user.id,
        max_tokens=8000,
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


@router.get("/lessons/{language}/{level}/{unit}/{index}", response_model=LessonOut)
async def get_lesson(
    language: str,
    level: str,
    unit: int,
    index: int,
    request: Request,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> LessonOut:
    if level not in CEFR_LEVELS:
        raise HTTPException(404, "Unknown level")

    def find():
        return select(Lesson).where(
            Lesson.language == language,
            Lesson.level == level,
            Lesson.unit_index == unit,
            Lesson.lesson_index == index,
        )

    row = await session.scalar(find())
    if row is None:
        async with _creating[("lesson", language, level, unit, index)]:
            row = await session.scalar(find().execution_options(populate_existing=True))
            if row is None:
                row = await _write_lesson(request, session, user, language, level, unit, index)
    return LessonOut(
        id=row.id,
        language=row.language,
        level=row.level,
        unit_index=row.unit_index,
        lesson_index=row.lesson_index,
        content=C.LessonContent.model_validate(row.content),
    )


async def _write_lesson(
    request: Request,
    session: AsyncSession,
    user: User,
    language: str,
    level: str,
    unit: int,
    index: int,
) -> Lesson:
    outline = await _outline(request, session, user, language, level)
    try:
        u = outline.units[unit]
        les = u.lessons[index]
    except IndexError as e:
        raise HTTPException(404, "No such lesson") from e
    earlier = await session.scalars(
        select(Lesson.content).where(
            Lesson.language == language,
            Lesson.level == level,
            or_(
                Lesson.unit_index < unit,
                (Lesson.unit_index == unit) & (Lesson.lesson_index < index),
            ),
        )
    )
    previous_vocab = [v["target"] for c in earlier for v in c.get("vocabulary", [])]
    await require_budget(session, user)
    ctx = await learner(session, user, language)
    content = await claude(request).structured(
        role=ModelRole.STANDARD,
        purpose="course.lesson",
        system=C.course_system(ctx.language, level),
        messages=[{"role": "user", "content": C.lesson_prompt(u, les, previous_vocab)}],
        output_model=C.LessonContent,
        user_id=user.id,
        max_tokens=10000,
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
    except IntegrityError:
        # Written by another process meanwhile: use that one.
        await session.rollback()
        found = await session.scalar(
            select(Lesson)
            .where(
                Lesson.language == language,
                Lesson.level == level,
                Lesson.unit_index == unit,
                Lesson.lesson_index == index,
            )
            .execution_options(populate_existing=True)
        )
        if found is None:
            raise
        return found
    return row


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
    await require_budget(session, user)
    ctx = await learner(session, user, row.language)
    return await claude(request).structured(
        role=ModelRole.FAST,
        purpose="course.check",
        system=f"You grade answers in a {ctx.language.name} course for English speakers. Accept any answer a "
        "native speaker would consider correct and natural for the meaning, ignoring capitalisation and final "
        "punctuation. Missing accents are a mistake only if they change the word.",
        messages=[
            {
                "role": "user",
                "content": f"Task: {ex.instruction}\nEnglish: {ex.english}\nExpected: {ex.answer}\n"
                f"Also accepted: {'; '.join(ex.accepted) or '-'}\nLearner answered: {body.answer}",
            }
        ],
        output_model=C.AnswerCheck,
        user_id=user.id,
        max_tokens=500,
    )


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
    p = await session.get(LessonProgress, (user.id, lesson_id))
    if p is None:
        p = LessonProgress(user_id=user.id, lesson_id=lesson_id, best_score=0.0, attempts=0)
        session.add(p)
    p.attempts += 1
    p.best_score = max(p.best_score, score)
    if score >= 0.6 and p.completed_at is None:
        p.completed_at = datetime.now(UTC)
    # Lesson words go into the review deck, with the lesson as their source.
    content = C.LessonContent.model_validate(row.content)
    for v in content.vocabulary:
        exists = await session.scalar(
            select(VocabularyItem.id).where(
                VocabularyItem.user_id == user.id,
                VocabularyItem.language == row.language,
                VocabularyItem.term == v.target,
            )
        )
        if exists is None:
            session.add(
                VocabularyItem(
                    user_id=user.id,
                    language=row.language,
                    term=v.target[:200],
                    meaning=v.english,
                    source_type="lesson",
                    source_ref=str(row.id),
                )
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
    day.words_read += body.words_read
    day.seconds_listened += body.seconds_listened
    day.xp += (
        body.words_read // 100 + body.seconds_listened // 300
    )  # reading and listening count too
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
    vq = select(VocabularyItem).where(VocabularyItem.user_id == user.id)
    if language:
        vq = vq.where(VocabularyItem.language == language)
    words = list(await session.scalars(vq))
    now = datetime.now(UTC)
    prefs = await session.get(UserPreferences, user.id)
    goal = (
        int((prefs.settings or {}).get("daily_goal", DEFAULT_DAILY_GOAL))
        if prefs
        else DEFAULT_DAILY_GOAL
    )
    lessons_done = (
        await session.scalar(
            select(func.count())
            .select_from(LessonProgress)
            .where(LessonProgress.user_id == user.id, LessonProgress.completed_at.is_not(None))
        )
        or 0
    )
    reading = (
        await session.scalar(
            select(func.count())
            .select_from(ReadingProgress)
            .join(Book, Book.id == ReadingProgress.book_id)
            .where(ReadingProgress.user_id == user.id, ReadingProgress.percent < 0.98)
        )
        or 0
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
        # What a review started now would hold: the words due and the new ones there is room for.
        reviews_due=sum(
            1 for w in words if w.state not in ("new", "known") and _as_utc(w.due_at) <= now
        )
        + min(
            sum(1 for w in words if w.state == "new"), await new_word_room(session, user.id, now)
        ),
        words_total=len(words),
        words_known=sum(
            1
            for w in words
            if w.state == "known" or (w.state == "review" and float(w.stability or 0) >= 21)
        ),
        words_learning=sum(
            1 for w in words if w.state in ("learning", "review") and float(w.stability or 0) < 21
        ),
        lessons_completed=lessons_done,
        books_in_progress=reading,
        last_7_days=last7,
    )
