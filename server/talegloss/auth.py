"""Passwords, tokens and the current-user dependency.

Access tokens: short-lived JWTs (HS256). Refresh tokens: random strings, stored only as SHA-256,
rotated on every use. Presenting an already-used refresh token revokes all of the user's
sessions, since it means the token was copied.
"""

import hashlib
import hmac
import os
import re
import secrets
import time
import uuid
from collections import defaultdict, deque
from dataclasses import dataclass
from datetime import UTC, datetime, timedelta
from pathlib import Path

import jwt
from argon2 import PasswordHasher
from argon2.exceptions import InvalidHashError, VerificationError
from fastapi import Depends, HTTPException, Request, status
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from sqlalchemy import select, update
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.config import Settings
from talegloss.db.models import RefreshToken, User

ACCESS_TTL = timedelta(minutes=15)
REFRESH_TTL = timedelta(days=60)
ALGORITHM = "HS256"

_hasher = PasswordHasher()


def hash_password(password: str) -> str:
    return _hasher.hash(password)


def verify_password(password_hash: str, password: str) -> bool:
    try:
        return _hasher.verify(password_hash, password)
    except (VerificationError, InvalidHashError):
        return False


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


class TokenService:
    def __init__(self, secret: str) -> None:
        self._secret = secret

    def access_token(self, user_id: uuid.UUID) -> str:
        now = datetime.now(UTC)
        claims = {"sub": str(user_id), "typ": "access", "iat": now, "exp": now + ACCESS_TTL}
        return jwt.encode(claims, self._secret, algorithm=ALGORITHM)

    def user_id_from_access(self, token: str) -> uuid.UUID | None:
        try:
            claims = jwt.decode(token, self._secret, algorithms=[ALGORITHM])
        except jwt.PyJWTError:
            return None
        if claims.get("typ") != "access":
            return None
        try:
            return uuid.UUID(claims["sub"])
        except (KeyError, ValueError):
            return None

    async def issue(self, session: AsyncSession, user_id: uuid.UUID, device_name: str) -> TokenPair:
        raw = secrets.token_urlsafe(32)
        session.add(
            RefreshToken(
                user_id=user_id,
                token_hash=hash_token(raw),
                device_name=device_name[:100],
                expires_at=datetime.now(UTC) + REFRESH_TTL,
            )
        )
        await session.flush()
        return TokenPair(self.access_token(user_id), raw, int(ACCESS_TTL.total_seconds()))

    async def rotate(self, session: AsyncSession, raw: str) -> TokenPair | None:
        row = await session.scalar(
            select(RefreshToken).where(RefreshToken.token_hash == hash_token(raw))
        )
        if row is None:
            return None
        now = datetime.now(UTC)
        if row.revoked_at is not None:
            await self.revoke_all(session, row.user_id)
            return None
        if _as_utc(row.expires_at) <= now:
            return None
        row.revoked_at = now
        return await self.issue(session, row.user_id, row.device_name)

    async def revoke(self, session: AsyncSession, raw: str) -> None:
        await session.execute(
            update(RefreshToken)
            .where(RefreshToken.token_hash == hash_token(raw), RefreshToken.revoked_at.is_(None))
            .values(revoked_at=datetime.now(UTC))
        )

    async def revoke_all(self, session: AsyncSession, user_id: uuid.UUID) -> None:
        await session.execute(
            update(RefreshToken)
            .where(RefreshToken.user_id == user_id, RefreshToken.revoked_at.is_(None))
            .values(revoked_at=datetime.now(UTC))
        )


class LoginLimiter:
    """Counts failed sign-ins per client address in a sliding window."""

    def __init__(self, max_failures: int = 10, window_seconds: float = 900.0) -> None:
        self.max_failures = max_failures
        self.window = window_seconds
        self._failures: dict[str, deque[float]] = defaultdict(deque)

    def _prune(self, key: str, now: float) -> deque[float]:
        q = self._failures[key]
        while q and now - q[0] > self.window:
            q.popleft()
        return q

    def blocked(self, key: str) -> bool:
        return len(self._prune(key, time.monotonic())) >= self.max_failures

    def failed(self, key: str) -> None:
        now = time.monotonic()
        self._prune(key, now).append(now)

    def succeeded(self, key: str) -> None:
        self._failures.pop(key, None)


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
