from fastapi import APIRouter, Depends, HTTPException, Request, status
from pydantic import BaseModel, Field
from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.auth import (
    DUMMY_HASH,
    TokenPair,
    current_user,
    get_session,
    hash_password,
    verify_password,
)
from talegloss.db.models import LanguageProfile, User, UserPreferences
from talegloss.languages import LANGUAGES

router = APIRouter(prefix="/api/auth", tags=["auth"])


class SetupStatus(BaseModel):
    setup_required: bool


class SetupRequest(BaseModel):
    username: str = Field(min_length=3, max_length=64, pattern=r"^[A-Za-z0-9_.-]+$")
    password: str = Field(min_length=12, max_length=256)
    display_name: str = Field(min_length=1, max_length=100)
    device_name: str = Field(default="", max_length=100)
    # Languages to learn, first one current. More can be added later from the app.
    languages: list[str] = Field(default=["es-MX", "de-DE"], min_length=1, max_length=20)


class LoginRequest(BaseModel):
    username: str = Field(max_length=64)
    password: str = Field(max_length=256)
    device_name: str = Field(default="", max_length=100)


class RefreshRequest(BaseModel):
    refresh_token: str = Field(max_length=256)


class Tokens(BaseModel):
    access_token: str
    refresh_token: str
    token_type: str = "bearer"
    expires_in: int

    @classmethod
    def of(cls, pair: TokenPair) -> "Tokens":
        return cls(
            access_token=pair.access_token,
            refresh_token=pair.refresh_token,
            expires_in=pair.expires_in,
        )


async def _user_count(session: AsyncSession) -> int:
    return await session.scalar(select(func.count()).select_from(User)) or 0


def _client_key(request: Request) -> str:
    return request.client.host if request.client else "unknown"


@router.get("/status", response_model=SetupStatus)
async def setup_status(session: AsyncSession = Depends(get_session)) -> SetupStatus:
    return SetupStatus(setup_required=await _user_count(session) == 0)


@router.post("/setup", response_model=Tokens, status_code=status.HTTP_201_CREATED)
async def setup(
    body: SetupRequest, request: Request, session: AsyncSession = Depends(get_session)
) -> Tokens:
    """Create the owner account. Only works while no account exists."""
    if await _user_count(session) > 0:
        raise HTTPException(status.HTTP_409_CONFLICT, "Setup is already done")
    unknown = [c for c in body.languages if c not in LANGUAGES]
    if unknown:
        raise HTTPException(422, f"Unsupported language {unknown[0]}")
    chosen = list(dict.fromkeys(body.languages))
    user = User(
        username=body.username,
        password_hash=hash_password(body.password),
        display_name=body.display_name,
    )
    session.add(user)
    await session.flush()
    for code in chosen:
        session.add(LanguageProfile(user_id=user.id, language=code))
    session.add(UserPreferences(user_id=user.id, current_language=chosen[0]))
    pair = await request.app.state.tokens.issue(session, user.id, body.device_name)
    await session.commit()
    return Tokens.of(pair)


@router.post("/login", response_model=Tokens)
async def login(
    body: LoginRequest, request: Request, session: AsyncSession = Depends(get_session)
) -> Tokens:
    limiter = request.app.state.login_limiter
    key = _client_key(request)
    if limiter.blocked(key):
        raise HTTPException(
            status.HTTP_429_TOO_MANY_REQUESTS, "Too many failed sign-ins. Wait and retry."
        )
    user = await session.scalar(select(User).where(User.username == body.username))
    ok = verify_password(user.password_hash if user else DUMMY_HASH, body.password)
    if not (user and ok):
        limiter.failed(key)
        raise HTTPException(status.HTTP_401_UNAUTHORIZED, "Wrong username or password")
    limiter.succeeded(key)
    pair = await request.app.state.tokens.issue(session, user.id, body.device_name)
    await session.commit()
    return Tokens.of(pair)


@router.post("/refresh", response_model=Tokens)
async def refresh(
    body: RefreshRequest, request: Request, session: AsyncSession = Depends(get_session)
) -> Tokens:
    pair = await request.app.state.tokens.rotate(session, body.refresh_token)
    await session.commit()  # also persists a revoke-all after token reuse
    if pair is None:
        raise HTTPException(status.HTTP_401_UNAUTHORIZED, "Session expired. Sign in again.")
    return Tokens.of(pair)


@router.post("/logout", status_code=status.HTTP_204_NO_CONTENT)
async def logout(
    body: RefreshRequest,
    request: Request,
    session: AsyncSession = Depends(get_session),
    _: User = Depends(current_user),
) -> None:
    await request.app.state.tokens.revoke(session, body.refresh_token)
    await session.commit()
