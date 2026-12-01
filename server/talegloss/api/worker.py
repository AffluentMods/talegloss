"""Endpoints for the GPU worker on the PC. Authenticated with a worker token, not a user login.

The worker only makes outbound requests: it claims a job, downloads any reference images, runs
the job on the local GPU, and uploads the result.
"""

import hmac
import json
import uuid

from fastapi import (
    APIRouter,
    Depends,
    File,
    Form,
    Header,
    HTTPException,
    Request,
    Response,
    UploadFile,
    status,
)
from fastapi.responses import FileResponse
from pydantic import BaseModel, Field
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.auth import get_session
from talegloss.books.illustrate import reference_keys, store_image
from talegloss.db.models import Book, Job
from talegloss.jobs import queue

router = APIRouter(prefix="/api/worker", tags=["gpu worker"])

MAX_RESULT_BYTES = 60 * 1024 * 1024


def require_worker(request: Request, authorization: str | None = Header(default=None)) -> None:
    expected = request.app.state.worker_token
    given = (authorization or "").removeprefix("Bearer ").strip()
    if not given or not hmac.compare_digest(given, expected):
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


async def _running(session: AsyncSession, job_id: uuid.UUID) -> Job:
    job = await session.get(Job, job_id)
    if job is None or job.queue != "gpu":
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Job not found")
    if job.status != "running":
        raise HTTPException(status.HTTP_409_CONFLICT, f"Job is {job.status}")
    return job


@router.post("/claim", response_model=ClaimedJob, dependencies=[Depends(require_worker)])
async def claim(body: ClaimRequest, session: AsyncSession = Depends(get_session)):
    job = await queue.claim(session, "gpu", kinds=body.kinds)
    if job is None:
        await session.rollback()
        return Response(status_code=status.HTTP_204_NO_CONTENT)
    refs: list[Reference] = []
    names = job.payload.get("references") or []
    if names and "book_id" in job.payload:
        book = await session.get(Book, uuid.UUID(job.payload["book_id"]))
        if book is not None:
            refs = [
                Reference(name=n, url=f"/api/worker/files/{k}")
                for n, k in reference_keys(book, names)
            ]
    job.message = f"claimed by {body.worker or 'gpu worker'}"
    await session.commit()
    return ClaimedJob(id=job.id, kind=job.kind, payload=job.payload, references=refs)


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
    keep_going = await queue.heartbeat(session, job_id, body.progress, body.message)
    return {"continue": keep_going}


@router.post("/jobs/{job_id}/result", dependencies=[Depends(require_worker)])
async def result(
    job_id: uuid.UUID,
    request: Request,
    file: UploadFile = File(...),
    meta: str = Form(default="{}"),
    session: AsyncSession = Depends(get_session),
) -> dict:
    job = await _running(session, job_id)
    data = await file.read(MAX_RESULT_BYTES + 1)
    if len(data) > MAX_RESULT_BYTES:
        raise HTTPException(413, "Result too large")
    try:
        info = json.loads(meta) if meta else {}
    except json.JSONDecodeError:
        info = {}
    if job.kind == "image.generate":
        try:
            key = await store_image(session, request.app.state.storage, job, data)
        except ValueError as e:
            await queue.fail(session, job, str(e), retry=False)
            await session.commit()
            raise HTTPException(422, str(e)) from e
        await queue.succeed(
            session,
            job,
            {"key": key, **{k: v for k, v in info.items() if k in ("seconds", "seed")}},
        )
    else:
        handler = request.app.state.gpu_result_handlers.get(job.kind)
        if handler is None:
            raise HTTPException(422, f"No result handler for {job.kind}")
        await queue.succeed(
            session, job, await handler(session, request.app.state.storage, job, data, info)
        )
    await session.commit()
    return {"status": "succeeded"}


@router.post("/jobs/{job_id}/fail", dependencies=[Depends(require_worker)])
async def fail(
    job_id: uuid.UUID, body: FailIn, request: Request, session: AsyncSession = Depends(get_session)
) -> dict:
    job = await _running(session, job_id)
    await queue.fail(session, job, body.error, retry=body.retry)
    if job.status in ("failed", "cancelled") and job.payload.get("recording_key"):
        request.app.state.storage.delete(job.payload["recording_key"])  # don't keep recordings
    await session.commit()
    return {"status": job.status}
