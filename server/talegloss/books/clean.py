"""Tidies text written by the model: Unicode form, stray control characters and long dashes.

The books bundled with the app are checked strictly instead (validate_books). Text we have paid for
is repaired, because throwing a chapter away over a dash wastes the money it cost.
"""

import re
import unicodedata

from pydantic import BaseModel

_DASH = "\u2012-\u2015"
_CONTROL = re.compile("[\x00-\x08\x0b\x0c\x0e-\x1f\x7f-\x9f\ud800-\udfff\ufffd]")
_RANGE = re.compile(rf"(?<=\d)\s*[{_DASH}]\s*(?=\d)")
_CJK = "\u3040-\u30ff\u3400-\u9fff\uac00-\ud7af"
_PAUSE_CJK = re.compile(rf"(?<=[{_CJK}])[{_DASH}]+|[{_DASH}]+(?=[{_CJK}])")
_SPOKEN = re.compile(rf"^\s*[{_DASH}]\s*(?=\S)")
_ENDS = ".!?…,;:"


def plain(text: str) -> str:
    """NFC text without control characters or long dashes."""
    text = _CONTROL.sub("", unicodedata.normalize("NFC", text))
    if not re.search(f"[{_DASH}]", text):
        return text
    text = _PAUSE_CJK.sub("…", _RANGE.sub("-", text))
    text = re.sub(rf"^\s*[{_DASH}]+\s*", "", text)
    text = re.sub(rf"\s*[{_DASH}]+\s*$", "…", text)
    text = re.sub(rf"\s*[{_DASH}]+\s*(?=[{re.escape(_ENDS)}])", "", text)
    text = re.sub(rf"(?<=[{re.escape(_ENDS)}])\s*[{_DASH}]+\s*", " ", text)
    text = re.sub(rf"(?<=[¿¡(«“„])\s*[{_DASH}]+\s*", "", text)
    return re.sub(rf"\s*[{_DASH}]+\s*", ", ", text).strip()


def paragraph(text: str) -> str:
    """Like `plain`, but a line that opens with a dash is speech and gets quotation marks:
    “Hola”, dice Lupita. “¿Vienes?”"""
    text = _CONTROL.sub("", unicodedata.normalize("NFC", text))
    if not _SPOKEN.match(text):
        return plain(text)
    text = _RANGE.sub("-", text)
    parts = [p.strip() for p in re.split(f"[{_DASH}]+", _SPOKEN.sub("", text, count=1))]
    out: list[str] = []
    for i, part in enumerate(parts):
        # Punctuation after a closing dash belongs to the words before it.
        lead = re.match(rf"[{re.escape(_ENDS)}]+", part)
        if lead and out:
            out[-1] += lead.group()
            part = part[lead.end() :].strip()
        if not part:
            continue
        if i % 2 == 0:
            tag_follows = i + 1 < len(parts) and bool(parts[i + 1])
            comma = "," if tag_follows and part[-1] not in _ENDS else ""
            out.append(f"“{part}”{comma}")
        else:
            out.append(part)
    return " ".join(out)


def _walk(value):
    if isinstance(value, str):
        return plain(value)
    if isinstance(value, list):
        return [_walk(v) for v in value]
    if isinstance(value, dict):
        return {k: _walk(v) for k, v in value.items()}
    return value


def model[T: BaseModel](value: T, paragraphs: str | None = None) -> T:
    """A copy with every string tidied. The field named `paragraphs` holds story paragraphs."""
    data = value.model_dump()
    story = data.pop(paragraphs) if paragraphs else None
    data = _walk(data)
    if paragraphs:
        data[paragraphs] = [p for p in (paragraph(t) for t in story) if p]
    return type(value).model_validate(data)
