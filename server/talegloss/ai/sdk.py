"""The Anthropic client as the service uses it: an answer that breaks the schema is still an answer.

The SDK checks an answer against the schema inside the request and raises when it doesn't fit,
which throws away the message, and with it the tokens that were billed. Here the message always
comes back; `parsed_output` is None when the text could not be read, and `problem` says why.
"""

from typing import Any

import anthropic
from pydantic import BaseModel, ValidationError


class Answer:
    """A finished message plus what its text parsed into."""

    def __init__(self, message: Any, output_model: type[BaseModel]) -> None:
        self._message = message
        self.parsed_output: BaseModel | None = None
        self.problem = "no text"
        for block in message.content:
            if block.type != "text" or not block.text.strip():
                continue
            try:
                self.parsed_output = output_model.model_validate_json(block.text)
                self.problem = ""
                break
            except ValidationError as e:
                first = e.errors(include_url=False, include_input=False)[0]
                where = ".".join(str(p) for p in first["loc"])
                self.problem = f"{where}: {first['msg']}".strip(": ")[:300]

    def __getattr__(self, name: str) -> Any:
        return getattr(self._message, name)


def _with_format(kwargs: dict[str, Any]) -> tuple[dict[str, Any], type[BaseModel]]:
    kwargs = dict(kwargs)
    model = kwargs.pop("output_format")
    schema = anthropic.transform_schema(model)
    kwargs["output_config"] = {
        **kwargs.get("output_config", {}),
        "format": {"type": "json_schema", "schema": schema},
    }
    return kwargs, model


class _AnswerStream:
    def __init__(self, manager: Any, output_model: type[BaseModel]) -> None:
        self._manager = manager
        self._model = output_model

    async def __aenter__(self) -> "_AnswerStream":
        self._stream = await self._manager.__aenter__()
        return self

    async def __aexit__(self, *exc: Any) -> Any:
        return await self._manager.__aexit__(*exc)

    async def get_final_message(self) -> Answer:
        return Answer(await self._stream.get_final_message(), self._model)


class _Messages:
    def __init__(self, api: Any) -> None:
        self._api = api

    async def parse(self, **kwargs: Any) -> Answer:
        kwargs, model = _with_format(kwargs)
        return Answer(await self._api.create(**kwargs), model)

    def stream(self, **kwargs: Any) -> Any:
        if "output_format" not in kwargs:
            return self._api.stream(**kwargs)
        kwargs, model = _with_format(kwargs)
        return _AnswerStream(self._api.stream(**kwargs), model)


class AnswerClient:
    def __init__(self, client: anthropic.AsyncAnthropic) -> None:
        self.messages = _Messages(client.messages)
        self.beta = _Beta(client)


class _Beta:
    def __init__(self, client: anthropic.AsyncAnthropic) -> None:
        self.messages = _Messages(client.beta.messages)
