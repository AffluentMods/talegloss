"""Is the server working? Answers without a login, so it says nothing else."""

from typing import Literal

from fastapi import APIRouter, Request, Response, status
from pydantic import BaseModel

from talegloss.jobs import presence

router = APIRouter()


class Health(BaseModel):
    status: Literal["ok", "degraded"]
    database: bool
    # Whether the background worker (imports, book writing) reported in lately.
    worker: bool


@router.get("/api/health", response_model=Health)
async def health(request: Request, response: Response) -> Health:
    """503 when the database is down, so Docker and monitoring notice. A missing worker leaves
    reading and learning working, so that is `degraded` with a 200."""
    state = request.app.state
    if not await state.db_ping():
        response.status_code = status.HTTP_503_SERVICE_UNAVAILABLE
        return Health(status="degraded", database=False, worker=False)
    try:
        async with state.sessionmaker() as session:
            worker = presence.online(await presence.last_seen(session, presence.SERVER_WORKER))
    except Exception:
        worker = False
    return Health(status="ok" if worker else "degraded", database=True, worker=worker)
