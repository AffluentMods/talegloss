import uuid
from datetime import datetime
from typing import Literal

from fastapi import APIRouter, Depends, HTTPException, status
from pydantic import BaseModel, Field, field_validator
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.auth import current_user, get_session
from talegloss.db.models import User, VocabularyItem
from talegloss.languages import LANGUAGES

router = APIRouter(prefix="/api/vocabulary", tags=["vocabulary"])


class VocabIn(BaseModel):
    language: str
    term: str = Field(min_length=1, max_length=200)
    lemma: str = Field(default="", max_length=200)
    part_of_speech: str = Field(default="", max_length=32)
    meaning: str = Field(default="", max_length=2000)
    notes: str = Field(default="", max_length=4000)
    context_sentence: str = Field(default="", max_length=2000)
    context_translation: str = Field(default="", max_length=2000)
    source_type: Literal["manual", "translate", "book", "tutor", "lesson", "voice", "journal"] = (
        "manual"
    )
    source_ref: str = Field(default="", max_length=64)

    @field_validator("part_of_speech", mode="before")
    @classmethod
    def _short_part_of_speech(cls, v: object) -> object:
        # Explanations describe it in a phrase ("noun (suru-verb noun when used with する)"); the
        # word is worth saving anyway, so keep the start instead of refusing it.
        return v.strip()[:32] if isinstance(v, str) else v


class VocabOut(VocabIn):
    id: uuid.UUID
    state: str
    due_at: datetime
    reps: int
    created_at: datetime


def _out(v: VocabularyItem) -> VocabOut:
    return VocabOut(
        id=v.id,
        language=v.language,
        term=v.term,
        lemma=v.lemma,
        part_of_speech=v.part_of_speech,
        meaning=v.meaning,
        notes=v.notes,
        context_sentence=v.context_sentence,
        context_translation=v.context_translation,
        source_type=v.source_type,
        source_ref=v.source_ref,
        state=v.state,
        due_at=v.due_at,
        reps=v.reps,
        created_at=v.created_at,
    )


@router.post("", response_model=VocabOut)
async def save(
    body: VocabIn,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> VocabOut:
    """Saves a word. Saving the same term again updates its meaning and context."""
    if body.language not in LANGUAGES:
        raise HTTPException(status.HTTP_404_NOT_FOUND, f"Unsupported language {body.language}")
    term = body.term.strip()
    item = await session.scalar(
        select(VocabularyItem).where(
            VocabularyItem.user_id == user.id,
            VocabularyItem.language == body.language,
            VocabularyItem.term == term,
        )
    )
    fields = body.model_dump(exclude={"term"})
    if item is None:
        item = VocabularyItem(user_id=user.id, term=term, **fields)
        session.add(item)
    else:
        for k, v in fields.items():
            if v:
                setattr(item, k, v)
    await session.commit()
    return _out(item)


@router.get("", response_model=list[VocabOut])
async def list_vocabulary(
    language: str | None = None,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> list[VocabOut]:
    q = select(VocabularyItem).where(VocabularyItem.user_id == user.id)
    if language:
        q = q.where(VocabularyItem.language == language)
    rows = await session.scalars(q.order_by(VocabularyItem.created_at.desc()).limit(2000))
    return [_out(v) for v in rows]


@router.delete("/{item_id}", status_code=status.HTTP_204_NO_CONTENT)
async def remove(
    item_id: uuid.UUID,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> None:
    item = await session.get(VocabularyItem, item_id)
    if item is None or item.user_id != user.id:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Not found")
    await session.delete(item)
    await session.commit()
