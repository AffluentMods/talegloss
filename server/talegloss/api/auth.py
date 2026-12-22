import asyncio
import ipaddress
import logging
import uuid
from datetime import UTC, datetime
from pathlib import Path

from fastapi import APIRouter, Depends, HTTPException, Request, status
from pydantic import BaseModel, Field
from sqlalchemy import func, select, text, update
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.api.household import MEMBER_BUDGET_USD, invite_hash
from talegloss.auth import (
    DUMMY_HASH,
    TokenPair,
    current_session_id,
    current_user,
    get_session,
    hash_password_async,
    load_setup_code,
    setup_code_matches,
    verify_password_async,
)
from talegloss.budget import DEFAULT_BUDGET_USD
from talegloss.db.models import Invite, LanguageProfile, User, UserPreferences
from talegloss.languages import CEFR_LEVELS, LANGUAGES

router = APIRouter(prefix="/api/auth", tags=["auth"])
log = logging.getLogger(__name__)

# One API process serves the app; this lock stops two setup calls from both seeing zero accounts.
# On Postgres an advisory lock covers extra processes as well.
_setup_lock = asyncio.Lock()
_SETUP_ADVISORY_KEY = 0x7A1E6105


# Wrong passwords allowed for one account in 15 minutes, whatever addresses they come from. Higher
# than the limit per address (10), so a stranger can't easily keep the real person out.
ACCOUNT_ATTEMPTS = 30
TOO_MANY = "Too many tries. Wait 15 minutes, then try again."


class SetupStatus(BaseModel):
    setup_required: bool


class NewAccount(BaseModel):
    username: str = Field(min_length=3, max_length=64, pattern=r"^[A-Za-z0-9_.-]+$")
    password: str = Field(min_length=12, max_length=256)
    display_name: str = Field(min_length=1, max_length=100)
    device_name: str = Field(default="", max_length=100)
    # Languages to learn, first one current. More can be added later from the app.
    languages: list[str] = Field(default=["es-MX", "de-DE"], min_length=1, max_length=20)
    # Starting level per language code; a language left out starts at A1.
    levels: dict[str, str] = Field(default_factory=dict, max_length=20)


class SetupRequest(NewAccount):
    # The one-time code from the server log or storage_root/.setup_code.
    setup_code: str = Field(default="", max_length=64)


class JoinRequest(NewAccount):
    invite_code: str = Field(max_length=64)


class LoginRequest(BaseModel):
    username: str = Field(max_length=64)
    password: str = Field(max_length=256)
    device_name: str = Field(default="", max_length=100)


class RefreshRequest(BaseModel):
    refresh_token: str = Field(max_length=256)


class PasswordChange(BaseModel):
    current_password: str = Field(max_length=256)
    new_password: str = Field(min_length=12, max_length=256)


class SessionOut(BaseModel):
    id: uuid.UUID
    device_name: str
    created_at: datetime
    last_used_at: datetime
    current: bool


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
    host = request.client.host if request.client else "unknown"
    try:
        address = ipaddress.ip_address(host)
    except ValueError:
        return host
    if address.version == 6:
        # One home or phone has a whole /64 to pick addresses from.
        return str(ipaddress.ip_network((address, 64), strict=False))
    return host


def _check_choices(body: NewAccount) -> None:
    unknown = [c for c in body.languages if c not in LANGUAGES]
    if unknown:
        raise HTTPException(422, f"Unsupported language {unknown[0]}")
    if any(level not in CEFR_LEVELS for level in body.levels.values()):
        raise HTTPException(422, "Level must be one of A1, A2, B1, B2 or C1")


async def _create_user(
    session: AsyncSession, body: NewAccount, password_hash: str, *, owner: bool
) -> User:
    user = User(
        username=body.username,
        password_hash=password_hash,
        display_name=body.display_name,
        is_owner=owner,
    )
    session.add(user)
    await session.flush()
    chosen = list(dict.fromkeys(body.languages))
    for code in chosen:
        session.add(
            LanguageProfile(user_id=user.id, language=code, cefr_level=body.levels.get(code, "A1"))
        )
    session.add(
        UserPreferences(
            user_id=user.id,
            current_language=chosen[0],
            monthly_budget_usd=DEFAULT_BUDGET_USD if owner else MEMBER_BUDGET_USD,
        )
    )
    return user


@router.get("/status", response_model=SetupStatus)
async def setup_status(session: AsyncSession = Depends(get_session)) -> SetupStatus:
    return SetupStatus(setup_required=await _user_count(session) == 0)


@router.post("/setup", response_model=Tokens, status_code=status.HTTP_201_CREATED)
async def setup(
    body: SetupRequest, request: Request, session: AsyncSession = Depends(get_session)
) -> Tokens:
    """Create the owner account. Only works while no account exists, with the setup code."""
    limiter = request.app.state.login_limiter
    key = "setup:" + _client_key(request)
    if not limiter.attempt(key):
        raise HTTPException(status.HTTP_429_TOO_MANY_REQUESTS, TOO_MANY)
    if await _user_count(session) > 0:
        raise HTTPException(status.HTTP_409_CONFLICT, "Setup is already done")
    expected = load_setup_code(request.app.state.settings)
    if not setup_code_matches(expected, body.setup_code):
        raise HTTPException(
            status.HTTP_403_FORBIDDEN,
            "Wrong setup code. It is in the server log, or in .setup_code in its media folder.",
        )
    limiter.release(key)
    _check_choices(body)
    password_hash = await hash_password_async(request.app.state.password_slots, body.password)
    async with _setup_lock:
        bind = session.get_bind()
        if bind.dialect.name == "postgresql":
            await session.execute(
                text("SELECT pg_advisory_xact_lock(:k)"), {"k": _SETUP_ADVISORY_KEY}
            )
        if await _user_count(session) > 0:
            raise HTTPException(status.HTTP_409_CONFLICT, "Setup is already done")
        user = await _create_user(session, body, password_hash, owner=True)
        pair = await request.app.state.tokens.issue(session, user.id, body.device_name)
        await session.commit()
    # The code is useless from now on; don't leave it on disk.
    code_file = Path(request.app.state.settings.storage_root) / ".setup_code"
    code_file.unlink(missing_ok=True)
    log.info("owner account created; the setup code is no longer accepted")
    return Tokens.of(pair)


@router.post("/join", response_model=Tokens, status_code=status.HTTP_201_CREATED)
async def join(
    body: JoinRequest, request: Request, session: AsyncSession = Depends(get_session)
) -> Tokens:
    """Create an account with an invite code from the owner. Each code works once."""
    limiter = request.app.state.login_limiter
    key = "join:" + _client_key(request)
    if not limiter.attempt(key):
        raise HTTPException(status.HTTP_429_TOO_MANY_REQUESTS, TOO_MANY)
    now = datetime.now(UTC)
    usable = (
        Invite.code_hash == invite_hash(body.invite_code),
        Invite.used_at.is_(None),
        Invite.expires_at > now,
    )
    wrong = HTTPException(
        status.HTTP_403_FORBIDDEN, "This invite code is wrong, used or expired. Ask for a new one."
    )
    if await session.scalar(select(Invite.id).where(*usable)) is None:
        raise wrong
    limiter.release(key)
    _check_choices(body)
    await session.commit()  # don't hold a database connection while hashing
    password_hash = await hash_password_async(request.app.state.password_slots, body.password)
    taken = HTTPException(status.HTTP_409_CONFLICT, "That username is taken. Pick another one.")
    if await session.scalar(
        select(User.id).where(func.lower(User.username) == body.username.lower())
    ):
        raise taken
    # Claimed in one statement: of two people using the code at once, only one gets it.
    claimed = await session.execute(
        update(Invite)
        .where(*usable)
        .values(used_at=now)
        .execution_options(synchronize_session=False)
    )
    if claimed.rowcount != 1:
        raise wrong
    try:
        user = await _create_user(session, body, password_hash, owner=False)
    except IntegrityError as e:
        await session.rollback()  # the invite stays usable
        raise taken from e
    await session.execute(
        update(Invite)
        .where(Invite.code_hash == invite_hash(body.invite_code))
        .values(used_by=user.id)
        .execution_options(synchronize_session=False)
    )
    pair = await request.app.state.tokens.issue(session, user.id, body.device_name)
    await session.commit()
    return Tokens.of(pair)


@router.post("/login", response_model=Tokens)
async def login(
    body: LoginRequest, request: Request, session: AsyncSession = Depends(get_session)
) -> Tokens:
    limiter = request.app.state.login_limiter
    key, account = _client_key(request), "account:" + body.username.lower()
    # Counted before the password is checked: attempts sent all at once don't get extra tries.
    if not limiter.attempt(key) or not limiter.attempt(account, ACCOUNT_ATTEMPTS):
        raise HTTPException(status.HTTP_429_TOO_MANY_REQUESTS, TOO_MANY)
    user = await session.scalar(select(User).where(User.username == body.username))
    await session.commit()  # don't hold a database connection while hashing
    ok = await verify_password_async(
        request.app.state.password_slots, user.password_hash if user else DUMMY_HASH, body.password
    )
    if not (user and ok):
        raise HTTPException(status.HTTP_401_UNAUTHORIZED, "Wrong username or password")
    limiter.release(key)
    limiter.clear(account)
    pair = await request.app.state.tokens.issue(session, user.id, body.device_name)
    await session.commit()
    return Tokens.of(pair)


@router.post("/refresh", response_model=Tokens)
async def refresh(
    body: RefreshRequest, request: Request, session: AsyncSession = Depends(get_session)
) -> Tokens:
    pair = await request.app.state.tokens.rotate(session, body.refresh_token)
    await session.commit()  # also keeps the end of a session whose old token was reused
    if pair is None:
        raise HTTPException(status.HTTP_401_UNAUTHORIZED, "Session expired. Sign in again.")
    return Tokens.of(pair)


@router.post("/logout", status_code=status.HTTP_204_NO_CONTENT)
async def logout(
    body: RefreshRequest, request: Request, session: AsyncSession = Depends(get_session)
) -> None:
    """Ends this device's session. The refresh token is enough: the access token may have expired."""
    await request.app.state.tokens.revoke(session, body.refresh_token)
    await session.commit()


@router.post("/password", response_model=Tokens)
async def change_password(
    body: PasswordChange,
    request: Request,
    user: User = Depends(current_user),
    current: uuid.UUID | None = Depends(current_session_id),
    session: AsyncSession = Depends(get_session),
) -> Tokens:
    """Sets a new password, ends every session and starts a new one on this device."""
    state = request.app.state
    key = f"password:{user.id}"
    if not state.login_limiter.attempt(key):
        raise HTTPException(status.HTTP_429_TOO_MANY_REQUESTS, TOO_MANY)
    await session.commit()  # don't hold a database connection while hashing
    if not await verify_password_async(
        state.password_slots, user.password_hash, body.current_password
    ):
        # Not a 401: the app would take that as an expired session.
        raise HTTPException(status.HTTP_403_FORBIDDEN, "The current password is wrong.")
    state.login_limiter.clear(key)
    new_hash = await hash_password_async(state.password_slots, body.new_password)
    device = next(
        (s.device_name for s in await state.tokens.sessions(session, user.id) if s.id == current),
        "",
    )
    await state.tokens.revoke_all(session, user.id)
    user.password_hash = new_hash
    pair = await state.tokens.issue(session, user.id, device)
    await session.commit()
    return Tokens.of(pair)


@router.get("/sessions", response_model=list[SessionOut])
async def list_sessions(
    request: Request,
    user: User = Depends(current_user),
    current: uuid.UUID | None = Depends(current_session_id),
    session: AsyncSession = Depends(get_session),
) -> list[SessionOut]:
    """Where this account is signed in."""
    return [
        SessionOut(
            id=s.id,
            device_name=s.device_name,
            created_at=s.created_at,
            last_used_at=s.last_used_at,
            current=s.id == current,
        )
        for s in await request.app.state.tokens.sessions(session, user.id)
    ]


@router.delete("/sessions/{session_id}", status_code=status.HTTP_204_NO_CONTENT)
async def end_session(
    session_id: uuid.UUID,
    request: Request,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> None:
    tokens = request.app.state.tokens
    await tokens.lock_user(session, user.id)
    if not await tokens.end_session(session, user.id, session_id):
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Not found")
    await session.commit()


@router.post("/sessions/revoke-others", status_code=status.HTTP_204_NO_CONTENT)
async def end_other_sessions(
    request: Request,
    user: User = Depends(current_user),
    current: uuid.UUID | None = Depends(current_session_id),
    session: AsyncSession = Depends(get_session),
) -> None:
    if current is None:  # a token from before sessions had names; it is renewed within minutes
        raise HTTPException(
            status.HTTP_409_CONFLICT, "Try again in 15 minutes, or sign out and in again."
        )
    await request.app.state.tokens.revoke_all(session, user.id, keep=current)
    await session.commit()
