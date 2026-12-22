"""Run synthetic quality checks offline, or call the provider with explicit --live."""

import argparse
import asyncio
import re
from dataclasses import dataclass
from decimal import Decimal
from typing import Any

from pydantic import BaseModel

from talegloss.ai import requests
from talegloss.ai.claude import MAX_ATTEMPTS, ClaudeError, ClaudeService
from talegloss.ai.models import PRICES, ModelRegistry, ModelRole
from talegloss.ai.voice_markup import Control, MarkupStream, Say
from talegloss.books import generation_prompts as story
from talegloss.books.generation_schemas import BookPlan, ChapterDraft, ContinuityReport, GlossBatch
from talegloss.books.narrate import SpeakerLabels
from talegloss.languages import get_language
from talegloss.learning import course

VOICE_TAGS = {"t", "en", "speed", "corrections", "save", "exercise", "wait"}


@dataclass(frozen=True)
class Case:
    """One request, built by the same code the app's routes use, and what to expect of it."""

    language: str
    request: dict[str, Any]
    expect: tuple[str, Any] | None = None

    @property
    def purpose(self) -> str:
        return self.request["purpose"]

    @property
    def schema(self) -> type[BaseModel] | None:
        return self.request.get("output_model")

    @property
    def role(self) -> ModelRole:
        return self.request["role"]

    @property
    def cap(self) -> int:
        return self.request["max_tokens"]

    @property
    def sent(self) -> str:
        """The last message, as text."""
        return self.request["messages"][-1]["content"]


def _book_request(
    purpose: str,
    role: ModelRole,
    system: str,
    user: str,
    schema: type[BaseModel],
    cap: int,
    **settings: Any,
) -> dict[str, Any]:
    # The settings follow books/generate.py and books/narrate.py.
    return {
        "purpose": purpose,
        "role": role,
        "system": system,
        "messages": [{"role": "user", "content": user}],
        "output_model": schema,
        "max_tokens": cap,
        **settings,
    }


def cases() -> list[Case]:
    out = []
    level = "A2"
    for code, local, mistake, selection, passage, line in (
        (
            "es-MX",
            "¿Qué onda? Ahorita vuelvo.",
            "Ayer yo es muy feliz.",
            "da",
            "¿Me da dos tacos, por favor?",
            "<t>¿Con todo?</t><en>With everything?</en>",
        ),
        (
            "de-DE",
            "Moin! Ich bin gleich wieder da.",
            "Gestern ich bin sehr müde.",
            "an",
            "Ich rufe dich morgen an.",
            "<t>Mit allem?</t><en>With everything?</en>",
        ),
    ):
        lang = get_language(code)
        assert lang is not None

        def add(request, expect=None, language=code):
            out.append(Case(language, request, expect))

        def chat(said, mode, lang=lang):
            return requests.chat(
                lang,
                level=level,
                mode=mode,
                scenario="free",
                remembered="",
                history=[],
                said=said,
            )

        def voice(said, lang=lang, history=(), **session):
            note = requests.session_note(
                lang, level=level, scenario="restaurant", mode="every", speed="normal", **session
            )
            return requests.voice(lang, note=note, history=list(history), said=said)

        add(requests.translate(lang, level, local))
        add(requests.explain(lang, level, selection, passage))
        add(requests.message_translation(lang, local))
        add(chat(mistake, "every"))
        add(chat(mistake, "none"), ("corrections", []))
        add(chat(local, "every"), ("corrections", []))
        add(voice(local))
        add(
            voice(
                "What does that mean?",
                history=[
                    {"role": "user", "content": passage},
                    {"role": "assistant", "content": line},
                ],
                exercise="Ordering tacos: the vendor just asked whether they want everything",
                last_line=line.split("</t>")[0].removeprefix("<t>"),
            )
        )
        for mode, expect in (("every", None), ("none", ("corrections", []))):
            add(
                requests.voice_check(
                    lang,
                    level=level,
                    mode=mode,
                    low_confidence=False,
                    previous="",
                    said=mistake,
                    reply=local,
                    facts=[],
                ),
                expect,
            )
        add(requests.writing_check(lang, level, mistake, []))
        add(requests.study_sheet(lang, level, f"{passage}\n{local}"))
        add(
            requests.coaching(
                lang,
                level=level,
                text=passage,
                score=0.8,
                issues=[
                    {
                        "word": passage.split()[-1].strip("?.!"),
                        "expected": "r",
                        "heard": "ɹ",
                        "kind": "substituted",
                    }
                ],
                uncertain=0,
            )
        )
        lesson = course.LessonPlan(index=0, title="At the market", focus="Polite requests")
        unit = course.UnitPlan(
            index=0,
            title="Shopping",
            situation="Market stall",
            grammar="Questions",
            vocabulary_theme="Food",
            lessons=[lesson],
        )
        add({**course.outline_request(lang, level), "purpose": "course.outline"})
        add({**course.lesson_request(lang, level, unit, lesson, []), "purpose": "course.lesson"})
        exercise = course.Exercise(
            type="type_translation",
            instruction=f"Translate into {lang.name}",
            target=passage,
            english="The sentence above, in English",
            options=[],
            answer=passage,
            accepted=[],
            pairs=[],
            explanation="",
        )
        add(course.check_request(lang, exercise, passage.lower().strip(".")), ("correct", True))
        plan = BookPlan(
            title="The market",
            title_english="The market",
            description="Ana finds a lost bag.",
            genre="mystery",
            setting=lang.region,
            tone="warm",
            art_direction="storybook",
            characters=[],
            locations=[],
            story_arc="Ana finds a bag and returns it.",
            chapters=[
                {
                    "index": 0,
                    "title": "The bag",
                    "synopsis": "Ana returns a lost bag.",
                    "key_events": [],
                    "characters": [],
                    "vocabulary_focus": [],
                }
            ],
            grammar_focus=[],
        )
        writer_system = story.writer_system(lang, level)
        plan_prompt = story.plan_prompt(
            "A lost bag at the market", "short_story", "mystery", 1, level, None
        )
        fast, standard, writer = ModelRole.FAST, ModelRole.STANDARD, ModelRole.WRITER
        add(_book_request("book.plan", writer, writer_system, plan_prompt, BookPlan, 4000))
        add(
            _book_request(
                "book.chapter",
                writer,
                writer_system,
                story.chapter_prompt(plan, 0, [], [], "", 450, None),
                ChapterDraft,
                16000,
                stream=True,
            )
        )
        add(
            _book_request(
                "book.review",
                standard,
                story.review_system(lang, level),
                story.review_prompt(plan, ["Ana has never met Bruno."], local),
                ContinuityReport,
                3000,
                effort="low",
            )
        )
        add(
            _book_request(
                "book.gloss",
                fast,
                story.gloss_system(lang),
                f"Sentences (id<TAB>text):\nc0p0s0\t{passage}",
                GlossBatch,
                8000,
                effort="medium",
                stream=True,
            )
        )
        add(
            _book_request(
                "narration.speakers",
                fast,
                f"Label each {lang.name} sentence as narrator or Ana. Return every sentence ID.",
                f"c0p0s0\t{passage}",
                SpeakerLabels,
                2000,
            )
        )
    return out


def voice_problems(reply: str, language: str) -> list[str]:
    """What the app couldn't speak or show properly in a voice reply."""
    parser = MarkupStream(language)
    events = parser.feed(reply) + parser.finish()
    says = [e for e in events if isinstance(e, Say)]
    if any(isinstance(e, Control) and e.kind == "wait" for e in events):
        return ["speaks after asking to wait"] if says else []
    problems = []
    if not any(s.lang == "target" for s in says):
        problems.append("nothing to hear: no <t> line")
    if len(re.findall(r"<t\b", reply)) != len(re.findall(r"</t>", reply)):
        problems.append("a <t> is not closed")
    if len(re.findall(r"</t>\s*<en>", reply)) < len(re.findall(r"</t>", reply)):
        problems.append("a <t> line has no translation after it")
    unknown = set(re.findall(r"</?\s*(\w+)", reply)) - VOICE_TAGS
    if unknown:
        problems.append(f"unknown tags: {', '.join(sorted(unknown))}")
    if re.search(r"[*_#]|^\s*- ", parser.plain_text, re.M):
        problems.append("markdown in the reply")
    return problems


def validate(case: Case, result: BaseModel | str) -> list[str]:
    if isinstance(result, str):
        return voice_problems(result, case.language) if result.strip() else ["empty stream"]
    data = result.model_dump()
    problems = []
    if case.expect is not None and data.get(case.expect[0]) != case.expect[1]:
        problems.append(f"expected {case.expect[0]} = {case.expect[1]}")
    for field in ("reply", "natural_translation", "translation", "feedback", "meaning_in_context"):
        if field in data and not data[field].strip():
            problems.append(f"empty {field}")
    if case.purpose in {"book.gloss", "narration.speakers"}:
        for field in ("sentences", "labels"):
            if field in data and [entry["id"] for entry in data[field]] != ["c0p0s0"]:
                problems.append(f"{field} did not preserve the requested ID")
    if isinstance(result, course.LessonContent):
        lost = len(result.exercises) - len(course.cleaned(result).exercises)
        if lost:
            problems.append(f"{lost} exercises can't be answered")
    for correction in data.get("corrections", []):
        if not correction["original"].strip() or correction["original"] not in case.sent:
            problems.append("correction span absent from input")
    return problems


async def run_live(selected: list[Case]) -> int:
    from talegloss.config import get_settings
    from talegloss.db.session import make_engine, make_sessionmaker

    settings = get_settings()
    engine = make_engine(settings.database_url)
    service = ClaudeService(settings, ModelRegistry(settings), make_sessionmaker(engine))
    failures = 0
    try:
        for case in selected:
            request = {**case.request, "purpose": f"eval.{case.purpose}"}
            try:
                if case.schema is None:
                    result = "".join([chunk async for chunk in service.stream_text(**request)])
                else:
                    result = await service.structured(**request)
                problems = validate(case, result)
                print(case.language, case.purpose, problems or "PASS")
                failures += bool(problems)
            except ClaudeError as exc:
                print(case.language, case.purpose, type(exc).__name__)
                failures += 1
    finally:
        await engine.dispose()
    return int(failures > 0)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--dry-run", action="store_true")
    mode.add_argument("--live", action="store_true")
    parser.add_argument("--purpose", action="append", help="Run only this purpose; repeatable")
    args = parser.parse_args()
    selected = [case for case in cases() if not args.purpose or case.purpose in args.purpose]
    if not selected:
        parser.error("no matching cases")
    if args.live:
        return asyncio.run(run_live(selected))
    defaults = {
        ModelRole.FAST: "claude-haiku-5-5",
        ModelRole.STANDARD: "claude-sonnet-5-5",
        ModelRole.WRITER: "claude-opus-5-5",
    }
    total = Decimal(0)
    for case in selected:
        if case.schema is not None:
            case.schema.model_json_schema()
        attempts = 1 if case.schema is None else MAX_ATTEMPTS
        price = PRICES[defaults[case.role]]
        input_allowance = len(case.request["system"]) + len(case.sent) + 5000
        total += (
            (input_allowance * price.cache_write + case.cap * price.output) * attempts / 1_000_000
        )
        print(case.language, case.purpose, case.role.value, f"output cap {case.cap}")
    print(
        f"{len(selected)} cases. Estimated budget at repository default rates and configured output caps: ${total:.2f}."
    )
    print(
        "This is a planning estimate; provider fallback, actual input, and configured models can change spend."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
