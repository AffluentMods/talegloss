"""Shared helpers for routes that call Claude."""

import hashlib
from dataclasses import dataclass
from datetime import UTC, datetime
from decimal import Decimal

from fastapi import HTTPException, Request
from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.ai.claude import ClaudeService
from talegloss.db.models import AiUsage, LanguageProfile, User, UserPreferences
from talegloss.languages import Language, get_language


@dataclass(frozen=True)
class LearnerContext:
    language: Language
    level: str


async def month_cost(session: AsyncSession, user_id) -> Decimal:
    start = datetime.now(UTC).replace(day=1, hour=0, minute=0, second=0, microsecond=0)
    total = await session.scalar(
        select(func.coalesce(func.sum(AiUsage.cost_usd), 0)).where(
            AiUsage.user_id == user_id, AiUsage.created_at >= start
        )
    )
    return Decimal(str(total or 0))


async def require_budget(session: AsyncSession, user: User) -> None:
    """Stops AI calls once this month's spend reaches the user's budget."""
    prefs = await session.get(UserPreferences, user.id)
    budget = prefs.monthly_budget_usd if prefs else Decimal("100")
    if await month_cost(session, user.id) >= budget:  # a budget of 0 turns AI off
        raise HTTPException(
            402,
            f"This month's AI budget (${budget}) is used up. Raise it in Profile to continue.",
        )


async def learner(session: AsyncSession, user: User, code: str | None) -> LearnerContext:
    if code is None:
        prefs = await session.get(UserPreferences, user.id)
        code = prefs.current_language if prefs else None
    if code is None:
        # No current language chosen: use the first language the learner has a profile for.
        code = (
            await session.scalar(
                select(LanguageProfile.language)
                .where(LanguageProfile.user_id == user.id, LanguageProfile.active.is_(True))
                .order_by(LanguageProfile.created_at)
                .limit(1)
            )
            or "es-MX"
        )
    lang = get_language(code or "")
    if lang is None:
        raise HTTPException(404, f"Unsupported language {code}")
    profile = await session.scalar(
        select(LanguageProfile).where(
            LanguageProfile.user_id == user.id, LanguageProfile.language == lang.code
        )
    )
    return LearnerContext(lang, profile.cefr_level if profile else "A1")


def claude(request: Request) -> ClaudeService:
    return request.app.state.claude


def cache_key(*parts: str) -> str:
    normalized = "\x1f".join(" ".join(p.split()).strip() for p in parts)
    return hashlib.sha256(normalized.encode("utf-8")).hexdigest()
