"""The one place that calls Claude.

Every request asks for a role (not a model), returns a validated Pydantic object, and is
recorded in ai_usage with its token counts and cost, whether it succeeded or not.
"""

import asyncio
import logging
import uuid
from collections.abc import AsyncIterator, Awaitable, Callable
from contextlib import aclosing
from dataclasses import replace
from decimal import Decimal
from typing import Any, TypeVar

import anthropic
import anyio
from pydantic import BaseModel, ValidationError
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from talegloss import budget
from talegloss.ai.models import ModelRegistry, ModelRole, UnknownModelPrice, Usage
from talegloss.ai.sdk import AnswerClient
from talegloss.config import Settings
from talegloss.db.models import AiUsage

log = logging.getLogger(__name__)

T = TypeVar("T", bound=BaseModel)

# Models that accept the server-side refusal fallback. Haiku has none.
FALLBACK_BETA = "server-side-fallback-2026-07-01"
FALLBACK_MODELS = frozenset({"claude-opus-5-5", "claude-sonnet-5-5", "claude-fable-5-2"})
MAX_ATTEMPTS = 2
# The most an answer cut short may ask for on its second try, without streaming.
MAX_RETRY_TOKENS = 16_000
UNAVAILABLE = "The AI service isn't answering right now. Try again shortly."
NOT_CONFIGURED = "AI isn't set up on this server yet."
# How each model turns thinking off; models not listed can't, and run at low effort instead.
_THINKING_OFF: dict[str, dict] = {
    "claude-sonnet-5-5": {"type": "between_tools"},
    "claude-haiku-5-5": {"type": "disabled"},
}


def _quick(model: str) -> dict[str, Any]:
    """Request settings for a fast answer: low effort, and no thinking where the model allows."""
    out: dict[str, Any] = {"output_config": {"effort": "low"}}
    if model in _THINKING_OFF:
        out["thinking"] = _THINKING_OFF[model]
    return out


# A busy or briefly broken service answers these without charging for them, so they are worth another
# try. A timeout is not in the list: that answer may have been written, and billed.
TRANSIENT_WAITS = (1.0, 4.0)
MAX_WAIT = 20.0


def _wait_before_retry(e: Exception, tries: int) -> float | None:
    """Seconds to wait before trying again after `e`, or None when trying again won't help."""
    if tries >= len(TRANSIENT_WAITS) or isinstance(e, anthropic.APITimeoutError):
        return None
    if isinstance(e, anthropic.APIStatusError):
        if e.status_code != 429 and e.status_code < 500:
            return None
        try:
            asked = float(e.response.headers.get("retry-after", ""))
        except ValueError:
            asked = 0.0
        # Asked to wait longer than a person would: say so instead.
        return max(asked, TRANSIENT_WAITS[tries]) if asked <= MAX_WAIT else None
    return TRANSIENT_WAITS[tries] if isinstance(e, anthropic.APIConnectionError) else None


class ClaudeError(RuntimeError):
    """Base for errors the API turns into a user-facing message."""


class ClaudeNotConfigured(ClaudeError):
    pass


class ClaudeRefused(ClaudeError):
    def __init__(self, category: str | None) -> None:
        super().__init__("The AI declined this request. Try wording it differently.")
        self.category = category


class ClaudeOutputInvalid(ClaudeError):
    pass


class ClaudeUnavailable(ClaudeError):
    pass


def _usage(resp: Any) -> Usage:
    u = getattr(resp, "usage", None)
    if u is None:
        return Usage()
    return Usage(
        input_tokens=getattr(u, "input_tokens", 0) or 0,
        output_tokens=getattr(u, "output_tokens", 0) or 0,
        cache_read_input_tokens=getattr(u, "cache_read_input_tokens", 0) or 0,
        cache_creation_input_tokens=getattr(u, "cache_creation_input_tokens", 0) or 0,
    )


class ClaudeService:
    def __init__(
        self,
        settings: Settings,
        registry: ModelRegistry,
        sessionmaker: async_sessionmaker[AsyncSession],
        client: Any | None = None,
    ) -> None:
        self._registry = registry
        budget.set_server_budget(settings.server_budget_usd)
        self._sessionmaker = sessionmaker
        if client is not None:
            self._client = client
        elif settings.anthropic_api_key is not None:
            self._client = AnswerClient(
                anthropic.AsyncAnthropic(
                    api_key=settings.anthropic_api_key.get_secret_value(), max_retries=0
                )
            )
        else:
            self._client = None

    @property
    def configured(self) -> bool:
        return self._client is not None

    async def structured(
        self,
        *,
        role: ModelRole,
        purpose: str,
        system: str,
        messages: list[dict[str, Any]],
        output_model: type[T],
        user_id: uuid.UUID | None = None,
        max_tokens: int = 8000,
        effort: str | None = None,
        stream: bool = False,
        quick: bool = False,
        before_retry: Callable[[], Awaitable[None]] | None = None,
    ) -> T:
        """`stream` is for long answers: the SDK refuses a large `max_tokens` without it, because
        a single request that long could outlive the HTTP timeout. `quick` is for answers someone
        is waiting on: no thinking where the model allows it, and low effort."""
        if self._client is None:
            raise ClaudeNotConfigured(NOT_CONFIGURED)

        model = self._registry.model_for(role)
        kwargs: dict[str, Any] = {
            "model": model,
            "max_tokens": max_tokens,
            # Stable system prompt first so it can be cached across requests.
            "system": [{"type": "text", "text": system, "cache_control": {"type": "ephemeral"}}],
            "messages": messages,
            "output_format": output_model,
        }
        if effort:
            kwargs["output_config"] = {"effort": effort}
        if quick:
            kwargs.update(_quick(model))

        with budget.reserve(user_id, self._most(model, system, messages, max_tokens)):
            return await self._ask(role, purpose, model, kwargs, user_id, stream, before_retry)

    @staticmethod
    def _most(model: str, system: str, messages: list[dict[str, Any]], max_tokens: int) -> Decimal:
        """Roughly the most a request can cost, held until its real cost is known."""
        prompt = (len(system) + sum(len(str(m["content"])) for m in messages)) // 3
        try:
            return ModelRegistry.cost_usd(model, Usage(prompt, max_tokens))
        except UnknownModelPrice:
            return Decimal(0)

    async def _ask(
        self,
        role: ModelRole,
        purpose: str,
        model: str,
        kwargs: dict[str, Any],
        user_id: uuid.UUID | None,
        stream: bool,
        before_retry: Callable[[], Awaitable[None]] | None,
    ) -> Any:
        last_problem = ""
        attempt = 1
        transient = 0
        while attempt <= MAX_ATTEMPTS:
            if attempt > 1 and before_retry is not None:
                await before_retry()
            try:
                if model in FALLBACK_MODELS:
                    api = self._client.beta.messages
                    extra: dict[str, Any] = {"betas": [FALLBACK_BETA], "fallbacks": "default"}
                else:
                    api = self._client.messages
                    extra = {}
                if stream:
                    async with api.stream(**kwargs, **extra) as s:
                        resp = await s.get_final_message()
                else:
                    resp = await api.parse(**kwargs, **extra)
            except (ValidationError, ValueError) as e:
                # The SDK could not parse the model's output into the schema.
                last_problem = f"unparseable output ({type(e).__name__})"
                attempt += 1
                await self._record(user_id, purpose, role, model, None, "invalid", last_problem)
                continue
            except anthropic.APIError as e:
                wait = _wait_before_retry(e, transient)
                if wait is not None:
                    transient += 1
                    await asyncio.sleep(wait)
                    continue
                await self._record(user_id, purpose, role, model, None, "error", type(e).__name__)
                raise ClaudeUnavailable(UNAVAILABLE) from e

            served_by = getattr(resp, "model", None) or model
            if resp.stop_reason == "refusal":
                details = getattr(resp, "stop_details", None)
                category = getattr(details, "category", None)
                await self._record(
                    user_id, purpose, role, served_by, resp, "refused", category or ""
                )
                raise ClaudeRefused(category)

            parsed = getattr(resp, "parsed_output", None)
            if resp.stop_reason == "max_tokens" or parsed is None:
                why = getattr(resp, "problem", "")
                last_problem = f"stop_reason={resp.stop_reason}, attempt {attempt} {why}".strip()
                if resp.stop_reason == "max_tokens" and not stream:
                    # The same limit would cut the answer off at the same place.
                    cap = kwargs["max_tokens"]
                    kwargs["max_tokens"] = max(cap, min(cap * 2, MAX_RETRY_TOKENS))
                attempt += 1
                await self._record(user_id, purpose, role, served_by, resp, "invalid", last_problem)
                continue

            await self._record(user_id, purpose, role, served_by, resp, "ok", "")
            return parsed

        log.warning("no valid answer for %s: %s", purpose, last_problem)
        raise ClaudeOutputInvalid("The AI's answer didn't come out right. Try again.")

    async def stream_text(
        self,
        *,
        role: ModelRole,
        purpose: str,
        system: str,
        messages: list[dict[str, Any]],
        user_id: uuid.UUID | None = None,
        max_tokens: int = 1000,
        quick: bool = False,
    ) -> AsyncIterator[str]:
        """Plain text, yielded as it is generated (for replies spoken aloud while they arrive).

        `quick` is for live conversation: no thinking where the model allows turning it off, and
        low effort. It brought the first words of a tutor reply from 3 to 5 seconds to 0.6.
        """
        if self._client is None:
            raise ClaudeNotConfigured(NOT_CONFIGURED)
        model = self._registry.model_for(role)
        kwargs: dict[str, Any] = {
            "model": model,
            "max_tokens": max_tokens,
            "system": [{"type": "text", "text": system, "cache_control": {"type": "ephemeral"}}],
            "messages": messages,
        }
        if quick:
            kwargs.update(_quick(model))
        with budget.reserve(user_id, self._most(model, system, messages, max_tokens)):
            # Closed here, not whenever it is collected: that is when the cost is recorded.
            async with aclosing(self._stream(role, purpose, model, kwargs, user_id)) as pieces:
                async for text in pieces:
                    yield text

    async def _stream(
        self,
        role: ModelRole,
        purpose: str,
        model: str,
        kwargs: dict[str, Any],
        user_id: uuid.UUID | None,
    ) -> AsyncIterator[str]:
        final = None
        stream = None
        written = 0
        completed = False
        spoken = False
        transient = 0
        try:
            while not completed:
                try:
                    async with self._client.messages.stream(**kwargs) as stream:
                        async for text in stream.text_stream:
                            spoken = True
                            written += len(text)
                            yield text
                        final = await stream.get_final_message()
                    completed = True
                except anthropic.APIError as e:
                    # Once the learner has heard part of a reply, starting over would repeat it.
                    wait = None if spoken else _wait_before_retry(e, transient)
                    if wait is None:
                        raise
                    transient += 1
                    await asyncio.sleep(wait)
        except anthropic.APIError as e:
            await self._record(user_id, purpose, role, model, None, "error", type(e).__name__)
            raise ClaudeUnavailable(UNAVAILABLE) from e
        finally:
            if not completed and final is None:
                # The listener cut the reply off (barge-in) or the task was cancelled. Tokens were
                # still generated, so record what the stream reported up to that point.
                try:
                    partial = stream.current_message_snapshot if stream else None
                except AssertionError:  # nothing had arrived yet
                    partial = None
                if partial is not None:
                    # The final count never arrived, so go by the length of what did.
                    await self._record(
                        user_id, purpose, role, model, partial, "interrupted", "", written // 3
                    )
        served_by = getattr(final, "model", None) or model
        if getattr(final, "stop_reason", None) == "refusal":
            details = getattr(final, "stop_details", None)
            category = getattr(details, "category", None)
            await self._record(user_id, purpose, role, served_by, final, "refused", category or "")
            raise ClaudeRefused(category)
        await self._record(user_id, purpose, role, served_by, final, "ok", "")

    async def _record(
        self,
        user_id: uuid.UUID | None,
        purpose: str,
        role: ModelRole,
        model: str,
        resp: Any,
        outcome: str,
        detail: str,
        least_output: int = 0,
    ) -> None:
        usage = _usage(resp)
        if usage.output_tokens < least_output:
            usage = replace(usage, output_tokens=least_output)
        try:
            cost = ModelRegistry.cost_usd(model, usage)
        except UnknownModelPrice:
            log.warning("no price for model %s; usage recorded at zero cost", model)
            cost = Decimal(0)
            detail = (detail + f" [no price for {model}]").strip()
        try:
            # Shielded: money was spent even when the person who asked has gone.
            with anyio.CancelScope(shield=True):
                async with self._sessionmaker() as session:
                    session.add(
                        AiUsage(
                            user_id=user_id,
                            purpose=purpose,
                            role=role.value,
                            model=model,
                            input_tokens=usage.input_tokens,
                            output_tokens=usage.output_tokens,
                            cache_read_input_tokens=usage.cache_read_input_tokens,
                            cache_creation_input_tokens=usage.cache_creation_input_tokens,
                            cost_usd=cost,
                            outcome=outcome,
                            detail=detail,
                            stop_reason=str(getattr(resp, "stop_reason", None) or "")[:32],
                        )
                    )
                    await session.commit()
        except Exception:
            # Usage logging must never turn a good answer into an error.
            log.exception("failed to record AI usage")
