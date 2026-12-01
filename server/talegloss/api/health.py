from fastapi import APIRouter, Request
from pydantic import BaseModel

from talegloss import __version__

router = APIRouter()


class Health(BaseModel):
    status: str  # "ok" or "degraded"
    version: str
    database: bool
    claude_configured: bool
    models: dict[str, str]


@router.get("/api/health", response_model=Health)
async def health(request: Request) -> Health:
    state = request.app.state
    db_ok = await state.db_ping()
    return Health(
        status="ok" if db_ok else "degraded",
        version=__version__,
        database=db_ok,
        claude_configured=state.settings.anthropic_api_key is not None,
        models=state.models.as_dict(),
    )
