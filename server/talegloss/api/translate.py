import uuid
from datetime import UTC, datetime

from fastapi import APIRouter, Depends, HTTPException, Request, status
from pydantic import BaseModel, Field
from sqlalchemy import delete, select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.ai import requests
from talegloss.ai.prompts import PROMPT_VERSION
from talegloss.ai.schemas import TranslationResult, WordExplanation
from talegloss.api.deps import cache_key, claude, learner, require_budget
from talegloss.auth import current_user, get_session
from talegloss.db.models import AiResult, User
from talegloss.locks import one_at_a_time

router = APIRouter(prefix="/api", tags=["translate"])


class TranslateRequest(BaseModel):
    text: str = Field(min_length=1, max_length=2000)
    language: str | None = Field(default=None, description="Learning language; default current")
    context: str = Field(default="", max_length=2000)


class TranslateResponse(BaseModel):
    id: uuid.UUID
    language: str
    input_text: str
    cached: bool
    created_at: datetime
    result: TranslationResult


class ExplainRequest(BaseModel):
    selection: str = Field(min_length=1, max_length=300)
    sentence: str = Field(min_length=1, max_length=2000)
    paragraph: str = Field(default="", max_length=4000)
    language: str | None = None


class ExplainResponse(BaseModel):
    cached: bool
    result: WordExplanation


async def _cached(session: AsyncSession, user: User, key: str) -> AiResult | None:
    return await session.scalar(
        select(AiResult)
        .where(AiResult.user_id == user.id, AiResult.cache_key == key)
        .execution_options(populate_existing=True)
    )


async def _store(session: AsyncSession, user: User, row: AiResult) -> AiResult:
    """Saves an answer, or returns the one another process saved at the same moment."""
    key = row.cache_key
    session.add(row)
    try:
        await session.commit()
        return row
    except IntegrityError:
        await session.rollback()
        await session.refresh(user)  # a rollback forgets what was loaded, the user too
        found = await _cached(session, user, key)
        if found is None:
            raise
        return found


def _translation(row: AiResult, cached: bool) -> TranslateResponse:
    return TranslateResponse(
        id=row.id,
        language=row.language,
        input_text=row.input_text,
        cached=cached,
        created_at=row.created_at,
        result=TranslationResult.model_validate(row.result),
    )


@router.post("/translate", response_model=TranslateResponse)
async def translate(
    body: TranslateRequest,
    request: Request,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> TranslateResponse:
    ctx = await learner(session, user, body.language)
    if not body.text.strip():
        raise HTTPException(422, "Write something to translate.")
    key = cache_key(
        "translate", PROMPT_VERSION, ctx.language.code, ctx.level, body.text, body.context
    )
    await session.commit()  # waiting and asking the AI both happen without a connection
    async with one_at_a_time("translate", user.id, key):
        row = await _cached(session, user, key)
        if row is not None:
            row.in_history = True
            row.created_at = datetime.now(UTC)
            await session.commit()
            return _translation(row, cached=True)
        await require_budget(session, user)
        await session.commit()
        result = await claude(request).structured(
            **requests.translate(ctx.language, ctx.level, body.text, body.context),
            user_id=user.id,
        )
        row = await _store(
            session,
            user,
            AiResult(
                user_id=user.id,
                kind="translate",
                language=ctx.language.code,
                input_text=body.text.strip(),
                cache_key=key,
                result=result.model_dump(mode="json"),
            ),
        )
    return _translation(row, cached=False)


@router.post("/tutor/explain", response_model=ExplainResponse)
async def explain(
    body: ExplainRequest,
    request: Request,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> ExplainResponse:
    ctx = await learner(session, user, body.language)
    # The same sentence can mean something else in another passage.
    passage = [body.paragraph] if body.paragraph.strip() else []
    key = cache_key(
        "explain",
        PROMPT_VERSION,
        ctx.language.code,
        ctx.level,
        body.selection,
        body.sentence,
        *passage,
    )
    await session.commit()
    async with one_at_a_time("explain", key):
        row = await _cached(session, user, key)
        if row is not None:
            return ExplainResponse(cached=True, result=WordExplanation.model_validate(row.result))
        # Someone else here tapped the same word in the same place: the answer is the same.
        result = await session.scalar(
            select(AiResult.result)
            .where(AiResult.cache_key == key, AiResult.kind == "explain")
            .limit(1)
        )
        shared = result is not None
        if not shared:
            await require_budget(session, user)
            await session.commit()
            answer = await claude(request).structured(
                **requests.explain(
                    ctx.language, ctx.level, body.selection, body.sentence, body.paragraph
                ),
                user_id=user.id,
            )
            result = answer.model_dump(mode="json")
        row = await _store(
            session,
            user,
            AiResult(
                user_id=user.id,
                kind="explain",
                language=ctx.language.code,
                input_text=f"{body.selection} | {body.sentence}"[:4000],
                cache_key=key,
                result=result,
                in_history=False,
            ),
        )
    return ExplainResponse(cached=shared, result=WordExplanation.model_validate(row.result))


class HistoryItem(BaseModel):
    id: uuid.UUID
    language: str
    input_text: str
    natural_translation: str
    created_at: datetime


@router.get("/translations", response_model=list[HistoryItem])
async def history(
    limit: int = 50,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> list[HistoryItem]:
    rows = await session.scalars(
        select(AiResult)
        .where(AiResult.user_id == user.id, AiResult.kind == "translate", AiResult.in_history)
        .order_by(AiResult.created_at.desc())
        .limit(max(1, min(limit, 200)))
    )
    return [
        HistoryItem(
            id=r.id,
            language=r.language,
            input_text=r.input_text,
            natural_translation=r.result.get("natural_translation", ""),
            created_at=r.created_at,
        )
        for r in rows
    ]


@router.get("/translations/{item_id}", response_model=TranslateResponse)
async def history_item(
    item_id: uuid.UUID,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> TranslateResponse:
    row = await session.get(AiResult, item_id)
    if row is None or row.user_id != user.id or row.kind != "translate":
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Not found")
    return TranslateResponse(
        id=row.id,
        language=row.language,
        input_text=row.input_text,
        cached=True,
        created_at=row.created_at,
        result=TranslationResult.model_validate(row.result),
    )


@router.delete("/translations/{item_id}", status_code=status.HTTP_204_NO_CONTENT)
async def hide_history_item(
    item_id: uuid.UUID,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> None:
    row = await session.get(AiResult, item_id)
    if row is None or row.user_id != user.id:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Not found")
    row.in_history = False
    await session.commit()


@router.delete("/translations", status_code=status.HTTP_204_NO_CONTENT)
async def clear_history(
    user: User = Depends(current_user), session: AsyncSession = Depends(get_session)
) -> None:
    await session.execute(
        delete(AiResult).where(AiResult.user_id == user.id, AiResult.kind == "translate")
    )
    await session.commit()
