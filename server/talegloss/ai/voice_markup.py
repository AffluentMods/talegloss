"""The markup the voice tutor writes, and a parser that turns its streamed reply into speech.

The tutor marks which words are in the language being learned and may add controls:

    <t>...</t>                      target-language words, spoken by the target voice
    <en>...</en>                    the English translation of the <t> line before it (shown)
    <t pace="slow|slower|words|syllables">...</t>
    <speed value="normal|slow|slower"/>
    <corrections value="every|important|on_request|none"/>
    <save term="..." meaning="..."/>
    <exercise>...</exercise>        a private note of the current exercise (never spoken)
    <wait/>                         the learner asked for time

Everything outside <t> is in the learner's own language (English): the app shows it as text and
speaks only the target language. The parser cuts the reply into segments as soon as each is
complete, so speech starts while the rest is still written.
"""

from __future__ import annotations

import re
from dataclasses import dataclass, field

from talegloss.books.segment import _ends_with_abbreviation

PACES = {"slow", "slower", "words", "syllables"}
SPEEDS = ("normal", "slow", "slower")
CORRECTION_MODES = {"every", "important", "on_request", "none"}

# Attribute values may be in double or single quotes.
_TAG = re.compile(
    r"""<\s*(/?)\s*([a-zA-Z]+)((?:\s+[a-zA-Z_]+\s*=\s*(?:"[^"]*"|'[^']*'))*)\s*(/?)\s*>"""
)
_ATTR = re.compile(r"""([a-zA-Z_]+)\s*=\s*(?:"([^"]*)"|'([^']*)')""")
_SENTENCE_END = re.compile(r"[.!?…。！？]+[\"'”»)\]]*(?=\s)|[。！？]")
# Scripts that are never English: a line only in them goes to the target voice even untagged.
_NON_LATIN = re.compile(r"[Ѐ-ӿ぀-ヿ㐀-鿿가-힯豈-﫿]")
# A note that mentions a target word in English ("を marks the object") stays a note.
_ENGLISH_WORD = re.compile(r"[A-Za-z]{2,}")
_SPEAKABLE = re.compile(r"\w", re.UNICODE)
_ENGLISH_ABBREVIATION = re.compile(r"\b(?:mr|mrs|ms|dr|vs|e\.g|i\.e)\.$", re.I)
_MAX_TAG = 300  # a '<' with no '>' this far after it is just a character


@dataclass
class Say:
    """One piece of the reply: `lang` is "target" (spoken), "native" (English, shown) or
    "translation" (English for the target line before it, shown under it); `pace` is None or one
    of PACES."""

    text: str
    lang: str
    pace: str | None = None

    def as_dict(self) -> dict:
        return {"text": self.text, "lang": self.lang, "pace": self.pace}


@dataclass
class Control:
    """Something for the app to do: change speed or corrections, save a card, or wait."""

    kind: str  # speed | corrections | save | wait | exercise
    value: str = ""
    extra: dict = field(default_factory=dict)

    def as_dict(self) -> dict:
        return {"kind": self.kind, "value": self.value, **self.extra}


Event = Say | Control


class MarkupStream:
    """Feeds on streamed text; returns speech segments and controls as they complete."""

    def __init__(self, language: str = "") -> None:
        self._language = language
        self._buf = ""
        self._mode = "native"  # native | target | translation | exercise
        self._pace: str | None = None
        self._piece = ""  # text of the current segment
        self._exercise = ""
        self.plain: list[str] = []  # the reply as shown on screen, tags removed
        self.marked: list[str] = []  # the reply as written, for the conversation history
        self.says: list[Say] = []

    # -- public -------------------------------------------------------------------------------

    def feed(self, text: str) -> list[Event]:
        self.marked.append(text)
        self._buf += text
        return self._drain(final=False)

    def finish(self) -> list[Event]:
        out = self._drain(final=True)
        if self._mode == "exercise":
            out += self._end_exercise()
        out += self._flush()
        self._mode, self._pace = "native", None
        return out

    @property
    def plain_text(self) -> str:
        return re.sub(r"[ \t]+", " ", "".join(self.plain)).strip()

    @property
    def marked_text(self) -> str:
        return "".join(self.marked).strip()

    # -- parsing ------------------------------------------------------------------------------

    def _drain(self, final: bool) -> list[Event]:
        out: list[Event] = []
        while self._buf:
            lt = self._buf.find("<")
            if lt == -1:
                out += self._text(self._buf)
                self._buf = ""
                break
            if lt > 0:
                out += self._text(self._buf[:lt])
                self._buf = self._buf[lt:]
            gt = self._buf.find(">")
            nxt = self._buf.find("<", 1)
            if nxt != -1 and (gt == -1 or nxt < gt):
                out += self._text(self._buf[:nxt])  # a stray "<" before a real tag: "3 < 5 <t>"
                self._buf = self._buf[nxt:]
                continue
            if gt == -1:
                if final or len(self._buf) > _MAX_TAG:
                    out += self._text(self._buf)
                    self._buf = ""
                break  # wait for the rest of the tag
            raw = self._buf[: gt + 1]
            self._buf = self._buf[gt + 1 :]
            m = _TAG.fullmatch(raw)
            if m is None:
                out += self._text(raw)  # a stray "<", e.g. "x < y"
                continue
            closing, name, attrs, selfclosing = (
                m.group(1) == "/",
                m.group(2).lower(),
                m.group(3),
                m.group(4),
            )
            attr = {k: dq or sq for k, dq, sq in _ATTR.findall(attrs)}
            out += self._tag(name, attr, closing, bool(selfclosing))
        return out

    def _tag(self, name: str, attrs: dict, closing: bool, selfclosing: bool) -> list[Event]:
        out: list[Event] = []
        if name == "t":
            if closing:
                if self._mode == "target":
                    out += self._flush()
                    self._mode, self._pace = "native", None
            elif self._mode != "exercise":
                out += self._flush()
                pace = attrs.get("pace", "").strip().lower()
                self._mode, self._pace = "target", (pace if pace in PACES else None)
                if selfclosing:
                    self._mode, self._pace = "native", None
        elif name == "en":
            if closing:
                if self._mode == "translation":
                    out += self._flush()
                    self._mode = "native"
            elif self._mode != "exercise" and not selfclosing:
                out += self._flush()
                self._mode, self._pace = "translation", None
        elif name == "exercise":
            if closing:
                if self._mode == "exercise":
                    out += self._end_exercise()
            elif not selfclosing:
                out += self._flush()
                self._mode, self._exercise = "exercise", ""
        elif name == "speed" and not closing:
            value = attrs.get("value", "").strip().lower()
            if value in SPEEDS:
                out.append(Control("speed", value))
        elif name == "corrections" and not closing:
            value = attrs.get("value", "").strip().lower()
            if value in CORRECTION_MODES:
                out.append(Control("corrections", value))
        elif name == "save" and not closing:
            term = attrs.get("term", "").strip()
            if term:
                out.append(Control("save", term, {"meaning": attrs.get("meaning", "").strip()}))
        elif name == "wait" and not closing:
            out.append(Control("wait"))
        # Unknown tags are dropped: they would only be read out as noise.
        return out

    def _end_exercise(self) -> list[Event]:
        self._mode = "native"
        note = " ".join(self._exercise.split())[:300]
        self._exercise = ""
        return [Control("exercise", note)] if note else []

    def _text(self, text: str) -> list[Event]:
        if not text:
            return []
        if self._mode == "exercise":
            self._exercise += text
            return []
        if self._mode == "translation":
            self._piece += text  # shown with its line, not part of the reply's plain text
            return []
        self.plain.append(text)
        self._piece += text
        # Speak whole sentences as they complete. A paced phrase is spoken in one piece.
        if self._pace is not None:
            return []
        out: list[Event] = []
        start = 0
        while True:
            m = _SENTENCE_END.search(self._piece, start)
            if m is None:
                break
            if self._abbreviated(self._piece[: m.end()]):
                start = m.end()  # "Sr. García" is one sentence
                continue
            start = 0
            sentence, self._piece = self._piece[: m.end()], self._piece[m.end() :]
            out += self._emit(sentence)
        return out

    def _abbreviated(self, text: str) -> bool:
        if self._mode == "target":
            return _ends_with_abbreviation(text, self._language)
        return _ENGLISH_ABBREVIATION.search(text) is not None

    def _flush(self) -> list[Event]:
        piece, self._piece = self._piece, ""
        return self._emit(piece)

    def _emit(self, text: str) -> list[Event]:
        text = " ".join(text.split())
        if not _SPEAKABLE.search(text):
            return []
        lang = self._mode if self._mode in ("native", "target", "translation") else "native"
        if lang == "native" and _NON_LATIN.search(text) and not _ENGLISH_WORD.search(text):
            lang = "target"  # an untagged line of Japanese, Russian, ... is the target language
        say = Say(text, lang, self._pace if lang == "target" else None)
        self.says.append(say)
        return [say]


def to_markup(says: list[Say | dict]) -> str:
    """Writes segments back as markup (for repeats stored in the conversation history)."""
    parts = []
    for s in says:
        d = s.as_dict() if isinstance(s, Say) else s
        if d["lang"] == "target":
            pace = f' pace="{d["pace"]}"' if d.get("pace") else ""
            parts.append(f"<t{pace}>{d['text']}</t>")
        elif d["lang"] == "translation":
            parts.append(f"<en>{d['text']}</en>")
        else:
            parts.append(d["text"])
    return " ".join(parts)


def strip_markup(text: str) -> str:
    """The text without any markup, for display."""
    text = re.sub(r"<\s*exercise\s*>.*?<\s*/\s*exercise\s*>", "", text, flags=re.S | re.I)
    text = re.sub(r"<\s*en\s*>.*?<\s*/\s*en\s*>", "", text, flags=re.S | re.I)
    text = _TAG.sub("", text)
    return re.sub(r"[ \t]+", " ", text).strip()
