"""FastAPI application."""

from collections.abc import AsyncIterator, Awaitable, Callable
from contextlib import asynccontextmanager
from typing import Any

from fastapi import FastAPI, Request
from fastapi.responses import JSONResponse

from talegloss import __version__
from talegloss.ai.claude import (
    ClaudeError,
    ClaudeNotConfigured,
    ClaudeRefused,
    ClaudeService,
    ClaudeUnavailable,
)
from talegloss.ai.models import ModelRegistry
from talegloss.api import (
    auth,
    books,
    health,
    learn,
    me,
    memory,
    notebook,
    speech,
    translate,
    tutor,
    vocabulary,
    worker,
)
from talegloss.auth import LoginLimiter, TokenService, load_jwt_secret, load_worker_token
from talegloss.books.narrate import store_narration
from talegloss.config import Settings, get_settings
from talegloss.db.session import make_engine, make_sessionmaker, ping
from talegloss.providers.storage import LocalStorage

_CLAUDE_STATUS = {ClaudeNotConfigured: 503, ClaudeUnavailable: 503, ClaudeRefused: 422}


def create_app(
    settings: Settings | None = None,
    db_ping: Callable[[], Awaitable[bool]] | None = None,
    claude_client: Any | None = None,
) -> FastAPI:
    settings = settings or get_settings()

    @asynccontextmanager
    async def lifespan(app: FastAPI) -> AsyncIterator[None]:
        engine = make_engine(settings.database_url)
        app.state.engine = engine
        app.state.sessionmaker = make_sessionmaker(engine)
        app.state.db_ping = db_ping or (lambda: ping(engine))
        app.state.claude = ClaudeService(
            settings, app.state.models, app.state.sessionmaker, client=claude_client
        )
        try:
            yield
        finally:
            await engine.dispose()

    app = FastAPI(title="TaleGloss", version=__version__, lifespan=lifespan)
    app.state.settings = settings
    app.state.models = ModelRegistry(settings)
    app.state.tokens = TokenService(load_jwt_secret(settings))
    app.state.login_limiter = LoginLimiter()
    app.state.storage = LocalStorage(settings.storage_root)
    app.state.worker_token = load_worker_token(settings)
    app.state.gpu_result_handlers = {  # non-image GPU results
        "tts.chapter": store_narration,
        "speech.assess": speech.store_assessment,
    }

    @app.exception_handler(ClaudeError)
    async def claude_error(_: Request, exc: ClaudeError) -> JSONResponse:
        return JSONResponse({"detail": str(exc)}, status_code=_CLAUDE_STATUS.get(type(exc), 502))

    app.include_router(health.router)
    app.include_router(auth.router)
    app.include_router(me.router)
    app.include_router(translate.router)
    app.include_router(tutor.router)
    app.include_router(vocabulary.router)
    app.include_router(books.router)
    app.include_router(worker.router)
    app.include_router(learn.router)
    app.include_router(speech.router)
    app.include_router(memory.router)
    app.include_router(notebook.router)
    return app


app = create_app()
