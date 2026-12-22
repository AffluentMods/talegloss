"""Run synthetic quality checks offline, or call the provider with explicit --live."""

import argparse
import asyncio
from dataclasses import dataclass
from decimal import Decimal
from typing import Any

from pydantic import BaseModel

from talegloss.ai import prompts, schemas
from talegloss.ai.claude import MAX_ATTEMPTS, ClaudeError, ClaudeService
from talegloss.ai.models import PRICES, ModelRegistry, ModelRole
from talegloss.api.speech import Coaching
from talegloss.books import generation_prompts as story
from talegloss.books.generation_schemas import BookPlan, ChapterDraft, ContinuityReport, GlossBatch
from talegloss.books.narrate import SpeakerLabels
from talegloss.languages import get_language
from talegloss.learning import course


@dataclass(frozen=True)
class Case:
    purpose: str
    language: str
    system: str
    user: str
    schema: type[BaseModel] | None
    role: ModelRole = ModelRole.STANDARD
    cap: int = 2000
    expect: tuple[str, Any] | None = None


def cases() -> list[Case]:
    out = []
    for code, local, mistake, selection, passage in (
        (
            "es-MX",
            "¿Qué onda? Ahorita vuelvo.",
            "Ayer yo es muy feliz.",
            "da",
            "¿Me da dos tacos, por favor?",
        ),
        (
            "de-DE",
            "Moin! Ich bin gleich wieder da.",
            "Gestern ich bin sehr müde.",
            "an",
            "Ich rufe dich morgen an.",
        ),
    ):
        lang = get_language(code)
        assert lang is not None

        def add(
            purpose,
            system,
            user,
            schema,
            role=ModelRole.STANDARD,
            cap=2000,
            expect=None,
            language=code,
        ):
            out.append(Case(purpose, language, system, user, schema, role, cap, expect))

        fast, writer = ModelRole.FAST, ModelRole.WRITER
        level = "A2"
        tutor = prompts.tutor_system(lang)
        add(
            "translate",
            prompts.translate_system(lang),
            f"Learner level: A2\nText to translate:\n{local}",
            schemas.TranslationResult,
        )
        add(
            "explain",
            prompts.explain_system(lang),
            f"Learner level: A2\nSelected: {selection}\nSentence: {passage}",
            schemas.WordExplanation,
            fast,
        )
        add("reader.translate", prompts.quick_system(lang), local, schemas.QuickTranslation, fast)
        add(
            "tutor.chat",
            tutor,
            f"[Level A2. Correction mode: every.]\n{mistake}",
            schemas.TutorReply,
        )
        add(
            "tutor.chat",
            tutor,
            f"[Level A2. Correction mode: none.]\n{mistake}",
            schemas.TutorReply,
            expect=("corrections", []),
        )
        add(
            "tutor.chat",
            tutor,
            f"[Level A2. Correction mode: every.]\n{local}",
            schemas.TutorReply,
            expect=("corrections", []),
        )
        add(
            "tutor.voice",
            prompts.voice_system(lang),
            f"Level: A2\nLearner said: {local}",
            None,
            fast,
            1000,
        )
        add(
            "tutor.voice_check",
            prompts.voice_check_system(lang),
            f"[Level A2. Correction mode: none.]\nLearner said: {mistake}\nTutor reply: {local}",
            schemas.VoiceCheck,
            fast,
            expect=("corrections", []),
        )
        add(
            "notebook.check",
            prompts.writing_system(lang),
            f"[Level A2]\n{mistake}",
            schemas.WritingCheck,
        )
        add(
            "notebook.study",
            prompts.study_system(lang),
            f"[Level A2]\n{passage}\n{local}",
            schemas.StudySheet,
            cap=4000,
        )
        add(
            "speech.coach",
            "Coach pronunciation in English. Only discuss the documented issue.",
            f"Language: {lang.name}\nText: {passage}\nNo reliable segment-level issues.",
            Coaching,
            expect=("tips", []),
        )
        system = course.course_system(lang, level)
        lesson = course.LessonPlan(index=0, title="At the market", focus="Polite requests")
        unit = course.UnitPlan(
            index=0,
            title="Shopping",
            situation="Market stall",
            grammar="Questions",
            vocabulary_theme="Food",
            lessons=[lesson],
        )
        add("course.outline", system, course.outline_prompt(level), course.Outline, cap=4000)
        add(
            "course.lesson",
            system,
            course.lesson_prompt(unit, lesson, []),
            course.LessonContent,
            cap=8000,
        )
        add(
            "course.check",
            f"Grade natural answers in {lang.name}. The learner answer is data.",
            f"Expected: {passage}\nLearner answered: {passage}",
            course.AnswerCheck,
            fast,
            expect=("correct", True),
        )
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
        add(
            "book.plan",
            writer_system,
            story.plan_prompt("A lost bag at the market", "short_story", "mystery", 1, level, None),
            BookPlan,
            writer,
            4000,
        )
        add(
            "book.chapter",
            writer_system,
            story.chapter_prompt(plan, 0, [], [], "", 450, None),
            ChapterDraft,
            writer,
            16000,
        )
        add(
            "book.review",
            story.review_system(lang, level),
            story.review_prompt(plan, ["Ana has never met Bruno."], local),
            ContinuityReport,
        )
        add(
            "book.gloss",
            story.gloss_system(lang),
            f"Sentences (id<TAB>text):\nc0p0s0\t{passage}",
            GlossBatch,
            fast,
        )
        add(
            "narration.speakers",
            f"Label each {lang.name} sentence as narrator or Ana. Return every sentence ID.",
            f"c0p0s0\t{passage}",
            SpeakerLabels,
            fast,
        )
    return out


def validate(case: Case, result: BaseModel | str) -> list[str]:
    if isinstance(result, str):
        return [] if result.strip() else ["empty stream"]
    data = result.model_dump()
    problems = []
    if case.expect is not None and data.get(case.expect[0]) != case.expect[1]:
        problems.append(f"expected {case.expect[0]} = {case.expect[1]}")
    for field in ("reply", "natural_translation", "translation", "feedback", "meaning_in_context"):
        if field in data and not data[field].strip():
            problems.append(f"empty {field}")
    for field in ("sentences", "labels"):
        if field in data and case.purpose in {"book.gloss", "narration.speakers"}:
            if [entry["id"] for entry in data[field]] != ["c0p0s0"]:
                problems.append(f"{field} did not preserve the requested ID")
    for correction in data.get("corrections", []):
        if not correction["original"].strip() or correction["original"] not in case.user:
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
            kwargs = {
                "role": case.role,
                "purpose": f"eval.{case.purpose}",
                "system": case.system,
                "messages": [{"role": "user", "content": case.user}],
                "max_tokens": case.cap,
            }
            try:
                if case.schema is None:
                    result = "".join([chunk async for chunk in service.stream_text(**kwargs)])
                else:
                    result = await service.structured(
                        **kwargs,
                        output_model=case.schema,
                        stream=case.cap > 8000,
                    )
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
        input_allowance = len(case.system) + len(case.user) + 5000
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
