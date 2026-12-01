"""Pronunciation practice: the app uploads a recording, the GPU worker assesses it, Claude explains.

Assessment happens on the PC (faster-whisper for the transcript, a phoneme recogniser compared
against the expected pronunciation). Only issues the assessor reports with confidence are explained;
when it can't tell, the learner is told so instead of being given an invented problem.
Recordings are deleted as soon as the assessment is stored.
"""

import uuid
from datetime import UTC, datetime

from fastapi import APIRouter, Depends, File, Form, HTTPException, Request, UploadFile, status
from pydantic import BaseModel, Field
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.ai.models import ModelRole
from talegloss.api.deps import claude, learner, require_budget
from talegloss.auth import current_user, get_session
from talegloss.db.models import Job, User
from talegloss.jobs.queue import enqueue
from talegloss.providers.storage import Storage

router = APIRouter(prefix="/api/speech", tags=["speech"])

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


class Tip(BaseModel):
    word: str
    issue: str = Field(description="What went wrong, plainly, in English")
    how_to_fix: str = Field(
        description="A concrete mouth or tongue instruction, or a comparison with an English sound"
    )


class Coaching(BaseModel):
    summary: str = Field(description="One or two encouraging, honest sentences about the attempt")
    tips: list[Tip] = Field(
        description="One tip per reported issue, most important first; at most 4"
    )
    uncertain_note: str = Field(
        description="If some sounds could not be assessed, say so plainly; empty otherwise"
    )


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
            job_id=job.id, status=job.status, message=job.error or "The assessment failed."
        )

    result = dict(job.result)
    if "coaching" not in result:
        result["coaching"] = await _coach(request, session, user, job.payload, result)
        job.result = result
        await session.commit()
    return AssessmentOut(job_id=job.id, status="succeeded", result=result)


async def _coach(
    request: Request, session: AsyncSession, user: User, payload: dict, result: dict
) -> dict:
    issues = [i for i in result.get("issues", []) if i.get("confident")]
    uncertain = [i for i in result.get("issues", []) if not i.get("confident")]
    if not result.get("matched_text", True):
        return Coaching(
            summary="It sounded like you said something different from the sentence, so the sounds weren't assessed.",
            tips=[],
            uncertain_note=f"Heard: “{result.get('transcript', '')}”. Try again, reading the sentence exactly.",
        ).model_dump()
    if not issues:
        note = "Some sounds were unclear in the recording and weren't judged." if uncertain else ""
        return Coaching(
            summary="Clear and accurate. Nice work.", tips=[], uncertain_note=note
        ).model_dump()
    await require_budget(session, user)
    ctx = await learner(session, user, payload.get("code"))
    listing = "\n".join(
        f"- word '{i['word']}': expected [{i['expected']}], heard [{i['heard'] or 'nothing'}] ({i['kind']})"
        for i in issues
    )
    coaching = await claude(request).structured(
        role=ModelRole.FAST,
        purpose="speech.coach",
        system=(
            f"You are a friendly {ctx.language.name} pronunciation coach for an English speaker at level "
            f"{ctx.level}. Explain ONLY the issues listed (IPA sounds from an automatic assessor). Never add "
            "problems that are not listed. Give practical articulation tips, comparing with English sounds where "
            f"helpful. {ctx.language.tutor_guidance[:400]}"
        ),
        messages=[
            {
                "role": "user",
                "content": f"Sentence: {payload['text']}\nScore: {result.get('score')}\nIssues:\n{listing}\n"
                f"Unassessed sounds: {len(uncertain)}",
            }
        ],
        output_model=Coaching,
        user_id=user.id,
        max_tokens=1500,
    )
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
