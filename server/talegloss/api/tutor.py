import json
import uuid
from datetime import UTC, datetime, timedelta
from typing import Literal

from fastapi import APIRouter, Depends, HTTPException, Request, status
from fastapi.responses import StreamingResponse
from pydantic import BaseModel, Field
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.ai.claude import ClaudeError
from talegloss.ai.models import ModelRole
from talegloss.ai.prompts import SCENARIOS, tutor_system, voice_check_system, voice_system
from talegloss.ai.schemas import Correction, TutorReply, VocabItem, VoiceCheck
from talegloss.api.deps import claude, learner, require_budget
from talegloss.auth import current_user, get_session
from talegloss.db.models import TutorConversation, TutorMessage, User
from talegloss.learning import memory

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
    cards_added: list[str] = []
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
        cards_added=m.extra.get("cards_added", []),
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
    remembered = await memory.summary(session, user.id, ctx.language.code)
    messages.append(
        {
            "role": "user",
            "content": (
                f"[Level {ctx.level}. Correction mode: {conv.correction_mode}. "
                f"Scenario: {SCENARIOS[conv.scenario]}]\n"
                + (f"[What you remember about the learner:\n{remembered}]\n" if remembered else "")
                + body.content.strip()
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
    added = await memory.learn_from_turn(
        session,
        user.id,
        ctx.language.code,
        said=body.content.strip(),
        corrections=corrections,
        vocabulary=reply.new_vocabulary,
        facts=reply.learner_facts,
        source="tutor",
        source_ref=str(conv.id),
    )
    out = TutorMessage(
        conversation_id=conv.id,
        role="assistant",
        content=reply.reply,
        extra={
            "corrections": [c.model_dump() for c in corrections],
            "new_vocabulary": [v.model_dump() for v in reply.new_vocabulary],
            "cards_added": added,
        },
        created_at=now + timedelta(milliseconds=1),  # always sorts after the question
    )
    session.add(out)
    if not conv.title and reply.suggested_title:
        conv.title = reply.suggested_title[:200]
    conv.updated_at = out.created_at
    await session.commit()
    return _msg(out)


def _sse(event: str, data: dict) -> str:
    return f"event: {event}\ndata: {json.dumps(data, ensure_ascii=False, default=str)}\n\n"


@router.post("/{conv_id}/voice")
async def voice_turn(
    conv_id: uuid.UUID,
    body: SendMessage,
    request: Request,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> StreamingResponse:
    """One spoken turn. Streams the tutor's reply as server-sent events while it is written:

    `delta` {text} pieces of the reply, as they arrive, for speaking sentence by sentence;
    `reply` {text} the whole reply; `feedback` {corrections, new_vocabulary} on what the learner
    said; `done` {message} the stored reply; or `error` {detail}.
    """
    conv = await _owned(session, user, conv_id)
    await require_budget(session, user)
    ctx = await learner(session, user, conv.language)
    said = body.content.strip()
    recent = list(
        await session.scalars(
            select(TutorMessage)
            .where(TutorMessage.conversation_id == conv.id)
            .order_by(TutorMessage.created_at.desc())
            .limit(HISTORY_MESSAGES)
        )
    )[::-1]
    history = [{"role": m.role, "content": m.content} for m in recent]
    previous = recent[-1].content if recent and recent[-1].role == "assistant" else ""
    remembered = await memory.summary(session, user.id, ctx.language.code)
    messages = [
        *history,
        {
            "role": "user",
            "content": (
                f"[Level {ctx.level}. Spoken aloud. Scenario: {SCENARIOS[conv.scenario]}]\n"
                + (f"[What you remember about the learner:\n{remembered}]\n" if remembered else "")
                + said
            ),
        },
    ]
    service = claude(request)
    sessionmaker = request.app.state.sessionmaker
    lang, level, mode, scenario_title = ctx.language, ctx.level, conv.correction_mode, conv.title
    remembering = (await memory.settings_for(session, user.id)).remember

    async def events():
        parts: list[str] = []
        try:
            async for piece in service.stream_text(
                role=ModelRole.FAST,
                purpose="tutor.voice",
                system=voice_system(lang),
                messages=messages,
                user_id=user.id,
                max_tokens=600,
            ):
                parts.append(piece)
                yield _sse("delta", {"text": piece})
        except ClaudeError as e:
            yield _sse("error", {"detail": str(e)})
            return
        reply = "".join(parts).strip()
        yield _sse("reply", {"text": reply})

        corrections: list[Correction] = []
        vocabulary: list[VocabItem] = []
        facts: list[str] = []
        if mode in ("every", "important") or remembering:
            try:
                check = await service.structured(
                    role=ModelRole.FAST,
                    purpose="tutor.voice_check",
                    system=voice_check_system(lang),
                    messages=[
                        {
                            "role": "user",
                            "content": (
                                f"[Level {level}. Correction mode: {mode}]\n"
                                f"Tutor said before: {previous or '(start of conversation)'}\n"
                                f"Learner said: {said}\n"
                                f"Tutor replied: {reply}"
                            ),
                        }
                    ],
                    output_model=VoiceCheck,
                    user_id=user.id,
                    max_tokens=1500,
                )
                corrections = check.corrections if mode in ("every", "important") else []
                vocabulary, facts = check.new_vocabulary, check.learner_facts
            except ClaudeError:
                pass  # feedback is optional; the conversation goes on without it
        now = datetime.now(UTC)
        async with sessionmaker() as s:
            added = await memory.learn_from_turn(
                s,
                user.id,
                lang.code,
                said=said,
                corrections=corrections,
                vocabulary=vocabulary,
                facts=facts,
                source="voice",
                source_ref=str(conv_id),
            )
            c = await s.get(TutorConversation, conv_id)
            s.add(TutorMessage(conversation_id=conv_id, role="user", content=said, created_at=now))
            out = TutorMessage(
                conversation_id=conv_id,
                role="assistant",
                content=reply,
                extra={
                    "corrections": [x.model_dump() for x in corrections],
                    "new_vocabulary": [v.model_dump() for v in vocabulary],
                    "cards_added": added,
                    "voice": True,
                },
                created_at=now + timedelta(milliseconds=1),
            )
            s.add(out)
            if c is not None:
                if not scenario_title:
                    words = said.split()
                    c.title = (" ".join(words[:6]) + ("…" if len(words) > 6 else ""))[:200]
                c.updated_at = out.created_at
            await s.commit()
        yield _sse(
            "feedback",
            {
                "corrections": [c.model_dump() for c in corrections],
                "new_vocabulary": [v.model_dump() for v in vocabulary],
                "cards_added": added,
            },
        )
        yield _sse("done", {"message": _msg(out).model_dump(mode="json")})

    return StreamingResponse(
        events(),
        media_type="text/event-stream",
        headers={"Cache-Control": "no-cache", "X-Accel-Buffering": "no"},
    )
