import json
import logging
import time
import uuid
from contextlib import aclosing
from datetime import UTC, datetime, timedelta
from typing import Literal

import anyio
from fastapi import APIRouter, Depends, HTTPException, Request, status
from fastapi.responses import StreamingResponse
from pydantic import BaseModel, Field
from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.ai import requests, voice_commands
from talegloss.ai.claude import ClaudeError
from talegloss.ai.prompts import SCENARIOS
from talegloss.ai.schemas import Correction, VocabItem
from talegloss.ai.voice_commands import step
from talegloss.ai.voice_markup import MarkupStream, Say, strip_markup, to_markup
from talegloss.api.deps import claude, learner, require_budget
from talegloss.auth import current_user, get_session
from talegloss.db.models import TutorConversation, TutorMessage, User
from talegloss.learning import memory
from talegloss.locks import one_at_a_time

log = logging.getLogger(__name__)
router = APIRouter(prefix="/api/tutor/conversations", tags=["tutor"])

CorrectionMode = Literal["every", "important", "on_request", "none"]
HISTORY_MESSAGES = 40  # the most messages sent with each request
HISTORY_BLOCK = 20  # how many are dropped at once when there are more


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
    # A spoken reply as the tutor wrote it (target lines, translations), for showing it again.
    marked: str = ""
    # English, once it has been asked for.
    translation: str = ""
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
        marked=m.extra.get("marked", "") if m.extra.get("voice") else "",
        translation=m.extra.get("translation", ""),
        created_at=m.created_at,
    )


async def _history(session: AsyncSession, conv: TutorConversation, *, voice: bool) -> list[dict]:
    """The conversation so far, as the tutor sees it.

    Long talks lose their oldest messages in blocks, not one per turn: the start then stays the
    same for many turns, and the cached conversation can be reused.
    """
    mine = TutorMessage.conversation_id == conv.id
    total = await session.scalar(select(func.count()).select_from(TutorMessage).where(mine)) or 0
    over = max(0, total - HISTORY_MESSAGES)
    dropped = -(-over // HISTORY_BLOCK) * HISTORY_BLOCK
    rows = await session.scalars(
        select(TutorMessage)
        .where(mine)
        .order_by(TutorMessage.created_at, TutorMessage.id)
        .offset(dropped)
    )
    out = []
    for m in rows:
        text = ((m.extra or {}).get("marked") if voice else "") or m.content
        # A turn where the tutor only waited has no words, and an empty message is an error.
        if text.strip() and (out or m.role == "user"):
            out.append({"role": m.role, "content": text})
    return out


async def _remembered(session: AsyncSession, user: User, conv: TutorConversation) -> str:
    many = 15 if conv.scenario == "mistakes" else 6
    return await memory.summary(session, user.id, conv.language, max_mistakes=many)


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

    said = body.content.strip()
    chat_request = requests.chat(
        ctx.language,
        level=ctx.level,
        mode=conv.correction_mode,
        scenario=conv.scenario,
        remembered=await _remembered(session, user, conv),
        history=await _history(session, conv, voice=False),
        said=said,
    )
    await session.commit()  # don't hold a database connection while the reply is written
    reply = await claude(request).structured(**chat_request, user_id=user.id)

    now = datetime.now(UTC)
    session.add(TutorMessage(conversation_id=conv.id, role="user", content=said, created_at=now))
    corrections = [
        c
        for c in reply.corrections
        if conv.correction_mode != "none"
        and (conv.correction_mode != "important" or c.importance == "important")
        and c.matches(said)
    ]
    vocabulary = [v for v in reply.new_vocabulary if v.text.strip() and v.text in reply.reply][:2]
    added = await memory.learn_from_turn(
        session,
        user.id,
        ctx.language.code,
        said=said,
        corrections=corrections,
        vocabulary=vocabulary,
        facts=reply.learner_facts,
        source="tutor",
        source_ref=str(conv.id),
        max_word_cards=memory.MAX_WORD_CARDS,
    )
    out = TutorMessage(
        conversation_id=conv.id,
        role="assistant",
        content=reply.reply,
        extra={
            "corrections": [c.model_dump() for c in corrections],
            "new_vocabulary": [v.model_dump() for v in vocabulary],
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


class MessageTranslation(BaseModel):
    translation: str


@router.post("/{conv_id}/messages/{message_id}/translate", response_model=MessageTranslation)
async def translate_message(
    conv_id: uuid.UUID,
    message_id: uuid.UUID,
    request: Request,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> MessageTranslation:
    """A message in English. Kept with the message, so it is made once."""
    conv = await _owned(session, user, conv_id)
    await session.commit()
    async with one_at_a_time("message", message_id):
        m = await session.get(TutorMessage, message_id, populate_existing=True)
        if m is None or m.conversation_id != conv.id:
            raise HTTPException(status.HTTP_404_NOT_FOUND, "Not found")
        done = (m.extra or {}).get("translation")
        if done:
            return MessageTranslation(translation=done)
        await require_budget(session, user)
        ctx = await learner(session, user, conv.language)
        await session.commit()
        result = await claude(request).structured(
            **requests.message_translation(ctx.language, m.content), user_id=user.id
        )
        m = await session.get(TutorMessage, message_id, populate_existing=True)
        if m is not None:
            m.extra = {**(m.extra or {}), "translation": result.translation}
            await session.commit()
    return MessageTranslation(translation=result.translation)


def _sse(event: str, data: dict) -> str:
    return f"event: {event}\ndata: {json.dumps(data, ensure_ascii=False, default=str)}\n\n"


class VoiceTurnIn(BaseModel):
    content: str = Field(min_length=1, max_length=2000)
    # The recognizer's confidence in the transcript (0 to 1), when it gives one.
    confidence: float | None = Field(default=None, ge=0, le=1)
    # The speed chosen on screen; the server remembers it between turns.
    speed: Literal["normal", "slow", "slower"] | None = None


_ACKS = {
    "slower": "Okay, slower.",
    "faster": "Okay, a bit faster.",
    "normal": "Okay, normal speed.",
}


def _last_line(last: list[dict]) -> list[dict]:
    """The phrase a repeat means: the last run of target-language speech in the tutor's turn
    (a line split into sentences stays together, with its translations); the whole turn if it
    had none."""
    run: list[dict] = []
    for seg in reversed(last):
        if seg.get("lang") in ("target", "translation"):
            run.insert(0, seg)
        elif any(s.get("lang") == "target" for s in run):
            break
        else:
            run = []  # a translation with no line before it belongs to nothing
    if not any(s.get("lang") == "target" for s in run):
        run = []
    return run or list(last)


def _command_reply(command: str, speed: str, last: list[dict]) -> tuple[str, list[dict]] | None:
    """The new speed and what to say for a spoken command, or None to ask the tutor instead."""
    target = _last_line(last)
    if command in ("slower", "faster", "normal"):
        new = {"slower": step(speed, 1), "faster": step(speed, -1), "normal": "normal"}[command]
        if command == "faster" or not target:
            return new, [{"text": _ACKS[command], "lang": "native", "pace": None}]
        # Already at the slowest speed: one word at a time is the next step down.
        pace = "words" if command == "slower" and speed == "slower" else None
        return new, [{**s, "pace": pace if s.get("lang") == "target" else None} for s in target]
    if not target:
        return None  # nothing to repeat yet; the tutor will answer
    if command == "words":
        return speed, [{**s, "pace": "words"} if s.get("lang") == "target" else s for s in target]
    return speed, list(target)  # repeat, as it was said


@router.post("/{conv_id}/voice")
async def voice_turn(
    conv_id: uuid.UUID,
    body: VoiceTurnIn,
    request: Request,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> StreamingResponse:
    """One spoken turn, streamed as server-sent events while the reply is written:

    `say` {text, lang, pace}: speak this next, with the "native" (English) or "target" voice;
    `control` {kind, value}: speed, corrections, save (a flashcard), wait, or exercise;
    `delta` {text}: the reply as shown on screen, piece by piece; `reply` {text}: all of it;
    `feedback` {corrections, new_vocabulary, cards_added}; `done` {message}; or `error` {detail}.

    Pure commands ("más despacio", "otra vez", "hold on") are answered at once without the AI.
    """
    conv = await _owned(session, user, conv_id)
    ctx = await learner(session, user, conv.language)
    said = body.content.strip()
    state = dict(conv.state or {})
    speed = body.speed or state.get("speed", "normal")
    sessionmaker = request.app.state.sessionmaker
    lang, level, mode, scenario_title = ctx.language, ctx.level, conv.correction_mode, conv.title

    async def save(
        reply_plain: str, reply_marked: str, extra: dict, new_state: dict, conv_changes: dict
    ) -> TutorMessage | None:
        """Stores the turn. A turn where the tutor said nothing leaves only the learner's words."""
        now = datetime.now(UTC)
        out = None
        async with sessionmaker() as s:
            c = await s.get(TutorConversation, conv_id)
            s.add(TutorMessage(conversation_id=conv_id, role="user", content=said, created_at=now))
            if reply_plain:
                out = TutorMessage(
                    conversation_id=conv_id,
                    role="assistant",
                    content=reply_plain,
                    extra={"voice": True, "marked": reply_marked, **extra},
                    created_at=now + timedelta(milliseconds=1),  # always sorts after the question
                )
                s.add(out)
            if c is not None:
                c.state = new_state
                for k, v in conv_changes.items():
                    setattr(c, k, v)
                if not scenario_title and not c.title:
                    words = said.split()
                    c.title = (" ".join(words[:6]) + ("…" if len(words) > 6 else ""))[:200]
                c.updated_at = now
            await s.commit()
            return out

    # -- spoken commands: instant, exact, free ---------------------------------------------------
    last_turn = state.get("last_turn", [])
    last_line = " / ".join(s["text"] for s in last_turn if s.get("lang") == "target")
    command = voice_commands.classify(said, lang.code, last_line)
    if command == "wait":

        async def waiting():
            yield _sse("control", {"kind": "wait", "value": ""})
            yield _sse("reply", {"text": ""})
            yield _sse("done", {"message": None})

        return StreamingResponse(waiting(), media_type="text/event-stream", headers=_SSE_HEADERS)
    answer = _command_reply(command, speed, last_turn) if command else None
    if answer is not None:
        new_speed, segments = answer

        async def commanded():
            if new_speed != speed or command in ("slower", "faster", "normal"):
                yield _sse("control", {"kind": "speed", "value": new_speed})
            for seg in segments:
                yield _sse("say", seg)
            plain = " ".join(s["text"] for s in segments if s.get("lang") != "translation")
            yield _sse("delta", {"text": plain})
            yield _sse("reply", {"text": plain})
            out = await save(
                plain, to_markup(segments), {"command": command}, {**state, "speed": new_speed}, {}
            )
            yield _sse("feedback", {"corrections": [], "new_vocabulary": [], "cards_added": []})
            yield _sse("done", {"message": _msg(out).model_dump(mode="json")})

        return StreamingResponse(commanded(), media_type="text/event-stream", headers=_SSE_HEADERS)

    # -- a real turn: Claude writes, the reply is spoken as it arrives ---------------------------
    await require_budget(session, user)
    history = await _history(session, conv, voice=True)
    previous = (
        strip_markup(history[-1]["content"])
        if history and history[-1]["role"] == "assistant"
        else ""
    )
    note = requests.session_note(
        lang,
        level=level,
        scenario=conv.scenario,
        mode=mode,
        speed=speed,
        exercise=state.get("exercise", ""),
        last_line=last_line,
        confidence=body.confidence,
        remembered=await _remembered(session, user, conv),
    )
    voice_request = requests.voice(lang, note=note, history=history, said=said)
    service = claude(request)
    remembering = (await memory.settings_for(session, user.id)).remember
    facts_known = await memory.known_facts(session, user.id) if remembering else []
    low_confidence = body.confidence is not None and body.confidence < requests.LOW_CONFIDENCE
    await session.commit()  # don't hold a database connection while the reply is spoken

    async def events():
        parser = MarkupStream(lang.code)
        new_state = {**state, "speed": speed}
        conv_changes: dict = {}
        saves: list[tuple[str, str]] = []
        acted = False
        shown = 0
        started = time.monotonic()
        first = None
        finished = False

        def handle(evs):
            nonlocal mode, acted
            out = []
            for e in evs:
                if isinstance(e, Say):
                    out.append(_sse("say", e.as_dict()))
                    continue
                if e.kind == "speed":
                    new_state["speed"] = e.value
                elif e.kind == "corrections":
                    conv_changes["correction_mode"] = mode = e.value
                elif e.kind == "exercise":
                    new_state["exercise"] = e.value
                    continue  # private to the tutor
                elif e.kind == "save":
                    saves.append((e.value, e.extra.get("meaning", "")))
                acted = True
                out.append(_sse("control", e.as_dict()))
            return out

        try:
            try:
                # Closed as soon as the learner interrupts, so what it cost is recorded.
                async with aclosing(
                    service.stream_text(**voice_request, user_id=user.id)
                ) as pieces:
                    async for piece in pieces:
                        if first is None:
                            first = time.monotonic() - started
                        for chunk in handle(parser.feed(piece)):
                            yield chunk
                        plain = parser.plain_text
                        if len(plain) > shown:
                            yield _sse("delta", {"text": plain[shown:]})
                            shown = len(plain)
                for chunk in handle(parser.finish()):
                    yield chunk
            except ClaudeError as e:
                yield _sse("error", {"detail": str(e)})
                return
            finished = True
        finally:
            if not finished and parser.marked:
                # Interrupted (the learner talked over the reply): keep what was said so far, so
                # the conversation still makes sense on the next turn.
                with anyio.CancelScope(shield=True):
                    partial = parser.plain_text
                    if partial:
                        # Only a finished segment can be repeated; keep the last turn otherwise.
                        if parser.says:
                            new_state["last_turn"] = [s.as_dict() for s in parser.says]
                        await save(
                            partial + " …",
                            parser.marked_text,
                            {"interrupted": True},
                            new_state,
                            conv_changes,
                        )

        log.info(
            "voice turn: first text after %.0f ms, whole reply %.0f ms",
            (first or 0) * 1000,
            (time.monotonic() - started) * 1000,
        )
        reply = parser.plain_text
        if parser.says:
            new_state["last_turn"] = [s.as_dict() for s in parser.says]

        # Save before the feedback check, so the learner's next turn already sees this one.
        added: list[str] = []
        if saves:
            async with sessionmaker() as s:
                for term, meaning in saves:
                    if await memory.add_card(
                        s,
                        user.id,
                        lang.code,
                        term=term,
                        meaning=meaning,
                        source_type="voice",
                        source_ref=str(conv_id),
                    ):
                        added.append(term)
                await s.commit()
        out = await save(reply, parser.marked_text, {"cards_added": added}, new_state, conv_changes)
        yield _sse("reply", {"text": reply})
        if out is None and not acted:
            yield _sse("error", {"detail": "The tutor didn't answer. Say that once more."})
            return
        if out is None:  # it only waits, or changed a setting: nothing to check
            yield _sse("feedback", {"corrections": [], "new_vocabulary": [], "cards_added": added})
            yield _sse("done", {"message": None})
            return

        corrections: list[Correction] = []
        vocabulary: list[VocabItem] = []
        facts: list[str] = []
        if (mode in ("every", "important") and not low_confidence) or remembering:
            try:
                check = await service.structured(
                    **requests.voice_check(
                        lang,
                        level=level,
                        mode=mode,
                        low_confidence=low_confidence,
                        previous=previous,
                        said=said,
                        reply=reply,
                        facts=facts_known,
                    ),
                    user_id=user.id,
                )
                if mode in ("every", "important") and not low_confidence:
                    corrections = [
                        c
                        for c in check.corrections
                        if c.matches(said) and (mode == "every" or c.importance == "important")
                    ]
                heard = reply.casefold()
                vocabulary = [
                    v
                    for v in check.new_vocabulary
                    if v.text.strip() and v.text.strip().casefold() in heard
                ][:2]
                facts = check.learner_facts
            except ClaudeError:
                pass  # feedback is optional; the conversation goes on without it
        if corrections or vocabulary or facts:
            async with sessionmaker() as s:
                added += await memory.learn_from_turn(
                    s,
                    user.id,
                    lang.code,
                    said=said,
                    corrections=corrections,
                    vocabulary=vocabulary,
                    facts=facts,
                    source="voice",
                    source_ref=str(conv_id),
                    max_word_cards=memory.MAX_WORD_CARDS,
                )
                m = await s.get(TutorMessage, out.id)
                if m is not None:
                    m.extra = {
                        **m.extra,
                        "corrections": [x.model_dump() for x in corrections],
                        "new_vocabulary": [v.model_dump() for v in vocabulary],
                        "cards_added": added,
                    }
                    out = m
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

    return StreamingResponse(events(), media_type="text/event-stream", headers=_SSE_HEADERS)


_SSE_HEADERS = {"Cache-Control": "no-cache", "X-Accel-Buffering": "no"}
