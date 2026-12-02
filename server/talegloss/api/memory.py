"""What TaleGloss remembers about the learner: see it, and forget any of it."""

import uuid
from datetime import datetime

from fastapi import APIRouter, Depends, HTTPException, status
from pydantic import BaseModel
from sqlalchemy import delete, select
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.api.deps import learner
from talegloss.auth import current_user, get_session
from talegloss.db.models import LearnerMemory, User

router = APIRouter(prefix="/api/memory", tags=["memory"])


class MemoryOut(BaseModel):
    id: uuid.UUID
    kind: str
    text: str
    detail: str
    times: int
    source: str
    last_seen_at: datetime


@router.get("", response_model=list[MemoryOut])
async def list_memories(
    language: str | None = None,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> list[MemoryOut]:
    ctx = await learner(session, user, language)
    rows = await session.scalars(
        select(LearnerMemory)
        .where(LearnerMemory.user_id == user.id, LearnerMemory.language == ctx.language.code)
        .order_by(LearnerMemory.last_seen_at.desc())
        .limit(500)
    )
    return [
        MemoryOut(
            id=m.id,
            kind=m.kind,
            text=m.text,
            detail=m.detail,
            times=m.times,
            source=m.source,
            last_seen_at=m.last_seen_at,
        )
        for m in rows
    ]


@router.delete("/{memory_id}", status_code=status.HTTP_204_NO_CONTENT)
async def forget(
    memory_id: uuid.UUID,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> None:
    m = await session.get(LearnerMemory, memory_id)
    if m is None or m.user_id != user.id:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Not found")
    await session.delete(m)
    await session.commit()


@router.delete("", status_code=status.HTTP_204_NO_CONTENT)
async def forget_all(
    language: str | None = None,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> None:
    ctx = await learner(session, user, language)
    await session.execute(
        delete(LearnerMemory).where(
            LearnerMemory.user_id == user.id, LearnerMemory.language == ctx.language.code
        )
    )
    await session.commit()
