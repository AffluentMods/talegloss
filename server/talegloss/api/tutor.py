import uuid
from datetime import UTC, datetime, timedelta
from typing import Literal

from fastapi import APIRouter, Depends, HTTPException, Request, status
from pydantic import BaseModel, Field
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.ai.models import ModelRole
from talegloss.ai.prompts import SCENARIOS, tutor_system
from talegloss.ai.schemas import Correction, TutorReply, VocabItem
from talegloss.api.deps import claude, learner, require_budget
from talegloss.auth import current_user, get_session
from talegloss.db.models import TutorConversation, TutorMessage, User

router = APIRouter(prefix="/api/tutor/conversations", tags=["tutor"])

CorrectionMode = Literal["every", "important", "on_request", "none"]
HISTORY_MESSAGES = 24  # recent turns sent with each request


class NewConversation(BaseModel):
    language: str | None = None
    scenario: str = "free"
    correction_mode: CorrectionMode = "important"


class Conversation(BaseModel):
    id: uuid.UUID
    language: str
    title: str
    scenario: str
    correction_mode: str
    updated_at: datetime


class Message(BaseModel):
    id: uuid.UUID
    role: str
    content: str
    corrections: list[Correction] = []
    new_vocabulary: list[VocabItem] = []
    created_at: datetime


class ConversationDetail(Conversation):
    messages: list[Message]


class SendMessage(BaseModel):
    content: str = Field(min_length=1, max_length=2000)


def _conv(c: TutorConversation) -> Conversation:
    return Conversation(
        id=c.id,
        language=c.language,
        title=c.title,
        scenario=c.scenario,
        correction_mode=c.correction_mode,
        updated_at=c.updated_at,
    )


def _msg(m: TutorMessage) -> Message:
    return Message(
        id=m.id,
        role=m.role,
        content=m.content,
        corrections=m.extra.get("corrections", []),
        new_vocabulary=m.extra.get("new_vocabulary", []),
        created_at=m.created_at,
    )


async def _owned(session: AsyncSession, user: User, conv_id: uuid.UUID) -> TutorConversation:
    conv = await session.get(TutorConversation, conv_id)
    if conv is None or conv.user_id != user.id:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Conversation not found")
    return conv


@router.post("", response_model=Conversation, status_code=status.HTTP_201_CREATED)
async def create(
    body: NewConversation,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> Conversation:
    if body.scenario not in SCENARIOS:
        raise HTTPException(422, f"Unknown scenario {body.scenario}")
    ctx = await learner(session, user, body.language)
    conv = TutorConversation(
        user_id=user.id,
        language=ctx.language.code,
        scenario=body.scenario,
        correction_mode=body.correction_mode,
    )
    session.add(conv)
    await session.commit()
    return _conv(conv)


@router.get("", response_model=list[Conversation])
async def list_conversations(
    user: User = Depends(current_user), session: AsyncSession = Depends(get_session)
) -> list[Conversation]:
    rows = await session.scalars(
        select(TutorConversation)
        .where(TutorConversation.user_id == user.id)
        .order_by(TutorConversation.updated_at.desc())
        .limit(100)
    )
    return [_conv(c) for c in rows]


@router.get("/{conv_id}", response_model=ConversationDetail)
async def get_conversation(
    conv_id: uuid.UUID,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> ConversationDetail:
    conv = await _owned(session, user, conv_id)
    msgs = await session.scalars(
        select(TutorMessage)
        .where(TutorMessage.conversation_id == conv.id)
        .order_by(TutorMessage.created_at)
    )
    return ConversationDetail(**_conv(conv).model_dump(), messages=[_msg(m) for m in msgs])


@router.delete("/{conv_id}", status_code=status.HTTP_204_NO_CONTENT)
async def delete_conversation(
    conv_id: uuid.UUID,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> None:
    await session.delete(await _owned(session, user, conv_id))
    await session.commit()


@router.post("/{conv_id}/messages", response_model=Message)
async def send(
    conv_id: uuid.UUID,
    body: SendMessage,
    request: Request,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> Message:
    conv = await _owned(session, user, conv_id)
    await require_budget(session, user)
    ctx = await learner(session, user, conv.language)

    recent = list(
        await session.scalars(
            select(TutorMessage)
            .where(TutorMessage.conversation_id == conv.id)
            .order_by(TutorMessage.created_at.desc())
            .limit(HISTORY_MESSAGES)
        )
    )[::-1]
    messages = [{"role": m.role, "content": m.content} for m in recent]
    messages.append(
        {
            "role": "user",
            "content": (
                f"[Level {ctx.level}. Correction mode: {conv.correction_mode}. "
                f"Scenario: {SCENARIOS[conv.scenario]}]\n{body.content.strip()}"
            ),
        }
    )

    reply = await claude(request).structured(
        role=ModelRole.STANDARD,
        purpose="tutor.chat",
        system=tutor_system(ctx.language),
        messages=messages,
        output_model=TutorReply,
        user_id=user.id,
        max_tokens=3000,
        effort="low",
    )

    now = datetime.now(UTC)
    session.add(
        TutorMessage(
            conversation_id=conv.id, role="user", content=body.content.strip(), created_at=now
        )
    )
    corrections = [] if conv.correction_mode == "none" else reply.corrections
    out = TutorMessage(
        conversation_id=conv.id,
        role="assistant",
        content=reply.reply,
        extra={
            "corrections": [c.model_dump() for c in corrections],
            "new_vocabulary": [v.model_dump() for v in reply.new_vocabulary],
        },
        created_at=now + timedelta(milliseconds=1),  # always sorts after the question
    )
    session.add(out)
    if not conv.title and reply.suggested_title:
        conv.title = reply.suggested_title[:200]
    conv.updated_at = out.created_at
    await session.commit()
    return _msg(out)
