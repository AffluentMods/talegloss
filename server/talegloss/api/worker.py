"""Endpoints for the GPU worker on the PC. Authenticated with a worker token, not a user login.

The worker only makes outbound requests: it claims a job, downloads any reference images, runs
the job on the local GPU, and uploads the result.
"""

import hmac
import json
import logging
import uuid
from datetime import timedelta
from pathlib import PurePosixPath

from fastapi import (
    APIRouter,
    Depends,
    Header,
    HTTPException,
    Request,
    Response,
    status,
)
from fastapi.responses import FileResponse
from pydantic import BaseModel, Field
from sqlalchemy.ext.asyncio import AsyncSession
from starlette.datastructures import UploadFile

from talegloss.auth import get_session
from talegloss.books.illustrate import reference_keys, store_image
from talegloss.books.narrate import add_references
from talegloss.db.models import Book, Job
from talegloss.jobs import presence, queue
from talegloss.jobs.outcome import ended_badly, lock_job, reap

log = logging.getLogger(__name__)

router = APIRouter(prefix="/api/worker", tags=["gpu worker"])

MAX_RESULT_BYTES = 60 * 1024 * 1024
MAX_CLIP_BYTES = 10 * 1024 * 1024  # one voice sample, a few seconds of WAV
MAX_CLIPS = 40
MAX_META_BYTES = 30 * 1024 * 1024  # older workers put the voice samples in here
PC_FAILED = "The PC couldn't finish this. Try again."


def require_worker(request: Request, authorization: str | None = Header(default=None)) -> None:
    expected = request.app.state.worker_token
    given = (authorization or "").removeprefix("Bearer ").strip()
    # Bytes: comparing text refuses anything that isn't ASCII with an error instead of a 401.
    if not given or not hmac.compare_digest(given.encode(), expected.encode()):
        raise HTTPException(status.HTTP_401_UNAUTHORIZED, "Worker token required")


class ClaimRequest(BaseModel):
    kinds: list[str] = Field(default_factory=lambda: ["image.generate"])
    worker: str = Field(default="", max_length=100)


class Reference(BaseModel):
    name: str
    url: str


class ClaimedJob(BaseModel):
    id: uuid.UUID
    kind: str
    payload: dict
    references: list[Reference] = []


class ProgressIn(BaseModel):
    progress: float = Field(ge=0, le=1)
    message: str = Field(default="", max_length=500)


class FailIn(BaseModel):
    error: str = Field(max_length=4000)
    retry: bool = True


async def _running(session: AsyncSession, job_id: uuid.UUID, lock: bool = False) -> Job:
    """The job, if it is still this worker's to report on. `lock` for reports that end it, so the
    same report sent twice is only counted once."""
    job = await (lock_job(session, job_id) if lock else session.get(Job, job_id))
    if job is None or job.queue != "gpu":
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Job not found")
    if job.status != "running":
        raise HTTPException(status.HTTP_409_CONFLICT, f"Job is {job.status}")
    return job


@router.post("/claim", response_model=ClaimedJob, dependencies=[Depends(require_worker)])
async def claim(body: ClaimRequest, session: AsyncSession = Depends(get_session)):
    await presence.seen(session, presence.GPU_WORKER)
    await reap(session, "gpu")
    job = await queue.claim(session, "gpu", kinds=body.kinds)
    if job is None:
        await session.rollback()
        return Response(status_code=status.HTTP_204_NO_CONTENT)
    job.message = f"claimed by {body.worker or 'gpu worker'}"
    await session.commit()

    payload = job.payload
    refs: list[Reference] = []
    if job.kind == "tts.chapter":
        payload = await add_references(session, job)
        if payload is None:  # its voices are being made right now; look again shortly
            await queue.pause(session, job)
            job.run_after = queue.now() + timedelta(seconds=30)
            await session.commit()
            return Response(status_code=status.HTTP_204_NO_CONTENT)
        await session.commit()
    elif names := payload.get("references"):
        book = await session.get(Book, uuid.UUID(payload["book_id"]))
        if book is not None:
            refs = [
                Reference(name=n, url=f"/api/worker/files/{k}")
                for n, k in reference_keys(book, names)
            ]
    return ClaimedJob(id=job.id, kind=job.kind, payload=payload, references=refs)


@router.get("/files/{key:path}", dependencies=[Depends(require_worker)])
async def worker_file(key: str, request: Request) -> FileResponse:
    allowed = (key.startswith("books/") and "/refs/" in key) or key.startswith("recordings/")
    if not allowed:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Not found")
    try:
        path = request.app.state.storage.path(key)
    except ValueError as e:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Not found") from e
    if not path.is_file():
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Not found")
    return FileResponse(path)


@router.post("/jobs/{job_id}/progress", dependencies=[Depends(require_worker)])
async def progress(
    job_id: uuid.UUID, body: ProgressIn, session: AsyncSession = Depends(get_session)
) -> dict:
    await _running(session, job_id)
    await presence.seen(session, presence.GPU_WORKER)
    keep_going = await queue.heartbeat(session, job_id, body.progress, body.message)
    return {"continue": keep_going}


async def _read(part: UploadFile, limit: int) -> bytes:
    data = await part.read(limit + 1)
    if len(data) > limit:
        raise HTTPException(413, "Result too large")
    return data


@router.post("/jobs/{job_id}/result", dependencies=[Depends(require_worker)])
async def result(
    job_id: uuid.UUID, request: Request, session: AsyncSession = Depends(get_session)
) -> dict:
    """The finished file as `file`, facts about it as JSON in `meta`, and new voice samples as
    `voice` files named after the voice they belong to."""
    await _running(session, job_id)
    async with request.form(
        max_files=MAX_CLIPS + 1, max_fields=5, max_part_size=MAX_META_BYTES
    ) as form:
        file, meta = form.get("file"), form.get("meta") or "{}"
        if not isinstance(file, UploadFile) or not isinstance(meta, str):
            raise HTTPException(422, "Send the result as `file` and its details as `meta`.")
        data = await _read(file, MAX_RESULT_BYTES)
        clips = {
            PurePosixPath(v.filename or "").stem: await _read(v, MAX_CLIP_BYTES)
            for v in form.getlist("voice")
            if isinstance(v, UploadFile)
        }
    try:
        info = json.loads(meta)
    except json.JSONDecodeError:
        info = {}
    if not isinstance(info, dict):
        info = {}
    if clips:
        info["clips"] = clips

    job = await _running(session, job_id, lock=True)
    storage = request.app.state.storage
    try:
        if job.kind == "image.generate":
            key = await store_image(session, storage, job, data)
            done = {"key": key, **{k: v for k, v in info.items() if k in ("seconds", "seed")}}
        else:
            handler = request.app.state.gpu_result_handlers.get(job.kind)
            if handler is None:
                raise ValueError(f"no result handler for {job.kind}")
            done = await handler(session, storage, job, data, info)
    except (ValueError, KeyError, TypeError) as e:
        # Doing it again would give the same answer.
        log.warning("result of job %s refused: %s", job_id, e)
        await session.rollback()
        session.info.pop("delete_after_commit", None)
        job = await _running(session, job_id, lock=True)
        await queue.fail(session, job, f"{type(e).__name__}: {e}", retry=False, shown=PC_FAILED)
        await ended_badly(session, job)
        await session.commit()
        raise HTTPException(422, str(e)) from e
    await queue.succeed(session, job, done)
    await session.commit()
    for old in session.info.pop("delete_after_commit", []):
        storage.delete(old)
    return {"status": "succeeded"}


@router.post("/jobs/{job_id}/fail", dependencies=[Depends(require_worker)])
async def fail(
    job_id: uuid.UUID, body: FailIn, request: Request, session: AsyncSession = Depends(get_session)
) -> dict:
    job = await _running(session, job_id, lock=True)
    log.warning("job %s (%s) failed on the PC: %s", job_id, job.kind, body.error[:500])
    await queue.fail(session, job, body.error, retry=body.retry, shown=PC_FAILED)
    await ended_badly(session, job)
    await session.commit()
    if job.status in ("failed", "cancelled") and job.payload.get("recording_key"):
        request.app.state.storage.delete(job.payload["recording_key"])  # don't keep recordings
    return {"status": job.status}
