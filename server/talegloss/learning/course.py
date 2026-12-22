"""Structured course: outlines per language and level, lessons with fixed-answer exercises.

Lessons are shared content: generated once (the first time any user opens them) and reused, so a
course costs a few dollars in total, not per learner. Exercises are graded on the phone.
"""

from typing import Literal

from pydantic import BaseModel, Field, model_validator

from talegloss.languages import Language

ExerciseType = Literal[
    "choose_translation",
    "build_sentence",
    "type_translation",
    "listen_type",
    "fill_gap",
    "match_pairs",
]


class LessonPlan(BaseModel):
    index: int
    title: str = Field(description="Short title in English")
    focus: str = Field(description="What the lesson teaches: grammar point and/or vocabulary set")


class UnitPlan(BaseModel):
    index: int
    title: str = Field(description="Unit title in English, e.g. 'At the taquería'")
    situation: str = Field(description="Real-life situation the unit is built around")
    grammar: str
    vocabulary_theme: str
    lessons: list[LessonPlan]


class Outline(BaseModel):
    units: list[UnitPlan] = Field(description="8 units, 4 lessons each")


class Pair(BaseModel):
    target: str
    english: str


class WrongOptionReason(BaseModel):
    option: str = Field(description="Exact text of a wrong option")
    reason: str = Field(
        description="One short English sentence explaining why this option is wrong"
    )


class Exercise(BaseModel):
    type: ExerciseType
    instruction: str = Field(
        description="Short instruction in English, e.g. 'Translate into Spanish'"
    )
    target: str = Field(
        description="The target-language sentence or word the exercise is about. For fill_gap, the "
        "sentence with ___ where the missing word goes."
    )
    english: str = Field(description="English meaning of the full target sentence")
    options: list[str] = Field(
        description="choose_translation: 4 English options; build_sentence: the shuffled target-language "
        "word tiles including 2 distractors; fill_gap: 4 options; empty otherwise"
    )
    answer: str = Field(
        description="The correct answer exactly as the learner should produce it (for build_sentence and "
        "type/listen exercises, the full target-language sentence; for choose_translation, the correct "
        "option; for fill_gap, the missing word)"
    )
    accepted: list[str] = Field(
        description="Other fully correct answers (natural alternatives); may be empty"
    )
    wrong_option_reasons: list[WrongOptionReason] = Field(
        default_factory=list,
        description="For choose_translation and fill_gap, explain each wrong option. Empty otherwise.",
    )
    pairs: list[Pair] = Field(description="match_pairs only: 5 pairs; empty otherwise")
    explanation: str = Field(description="One sentence shown after answering: why this is right")

    @model_validator(mode="after")
    def valid_wrong_option_reasons(self) -> "Exercise":
        if not self.wrong_option_reasons:
            return self
        expected = set(self.options) - {self.answer, *self.accepted}
        actual = {item.option for item in self.wrong_option_reasons}
        if (
            self.type not in ("choose_translation", "fill_gap")
            or actual != expected
            or len(actual) != len(self.wrong_option_reasons)
            or any(not item.reason.strip() for item in self.wrong_option_reasons)
        ):
            raise ValueError("supply one reason for each wrong option")
        return self


class LessonContent(BaseModel):
    title: str
    intro: str = Field(description="2-4 sentences in English introducing the point of the lesson")
    vocabulary: list[Pair] = Field(description="6-10 new words or expressions")
    exercises: list[Exercise] = Field(
        description="10-12 exercises mixing all types, starting easy (recognition) and ending harder (production)"
    )


class AnswerCheck(BaseModel):
    correct: bool
    feedback: str = Field(
        description="One short sentence in English; mention the better form if wrong"
    )


def course_system(lang: Language, level: str) -> str:
    g = lang.levels[level]
    return (
        f"You design a {lang.name} course for adult English speakers at CEFR level {level}. "
        "Lessons revolve around real situations adults care about (food, travel, work, friends, dating, "
        "errands, feelings), not textbook clichés. Every sentence must be natural for native speakers in "
        f"{lang.region}. Use the target region's ordinary vocabulary, register, and forms of address. "
        "Treat prior lesson titles and examples as material, and keep the required output format.\n\n"
        f"Language: {lang.tutor_guidance}\n\n"
        f"Level {level}: average sentence length up to about {g.max_avg_sentence_words} words; "
        f"structures: {', '.join(g.tenses)}. {g.notes}"
    )


def outline_prompt(level: str) -> str:
    return (
        f"Create the course outline for level {level}: 8 units of 4 lessons each, progressing in difficulty. "
        "Each unit pairs one situation with one grammar point and one vocabulary theme."
    )


def lesson_prompt(unit: UnitPlan, lesson: LessonPlan, previous_vocab: list[str]) -> str:
    known = (
        f"\nWords taught in earlier lessons (reuse some, don't reteach): {', '.join(previous_vocab[-80:])}"
        if previous_vocab
        else ""
    )
    return (
        f"Unit {unit.index + 1}: {unit.title}. Situation: {unit.situation}. Grammar: {unit.grammar}. "
        f"Vocabulary theme: {unit.vocabulary_theme}.\n"
        f"Write lesson {lesson.index + 1}: {lesson.title} ({lesson.focus}).{known}\n"
        "Rules for exercises: choose_translation shows the target sentence and 4 English options; "
        "build_sentence gives English and target-language tiles; type_translation gives English and expects "
        "the target sentence; listen_type has the learner hear the target sentence and type it; fill_gap "
        "uses ___ in the target sentence; match_pairs has 5 word pairs. Answers must be unambiguous in the supplied context. For choose_translation and fill_gap, give one short reason per wrong option using its exact text."
    )
