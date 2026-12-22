from decimal import Decimal

from fastapi import APIRouter, Depends, Header, HTTPException, status
from pydantic import BaseModel, Field
from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.api.learn import DEFAULT_DAILY_GOAL, due_counts
from talegloss.auth import current_user, get_session
from talegloss.budget import DEFAULT_BUDGET_USD, month_start
from talegloss.db.models import (
    AiUsage,
    Book,
    LanguageProfile,
    User,
    UserPreferences,
)
from talegloss.languages import CEFR_LEVELS, LANGUAGES
from talegloss.voices import NARRATORS

router = APIRouter(prefix="/api", tags=["me"])


class LanguageInfo(BaseModel):
    code: str
    name: str
    native_name: str
    levels: list[str]
    script: str
    has_narration: bool
    reading: str


class Profile(BaseModel):
    language: str
    cefr_level: str
    active: bool
    # What is waiting in this language, for the language switcher.
    books: int = 0
    due: int = 0


class Me(BaseModel):
    username: str
    display_name: str
    native_language: str
    current_language: str | None
    monthly_budget_usd: Decimal
    languages: list[Profile]
    # Remember facts, words and mistakes from conversations and the journal.
    remember: bool = True
    # Turn corrections and new words into flashcards automatically.
    auto_cards: bool = True
    # Points to reach each day.
    daily_goal: int = DEFAULT_DAILY_GOAL
    is_owner: bool = False
    can_set_budget: bool = False


class ProfileUpdate(BaseModel):
    cefr_level: str | None = None
    active: bool | None = None


class PreferencesUpdate(BaseModel):
    current_language: str | None = None
    monthly_budget_usd: Decimal | None = Field(default=None, ge=0, le=10000)
    remember: bool | None = None
    auto_cards: bool | None = None
    daily_goal: int | None = Field(default=None, ge=10, le=500)


class UsagePurpose(BaseModel):
    purpose: str
    requests: int
    cost_usd: Decimal


class UsageSummary(BaseModel):
    month: str
    cost_usd: Decimal
    budget_usd: Decimal
    requests: int
    by_purpose: list[UsagePurpose]


async def _prefs(session: AsyncSession, user: User) -> UserPreferences:
    prefs = await session.get(UserPreferences, user.id)
    if prefs is None:
        prefs = UserPreferences(user_id=user.id, settings={}, monthly_budget_usd=DEFAULT_BUDGET_USD)
        session.add(prefs)
        await session.flush()
    return prefs


async def _me(session: AsyncSession, user: User, x_timezone: str | None) -> Me:
    prefs = await _prefs(session, user)
    rows = await session.scalars(
        select(LanguageProfile)
        .where(LanguageProfile.user_id == user.id)
        .order_by(LanguageProfile.language)
    )
    profiles = list(rows)
    books = {
        language: n
        for language, n in (
            await session.execute(
                select(Book.language, func.count())
                .where(Book.user_id == user.id, Book.status == "ready")
                .group_by(Book.language)
            )
        ).all()
    }
    due = await due_counts(session, user.id, x_timezone)
    # Same fallback as the learner context: the first active language when none is chosen.
    current = prefs.current_language or next(
        (p.language for p in profiles if p.active and p.language in LANGUAGES), None
    )
    return Me(
        username=user.username,
        display_name=user.display_name,
        native_language=user.native_language,
        current_language=current,
        monthly_budget_usd=prefs.monthly_budget_usd,
        remember=(prefs.settings or {}).get("remember", True),
        auto_cards=(prefs.settings or {}).get("auto_cards", True),
        daily_goal=(prefs.settings or {}).get("daily_goal", DEFAULT_DAILY_GOAL),
        is_owner=user.is_owner,
        can_set_budget=user.is_owner,
        languages=[
            Profile(
                language=p.language,
                cefr_level=p.cefr_level,
                active=p.active,
                books=books.get(p.language, 0),
                due=due.get(p.language, 0),
            )
            for p in profiles
        ],
    )


@router.get("/languages", response_model=list[LanguageInfo])
async def languages() -> list[LanguageInfo]:
    return [
        LanguageInfo(
            code=lang.code,
            name=lang.name,
            native_name=lang.native_name,
            levels=list(CEFR_LEVELS),
            script=lang.script,
            has_narration=lang.code in NARRATORS,
            reading=lang.reading,
        )
        for lang in LANGUAGES.values()
    ]


@router.get("/me", response_model=Me)
async def me(
    x_timezone: str | None = Header(default=None),
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> Me:
    result = await _me(session, user, x_timezone)
    await session.commit()
    return result


@router.put("/me/languages/{code}", response_model=Me)
async def update_language(
    code: str,
    body: ProfileUpdate,
    x_timezone: str | None = Header(default=None),
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> Me:
    if code not in LANGUAGES:
        raise HTTPException(status.HTTP_404_NOT_FOUND, f"Unsupported language {code}")
    if body.cefr_level is not None and body.cefr_level not in CEFR_LEVELS:
        raise HTTPException(422, "Level must be one of A1 to C1")
    profile = await session.scalar(
        select(LanguageProfile).where(
            LanguageProfile.user_id == user.id, LanguageProfile.language == code
        )
    )
    if profile is None:
        profile = LanguageProfile(user_id=user.id, language=code, cefr_level="A1", active=True)
        session.add(profile)
    if body.cefr_level is not None:
        profile.cefr_level = body.cefr_level
    if body.active is not None:
        profile.active = body.active
    await session.flush()
    result = await _me(session, user, x_timezone)
    await session.commit()
    return result


@router.put("/me/preferences", response_model=Me)
async def update_preferences(
    body: PreferencesUpdate,
    x_timezone: str | None = Header(default=None),
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> Me:
    prefs = await _prefs(session, user)
    if body.current_language is not None:
        if body.current_language not in LANGUAGES:
            raise HTTPException(
                status.HTTP_404_NOT_FOUND, f"Unsupported language {body.current_language}"
            )
        prefs.current_language = body.current_language
    if body.monthly_budget_usd is not None and body.monthly_budget_usd != prefs.monthly_budget_usd:
        if not user.is_owner:
            raise HTTPException(status.HTTP_403_FORBIDDEN, "Only the owner can change the budget.")
        prefs.monthly_budget_usd = body.monthly_budget_usd
    changed = body.model_dump(include={"remember", "auto_cards", "daily_goal"}, exclude_none=True)
    if changed:
        prefs.settings = {**(prefs.settings or {}), **changed}
    await session.flush()
    result = await _me(session, user, x_timezone)
    await session.commit()
    return result


@router.get("/usage", response_model=UsageSummary)
async def usage(
    user: User = Depends(current_user), session: AsyncSession = Depends(get_session)
) -> UsageSummary:
    start = month_start()
    rows = (
        await session.execute(
            select(AiUsage.purpose, func.count(), func.coalesce(func.sum(AiUsage.cost_usd), 0))
            .where(AiUsage.user_id == user.id, AiUsage.created_at >= start)
            .group_by(AiUsage.purpose)
            .order_by(func.sum(AiUsage.cost_usd).desc())
        )
    ).all()
    by_purpose = [UsagePurpose(purpose=p, requests=n, cost_usd=Decimal(str(c))) for p, n, c in rows]
    prefs = await _prefs(session, user)
    await session.commit()
    return UsageSummary(
        month=start.strftime("%Y-%m"),
        cost_usd=sum((p.cost_usd for p in by_purpose), Decimal(0)),
        budget_usd=prefs.monthly_budget_usd,
        requests=sum(p.requests for p in by_purpose),
        by_purpose=by_purpose,
    )
