"""Passwords, tokens and the current-user dependency.

Access tokens: short-lived JWTs (HS256). Refresh tokens: random strings, stored only as SHA-256,
rotated on every use. All tokens from one sign-in form a family (one session on one device). A
used token still works for a minute, because the reply with the new one can get lost on the way;
after that it means the token was copied, and the family ends. Other devices are not affected.
"""

import hashlib
import hmac
import os
import re
import secrets
import time
import uuid
from collections import deque
from dataclasses import dataclass
from datetime import UTC, datetime, timedelta
from pathlib import Path

import anyio
import jwt
from argon2 import PasswordHasher
from argon2.exceptions import InvalidHashError, VerificationError
from fastapi import Depends, HTTPException, Request, status
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from sqlalchemy import delete, or_, select, update
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.config import Settings
from talegloss.db.models import RefreshToken, User

ACCESS_TTL = timedelta(minutes=15)
REFRESH_TTL = timedelta(days=60)
REFRESH_GRACE = timedelta(seconds=60)
ALGORITHM = "HS256"

_hasher = PasswordHasher()


def hash_password(password: str) -> str:
    return _hasher.hash(password)


def verify_password(password_hash: str, password: str) -> bool:
    try:
        return _hasher.verify(password_hash, password)
    except (VerificationError, InvalidHashError):
        return False


async def hash_password_async(slots: anyio.CapacityLimiter, password: str) -> str:
    """Argon2 takes about 50 ms and 64 MB, so it runs in a thread, a few at a time."""
    return await anyio.to_thread.run_sync(hash_password, password, limiter=slots)


async def verify_password_async(
    slots: anyio.CapacityLimiter, password_hash: str, password: str
) -> bool:
    return await anyio.to_thread.run_sync(verify_password, password_hash, password, limiter=slots)


# A real hash to verify against when the username does not exist, so a wrong username takes
# as long as a wrong password.
DUMMY_HASH = _hasher.hash(secrets.token_urlsafe(16))


def _secret_file(settings: Settings, name: str, configured) -> str:
    """The configured secret, or one generated on first run and kept in the storage root."""
    if configured is not None:
        return configured.get_secret_value()
    path = Path(settings.storage_root) / name
    if path.is_file():
        return path.read_text(encoding="utf-8").strip()
    path.parent.mkdir(parents=True, exist_ok=True)
    value = secrets.token_urlsafe(48)
    try:
        fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    except FileExistsError:  # another process created it first
        return path.read_text(encoding="utf-8").strip()
    with os.fdopen(fd, "w", encoding="utf-8") as f:
        f.write(value)
    return value


def load_setup_code(settings: Settings) -> str:
    """Short enough to type on a phone; only accepted while no account exists, and rate limited."""
    if settings.setup_code is not None:
        return settings.setup_code.get_secret_value()
    path = Path(settings.storage_root) / ".setup_code"
    if path.is_file():
        return path.read_text(encoding="utf-8").strip()
    path.parent.mkdir(parents=True, exist_ok=True)
    raw = secrets.token_hex(6)
    value = "-".join(raw[i : i + 4] for i in range(0, len(raw), 4))
    try:
        fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    except FileExistsError:  # another process created it first
        return path.read_text(encoding="utf-8").strip()
    with os.fdopen(fd, "w", encoding="utf-8") as f:
        f.write(value)
    return value


def setup_code_matches(expected: str, given: str) -> bool:
    def norm(v: str) -> bytes:
        return re.sub(r"[^0-9a-z]", "", v.lower()).encode("utf-8")

    return bool(norm(given)) and hmac.compare_digest(norm(expected), norm(given))


def load_jwt_secret(settings: Settings) -> str:
    return _secret_file(settings, ".jwt_secret", settings.jwt_secret)


def load_worker_token(settings: Settings) -> str:
    return _secret_file(settings, ".gpu_worker_token", settings.gpu_worker_token)


def hash_token(token: str) -> str:
    return hashlib.sha256(token.encode("utf-8")).hexdigest()


def _as_utc(value: datetime) -> datetime:
    # SQLite drops tzinfo; Postgres keeps it. Treat naive values as UTC.
    return value if value.tzinfo else value.replace(tzinfo=UTC)


@dataclass(frozen=True)
class TokenPair:
    access_token: str
    refresh_token: str
    expires_in: int


@dataclass(frozen=True)
class DeviceSession:
    """One sign-in on one device: a family of refresh tokens."""

    id: uuid.UUID
    device_name: str
    created_at: datetime
    last_used_at: datetime


def _family(row: RefreshToken) -> uuid.UUID:
    # A family is named after its first token. Rows from before families existed stand alone.
    return row.family_id or row.id


def _in_family(family_id: uuid.UUID):
    return or_(RefreshToken.family_id == family_id, RefreshToken.id == family_id)


class TokenService:
    def __init__(self, secret: str) -> None:
        self._secret = secret

    def access_token(self, user_id: uuid.UUID, session_id: uuid.UUID | None = None) -> str:
        now = datetime.now(UTC)
        claims = {"sub": str(user_id), "typ": "access", "iat": now, "exp": now + ACCESS_TTL}
        if session_id is not None:
            claims["sid"] = str(session_id)
        return jwt.encode(claims, self._secret, algorithm=ALGORITHM)

    def _claim(self, token: str, name: str) -> uuid.UUID | None:
        try:
            claims = jwt.decode(token, self._secret, algorithms=[ALGORITHM])
        except jwt.PyJWTError:
            return None
        if claims.get("typ") != "access":
            return None
        try:
            return uuid.UUID(claims[name])
        except (KeyError, ValueError):
            return None

    def user_id_from_access(self, token: str) -> uuid.UUID | None:
        return self._claim(token, "sub")

    def session_id_from_access(self, token: str) -> uuid.UUID | None:
        """The session the token belongs to. Tokens issued by older servers don't say."""
        return self._claim(token, "sid")

    async def issue(
        self,
        session: AsyncSession,
        user_id: uuid.UUID,
        device_name: str,
        family_id: uuid.UUID | None = None,
    ) -> TokenPair:
        """A new token pair: a new session, or the next token of `family_id`."""
        raw = secrets.token_urlsafe(32)
        token_id = uuid.uuid4()
        session.add(
            RefreshToken(
                id=token_id,
                user_id=user_id,
                token_hash=hash_token(raw),
                device_name=device_name[:100],
                expires_at=datetime.now(UTC) + REFRESH_TTL,
                family_id=family_id or token_id,
            )
        )
        await session.flush()
        return TokenPair(
            self.access_token(user_id, family_id or token_id),
            raw,
            int(ACCESS_TTL.total_seconds()),
        )

    async def lock_user(self, session: AsyncSession, user_id: uuid.UUID) -> None:
        # key_share: other tables may still refer to the account meanwhile.
        await session.execute(
            select(User.id).where(User.id == user_id).with_for_update(key_share=True)
        )

    async def _locked(self, session: AsyncSession, raw: str) -> RefreshToken | None:
        """The token's row, with the account locked against other renewals and sign-outs."""
        find = select(RefreshToken).where(RefreshToken.token_hash == hash_token(raw))
        row = await session.scalar(find)
        if row is None:
            return None
        await self.lock_user(session, row.user_id)
        return await session.scalar(find.execution_options(populate_existing=True))

    async def rotate(self, session: AsyncSession, raw: str) -> TokenPair | None:
        row = await self._locked(session, raw)
        if row is None:
            return None
        now = datetime.now(UTC)
        if row.revoked_at is not None or _as_utc(row.expires_at) <= now:
            return None
        family_id = _family(row)
        if row.rotated_at is not None and now - _as_utc(row.rotated_at) > REFRESH_GRACE:
            await self.end_session(session, row.user_id, family_id)
            return None
        if row.rotated_at is None:
            row.rotated_at = now
        row.family_id = family_id
        await session.flush()
        # Expired tokens are of no use to anyone. The first of a family stays: it says when the
        # session began.
        await session.execute(
            delete(RefreshToken)
            .where(
                RefreshToken.user_id == row.user_id,
                RefreshToken.expires_at < now,
                RefreshToken.id.is_distinct_from(RefreshToken.family_id),
            )
            .execution_options(synchronize_session=False)
        )
        return await self.issue(session, row.user_id, row.device_name, family_id)

    async def end_session(
        self, session: AsyncSession, user_id: uuid.UUID, family_id: uuid.UUID
    ) -> bool:
        """Ends one session. False when there is no such session for this user."""
        ended = await session.execute(
            update(RefreshToken)
            .where(
                RefreshToken.user_id == user_id,
                _in_family(family_id),
                RefreshToken.revoked_at.is_(None),
            )
            .values(revoked_at=datetime.now(UTC))
            .execution_options(synchronize_session=False)
        )
        return ended.rowcount > 0

    async def revoke(self, session: AsyncSession, raw: str) -> None:
        """Signs out the session this refresh token belongs to, whichever of its tokens it is."""
        row = await self._locked(session, raw)
        if row is not None:
            await self.end_session(session, row.user_id, _family(row))

    async def revoke_all(
        self, session: AsyncSession, user_id: uuid.UUID, keep: uuid.UUID | None = None
    ) -> None:
        """Ends every session of the user, except `keep`."""
        await self.lock_user(session, user_id)
        q = update(RefreshToken).where(
            RefreshToken.user_id == user_id, RefreshToken.revoked_at.is_(None)
        )
        if keep is not None:
            q = q.where(
                RefreshToken.id != keep,
                or_(RefreshToken.family_id.is_(None), RefreshToken.family_id != keep),
            )
        await session.execute(
            q.values(revoked_at=datetime.now(UTC)).execution_options(synchronize_session=False)
        )

    async def sessions(self, session: AsyncSession, user_id: uuid.UUID) -> list[DeviceSession]:
        """The sessions that can still be renewed, most recently used first."""
        now = datetime.now(UTC)
        rows = await session.scalars(
            select(RefreshToken)
            .where(RefreshToken.user_id == user_id, RefreshToken.revoked_at.is_(None))
            .order_by(RefreshToken.created_at)
        )
        families: dict[uuid.UUID, list[RefreshToken]] = {}
        for row in rows:
            families.setdefault(_family(row), []).append(row)
        out = [
            DeviceSession(
                id=family_id,
                device_name=tokens[-1].device_name,
                created_at=_as_utc(tokens[0].created_at),
                last_used_at=_as_utc(tokens[-1].created_at),
            )
            for family_id, tokens in families.items()
            if any(t.rotated_at is None and _as_utc(t.expires_at) > now for t in tokens)
        ]
        return sorted(out, key=lambda s: s.last_used_at, reverse=True)


class LoginLimiter:
    """Limits sign-in attempts per key (a client address, an account) in a sliding window.

    An attempt is counted before the password is checked, so attempts sent at the same moment
    can't all slip through while the first is still being checked. A success gives it back.
    """

    MAX_KEYS = 10_000

    def __init__(self, max_failures: int = 10, window_seconds: float = 900.0) -> None:
        self.max_failures = max_failures
        self.window = window_seconds
        self._attempts: dict[str, deque[float]] = {}

    def attempt(self, key: str, limit: int | None = None) -> bool:
        """Counts an attempt. False when the key has used up its attempts for now."""
        now = time.monotonic()
        if key not in self._attempts and len(self._attempts) >= self.MAX_KEYS:
            self._drop_old(now)
        q = self._attempts.setdefault(key, deque())
        while q and now - q[0] > self.window:
            q.popleft()
        if len(q) >= (limit or self.max_failures):
            return False
        q.append(now)
        return True

    def release(self, key: str) -> None:
        """Takes back one attempt: it wasn't a wrong guess."""
        q = self._attempts.get(key)
        if q:
            q.pop()
        if not q:
            self._attempts.pop(key, None)

    def clear(self, key: str) -> None:
        self._attempts.pop(key, None)

    def _drop_old(self, now: float) -> None:
        for key in [k for k, q in self._attempts.items() if not q or now - q[-1] > self.window]:
            del self._attempts[key]
        # Still full: someone is making up names. Forget the oldest rather than run out of memory.
        for key in list(self._attempts)[: max(0, len(self._attempts) - self.MAX_KEYS + 1)]:
            del self._attempts[key]


# ---------- FastAPI dependencies ----------

_bearer = HTTPBearer(auto_error=False)


async def get_session(request: Request):
    async with request.app.state.sessionmaker() as session:
        yield session


async def current_user(
    request: Request,
    creds: HTTPAuthorizationCredentials | None = Depends(_bearer),
    session: AsyncSession = Depends(get_session),
) -> User:
    unauthorized = HTTPException(
        status.HTTP_401_UNAUTHORIZED,
        detail="Not signed in",
        headers={"WWW-Authenticate": "Bearer"},
    )
    if creds is None:
        raise unauthorized
    user_id = request.app.state.tokens.user_id_from_access(creds.credentials)
    if user_id is None:
        raise unauthorized
    user = await session.get(User, user_id)
    if user is None:
        raise unauthorized
    return user


async def current_session_id(
    request: Request, creds: HTTPAuthorizationCredentials | None = Depends(_bearer)
) -> uuid.UUID | None:
    """Which of the user's sessions this request comes from, when the token says."""
    return request.app.state.tokens.session_id_from_access(creds.credentials) if creds else None


async def current_owner(user: User = Depends(current_user)) -> User:
    if not user.is_owner:
        raise HTTPException(status.HTTP_403_FORBIDDEN, "Only the owner can do this.")
    return user
