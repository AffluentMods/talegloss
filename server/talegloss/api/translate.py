import uuid
from datetime import datetime

from fastapi import APIRouter, Depends, HTTPException, Request, status
from pydantic import BaseModel, Field
from sqlalchemy import delete, select
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.ai.models import ModelRole
from talegloss.ai.prompts import PROMPT_VERSION, explain_system, translate_system
from talegloss.ai.schemas import TranslationResult, WordExplanation
from talegloss.api.deps import cache_key, claude, learner, require_budget
from talegloss.auth import current_user, get_session
from talegloss.db.models import AiResult, User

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
        select(AiResult).where(AiResult.user_id == user.id, AiResult.cache_key == key)
    )


@router.post("/translate", response_model=TranslateResponse)
async def translate(
    body: TranslateRequest,
    request: Request,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> TranslateResponse:
    ctx = await learner(session, user, body.language)
    key = cache_key(
        "translate", PROMPT_VERSION, ctx.language.code, ctx.level, body.text, body.context
    )
    row = await _cached(session, user, key)
    if row is not None:
        row.in_history = True
        row.created_at = datetime.now(row.created_at.tzinfo)
        await session.commit()
        return TranslateResponse(
            id=row.id,
            language=row.language,
            input_text=row.input_text,
            cached=True,
            created_at=row.created_at,
            result=TranslationResult.model_validate(row.result),
        )

    await require_budget(session, user)
    prompt = f"Learner level: {ctx.level}\n"
    if body.context.strip():
        prompt += f"Context: {body.context.strip()}\n"
    prompt += f"Text to translate:\n{body.text.strip()}"
    result = await claude(request).structured(
        role=ModelRole.STANDARD,
        purpose="translate",
        system=translate_system(ctx.language),
        messages=[{"role": "user", "content": prompt}],
        output_model=TranslationResult,
        user_id=user.id,
        max_tokens=4000,
        effort="low",
    )
    row = AiResult(
        user_id=user.id,
        kind="translate",
        language=ctx.language.code,
        input_text=body.text.strip(),
        cache_key=key,
        result=result.model_dump(mode="json"),
    )
    session.add(row)
    await session.commit()
    return TranslateResponse(
        id=row.id,
        language=row.language,
        input_text=row.input_text,
        cached=False,
        created_at=row.created_at,
        result=result,
    )


@router.post("/tutor/explain", response_model=ExplainResponse)
async def explain(
    body: ExplainRequest,
    request: Request,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> ExplainResponse:
    ctx = await learner(session, user, body.language)
    key = cache_key(
        "explain", PROMPT_VERSION, ctx.language.code, ctx.level, body.selection, body.sentence
    )
    row = await _cached(session, user, key)
    if row is not None:
        return ExplainResponse(cached=True, result=WordExplanation.model_validate(row.result))

    await require_budget(session, user)
    prompt = (
        f"Learner level: {ctx.level}\n"
        f"Selected: {body.selection.strip()}\n"
        f"Sentence: {body.sentence.strip()}\n"
    )
    if body.paragraph.strip():
        prompt += f"Surrounding passage: {body.paragraph.strip()}\n"
    result = await claude(request).structured(
        role=ModelRole.FAST,
        purpose="explain",
        system=explain_system(ctx.language),
        messages=[{"role": "user", "content": prompt}],
        output_model=WordExplanation,
        user_id=user.id,
        max_tokens=2500,
        # Someone tapped a word and is waiting: thinking off took this from about 8s to 3s.
        quick=True,
    )
    session.add(
        AiResult(
            user_id=user.id,
            kind="explain",
            language=ctx.language.code,
            input_text=f"{body.selection} | {body.sentence}"[:4000],
            cache_key=key,
            result=result.model_dump(mode="json"),
            in_history=False,
        )
    )
    await session.commit()
    return ExplainResponse(cached=False, result=result)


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
