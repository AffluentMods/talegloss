"""What AI has cost this month, and whether more may be spent.

Two limits: each person's own monthly budget, and an optional one for the whole server
(TALEGLOSS_SERVER_BUDGET_USD). Requests still being answered count at the most they can cost, so
several at once can't all pass the check before the first is recorded.
"""

import uuid
from collections import Counter
from collections.abc import Iterator
from contextlib import contextmanager
from datetime import UTC, datetime
from decimal import Decimal

from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.db.models import AiUsage, UserPreferences

DEFAULT_BUDGET_USD = Decimal("100")

_server_budget: Decimal | None = None


def set_server_budget(amount: Decimal | None) -> None:
    """Set from the settings when the AI service starts, in the API and in the worker alike."""
    global _server_budget
    _server_budget = amount


# Per user, in this process: the most the requests now being answered can cost.
_running: Counter[uuid.UUID | None] = Counter()


@contextmanager
def reserve(user_id: uuid.UUID | None, at_most: Decimal) -> Iterator[None]:
    """Holds money for a request until its real cost is recorded."""
    _running[user_id] += at_most
    try:
        yield
    finally:
        _running[user_id] -= at_most
        if _running[user_id] <= 0:
            del _running[user_id]


def month_start() -> datetime:
    return datetime.now(UTC).replace(day=1, hour=0, minute=0, second=0, microsecond=0)


async def month_cost(session: AsyncSession, user_id: uuid.UUID | None = None) -> Decimal:
    """Recorded cost since the first of the month: one user's, or everyone's."""
    q = select(func.coalesce(func.sum(AiUsage.cost_usd), 0)).where(
        AiUsage.created_at >= month_start()
    )
    if user_id is not None:
        q = q.where(AiUsage.user_id == user_id)
    return Decimal(str(await session.scalar(q) or 0))


async def budget_problem(session: AsyncSession, user_id: uuid.UUID) -> str | None:
    """Why no more AI may be used this month, in words for the learner; None when it may."""
    prefs = await session.get(UserPreferences, user_id)
    budget = prefs.monthly_budget_usd if prefs else DEFAULT_BUDGET_USD
    # A budget of 0 turns AI off.
    if await month_cost(session, user_id) + _running[user_id] >= budget:
        return f"This month's AI budget (${budget}) is used up. The owner can raise it in Profile."
    if _server_budget is not None:
        if await month_cost(session) + sum(_running.values()) >= _server_budget:
            return "This server's AI budget for the month is used up."
    return None
