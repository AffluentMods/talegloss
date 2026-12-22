"""The people on this server: who they are, what AI costs them, and inviting one more."""

import hashlib
import re
import secrets
import uuid
from datetime import UTC, datetime, timedelta
from decimal import Decimal

from fastapi import APIRouter, Depends, HTTPException, Request, status
from pydantic import BaseModel, Field
from sqlalchemy import delete, func, select
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.auth import current_owner, current_user, get_session
from talegloss.budget import DEFAULT_BUDGET_USD, month_cost, month_start
from talegloss.db.models import AiUsage, Invite, User, UserPreferences

router = APIRouter(prefix="/api/household", tags=["household"])

INVITE_TTL = timedelta(days=7)
# What a new member may spend on AI in a month until the owner changes it.
MEMBER_BUDGET_USD = Decimal("20")
# No 0/O, 1/I/L or U, so a code can be read out and typed on a phone.
_ALPHABET = "23456789ABCDEFGHJKMNPQRSTVWXYZ"


def _new_code() -> str:
    raw = "".join(secrets.choice(_ALPHABET) for _ in range(12))
    return "-".join(raw[i : i + 4] for i in range(0, 12, 4))


def invite_hash(code: str) -> str:
    """Dashes, spaces and case don't matter when a code is typed in."""
    return hashlib.sha256(re.sub(r"[^0-9A-Z]", "", code.upper()).encode()).hexdigest()


class Member(BaseModel):
    id: uuid.UUID
    username: str
    display_name: str
    is_owner: bool
    monthly_budget_usd: Decimal
    month_cost_usd: Decimal


class Household(BaseModel):
    members: list[Member]
    server_budget_usd: Decimal | None
    server_month_cost_usd: Decimal


class InviteOut(BaseModel):
    code: str
    expires_at: datetime


class MemberUpdate(BaseModel):
    monthly_budget_usd: Decimal = Field(ge=0, le=10000)


async def _members(session: AsyncSession, only: uuid.UUID | None = None) -> list[Member]:
    users = select(User, UserPreferences.monthly_budget_usd).outerjoin(
        UserPreferences, UserPreferences.user_id == User.id
    )
    if only is not None:
        users = users.where(User.id == only)
    rows = (await session.execute(users.order_by(User.is_owner.desc(), User.created_at))).all()
    spent = await session.execute(
        select(AiUsage.user_id, func.sum(AiUsage.cost_usd))
        .where(AiUsage.created_at >= month_start())
        .group_by(AiUsage.user_id)
    )
    costs = {user_id: cost for user_id, cost in spent.all()}
    return [
        Member(
            id=u.id,
            username=u.username,
            display_name=u.display_name,
            is_owner=u.is_owner,
            monthly_budget_usd=DEFAULT_BUDGET_USD if budget is None else budget,
            month_cost_usd=Decimal(str(costs.get(u.id) or 0)),
        )
        for u, budget in rows
    ]


@router.get("", response_model=Household)
async def household(
    request: Request,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> Household:
    """Everyone, for the owner. Others see only themselves: what the rest spend is private."""
    return Household(
        members=await _members(session, None if user.is_owner else user.id),
        server_budget_usd=request.app.state.settings.server_budget_usd,
        server_month_cost_usd=await month_cost(session),
    )


@router.post("/invites", response_model=InviteOut, status_code=status.HTTP_201_CREATED)
async def invite(
    owner: User = Depends(current_owner), session: AsyncSession = Depends(get_session)
) -> InviteOut:
    """A code that lets one more person create an account. Shown once, kept only as a hash."""
    now = datetime.now(UTC)
    await session.execute(delete(Invite).where(Invite.expires_at < now, Invite.used_at.is_(None)))
    code = _new_code()
    expires_at = now + INVITE_TTL
    session.add(Invite(code_hash=invite_hash(code), created_by=owner.id, expires_at=expires_at))
    await session.commit()
    return InviteOut(code=code, expires_at=expires_at)


@router.put("/members/{member_id}", response_model=Member)
async def update_member(
    member_id: uuid.UUID,
    body: MemberUpdate,
    _: User = Depends(current_owner),
    session: AsyncSession = Depends(get_session),
) -> Member:
    if await session.get(User, member_id) is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Not found")
    prefs = await session.get(UserPreferences, member_id)
    if prefs is None:
        prefs = UserPreferences(user_id=member_id, settings={})
        session.add(prefs)
    prefs.monthly_budget_usd = body.monthly_budget_usd
    await session.commit()
    return (await _members(session, member_id))[0]
