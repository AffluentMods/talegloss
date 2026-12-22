"""Pronunciation practice: the app uploads a recording, the GPU worker assesses it, Claude explains.

Assessment happens on the PC (faster-whisper for the transcript, a phoneme recogniser compared
against the expected pronunciation). Only issues the assessor reports with confidence are explained;
when it can't tell, the learner is told so instead of being given an invented problem.
Recordings are deleted as soon as the assessment is stored.
"""

import uuid
from datetime import UTC, datetime

from fastapi import APIRouter, Depends, File, Form, HTTPException, Request, UploadFile, status
from pydantic import BaseModel
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.ai import requests
from talegloss.ai.claude import ClaudeError
from talegloss.ai.schemas import Coaching, Tip
from talegloss.api.deps import claude, learner
from talegloss.auth import current_user, get_session
from talegloss.budget import budget_problem
from talegloss.db.models import Job, User
from talegloss.jobs.queue import enqueue
from talegloss.locks import one_at_a_time
from talegloss.providers.storage import Storage

router = APIRouter(prefix="/api/speech", tags=["speech"])
__all__ = ["Coaching", "Tip", "router", "store_assessment"]

MAX_RECORDING_BYTES = 5 * 1024 * 1024  # about a minute of compressed audio
AUDIO_TYPES = {
    "audio/mp4",
    "audio/m4a",
    "audio/aac",
    "audio/ogg",
    "audio/webm",
    "audio/wav",
    "audio/x-wav",
    "audio/mpeg",
    "application/octet-stream",
}


class AssessmentOut(BaseModel):
    job_id: uuid.UUID
    status: str
    message: str = ""
    result: dict = {}


@router.post("/assess", response_model=AssessmentOut, status_code=status.HTTP_202_ACCEPTED)
async def assess(
    request: Request,
    file: UploadFile = File(...),
    text: str = Form(..., min_length=1, max_length=500),
    language: str | None = Form(default=None),
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> AssessmentOut:
    ctx = await learner(session, user, language)
    data = await file.read(MAX_RECORDING_BYTES + 1)
    if len(data) > MAX_RECORDING_BYTES:
        raise HTTPException(413, "Recordings up to about a minute are supported.")
    if len(data) < 1000:
        raise HTTPException(422, "The recording is empty.")
    job = await enqueue(
        session,
        "speech.assess",
        {
            "language": ctx.language.speech_name,
            "code": ctx.language.code,
            "espeak": ctx.language.espeak,
            "whisper": ctx.language.whisper,
            "unspaced": ctx.language.unspaced,
            "text": text.strip(),
            "level": ctx.level,
        },
        user_id=user.id,
        queue="gpu",
        max_attempts=2,
    )
    key = f"recordings/{user.id}/{job.id}.audio"
    request.app.state.storage.put(key, data)
    job.payload = {**job.payload, "recording_key": key}
    await session.commit()
    return AssessmentOut(job_id=job.id, status=job.status)


@router.get("/assess/{job_id}", response_model=AssessmentOut)
async def assessment(
    job_id: uuid.UUID,
    request: Request,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> AssessmentOut:
    job = await session.get(Job, job_id)
    if job is None or job.user_id != user.id or job.kind != "speech.assess":
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Not found")
    if job.status in ("queued", "running"):
        msg = (
            "Listening…"
            if job.status == "running"
            else "Waiting for your PC's speech assessor to pick this up…"
        )
        return AssessmentOut(job_id=job.id, status=job.status, message=msg)
    if job.status != "succeeded":
        return AssessmentOut(
            job_id=job.id, status=job.status, message=job.message or "The assessment failed."
        )

    if "coaching" not in job.result:
        await session.commit()
        async with one_at_a_time("coaching", job_id):
            await session.refresh(job)
            if "coaching" not in job.result:
                coaching = await _coach(request, session, user, job.payload, job.result)
                if coaching is None:
                    # Not stored, so the next look tries again. The score doesn't depend on it.
                    result = {**job.result, "coaching": None}
                    return AssessmentOut(job_id=job.id, status="succeeded", result=result)
                job.result = {**job.result, "coaching": coaching}
                await session.commit()
    return AssessmentOut(job_id=job.id, status="succeeded", result=job.result)


UNCLEAR = "The recording was too unclear to judge. Try again somewhere quieter, close to the phone."


def _no_issues(score: float | None, uncertain: int) -> Coaching:
    """What to say when the assessor found nothing wrong for sure, without overselling it."""
    if uncertain >= 3 or (score is not None and score < 0.6):
        return Coaching(summary=UNCLEAR, tips=[], uncertain_note="")
    note = "Some sounds were unclear in the recording and weren't judged." if uncertain else ""
    if score is None or score >= 0.85:
        summary = "Clear and accurate. Nice work."
    else:
        summary = "Easy to understand, and no sound stood out as wrong."
    return Coaching(summary=summary, tips=[], uncertain_note=note)


async def _coach(
    request: Request, session: AsyncSession, user: User, payload: dict, result: dict
) -> dict | None:
    """Advice on the assessment, or None when the AI can't be asked right now."""
    issues = [i for i in result.get("issues", []) if i.get("confident")]
    uncertain = [i for i in result.get("issues", []) if not i.get("confident")]
    if not result.get("matched_text", True):
        return Coaching(
            summary="It sounded like you said something different from the sentence, so the sounds weren't assessed.",
            tips=[],
            uncertain_note=f"Heard: “{result.get('transcript', '')}”. Try again, reading the sentence exactly.",
        ).model_dump()
    if not issues:
        return _no_issues(result.get("score"), len(uncertain)).model_dump()
    if await budget_problem(session, user.id):
        return None
    ctx = await learner(session, user, payload.get("code"))
    await session.commit()  # don't hold a database connection meanwhile
    try:
        coaching = await claude(request).structured(
            **requests.coaching(
                ctx.language,
                level=ctx.level,
                text=payload["text"],
                score=result.get("score"),
                issues=issues,
                uncertain=len(uncertain),
            ),
            user_id=user.id,
        )
    except ClaudeError:
        return None
    return coaching.model_dump()


async def store_assessment(
    session: AsyncSession, storage: Storage, job: Job, data: bytes, info: dict
) -> dict:
    """GPU result handler: keeps the assessment, deletes the recording."""
    key = job.payload.get("recording_key")
    if key:
        storage.delete(key)
    allowed = ("transcript", "matched_text", "score", "words", "issues", "seconds")
    return {k: info[k] for k in allowed if k in info} | {
        "assessed_at": datetime.now(UTC).isoformat()
    }
