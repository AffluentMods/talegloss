"""Limits on the size of a request's body, enforced before the body is read.

Without this, a form upload is written to disk in full before the route can look at who sent it.
Only signed-in people and the GPU worker may send the large ones; everyone else gets the small
default everywhere.
"""

import hmac
import json
from typing import Any

from starlette.types import ASGIApp, Message, Receive, Scope, Send

MB = 1024 * 1024
DEFAULT_LIMIT = 1 * MB
FORM_EXTRA = MB // 4  # the parts of an upload around the file itself

# Path prefix, limit, and who may use it.
_LARGE = (
    ("/api/books/import", 80 * MB + FORM_EXTRA, "user"),
    ("/api/speech/assess", 5 * MB + FORM_EXTRA, "user"),
    ("/api/notebook", 16 * MB, "user"),  # handwriting is much larger than its text
    ("/api/worker/", 100 * MB, "worker"),
)


class _TooLarge(Exception):
    pass


class BodyLimits:
    def __init__(self, app: ASGIApp, state: Any) -> None:
        self.app = app
        self.state = state

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if scope["type"] != "http":
            await self.app(scope, receive, send)
            return
        headers = dict(scope["headers"])
        limit, who = DEFAULT_LIMIT, ""
        for prefix, size, allowed in _LARGE:
            if scope["path"].startswith(prefix):
                limit, who = size, allowed
                break
        signed_out = bool(who) and not self._known(headers.get(b"authorization", b""), who)
        if signed_out:
            limit = DEFAULT_LIMIT

        length = headers.get(b"content-length", b"")
        if length.isdigit() and int(length) > limit:
            await _refuse(send, signed_out, limit)
            return

        # The length can be missing or wrong, so what arrives is counted too.
        seen = 0
        started = refused = False

        async def counted() -> Message:
            nonlocal seen
            message = await receive()
            if message["type"] == "http.request":
                seen += len(message.get("body", b""))
                if seen > limit:
                    raise _TooLarge
            return message

        async def answer(message: Message) -> None:
            nonlocal started, refused
            # The framework turns an error while reading into its own answer: replace it.
            if seen > limit and not started:
                if not refused:
                    refused = True
                    await _refuse(send, signed_out, limit)
                return
            started = True
            await send(message)

        try:
            await self.app(scope, counted, answer)
        except _TooLarge:
            if not started and not refused:
                await _refuse(send, signed_out, limit)

    def _known(self, authorization: bytes, who: str) -> bool:
        scheme, _, token = authorization.partition(b" ")
        token = token.strip()
        if scheme.lower() != b"bearer" or not token:
            return False
        if who == "worker":
            return hmac.compare_digest(token, self.state.worker_token.encode())
        try:
            return self.state.tokens.user_id_from_access(token.decode("ascii")) is not None
        except UnicodeDecodeError:
            return False


async def _refuse(send: Send, signed_out: bool, limit: int) -> None:
    if signed_out:
        code, detail = 401, "Not signed in"
    else:
        code, detail = 413, f"That's too large. The most is {limit // MB} MB."
    body = json.dumps({"detail": detail}).encode()
    headers = [
        (b"content-type", b"application/json"),
        (b"content-length", str(len(body)).encode()),
    ]
    if signed_out:
        headers.append((b"www-authenticate", b"Bearer"))
    await send({"type": "http.response.start", "status": code, "headers": headers})
    await send({"type": "http.response.body", "body": body})
