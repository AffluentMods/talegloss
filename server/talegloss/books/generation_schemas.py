"""Structured outputs for AI-written books."""

from typing import Literal

from pydantic import BaseModel, Field

Level = Literal["A1", "A2", "B1", "B2", "C1"]


class Character(BaseModel):
    name: str
    role: str = Field(description="protagonist, friend, antagonist, mentor, ...")
    age: str
    appearance: str = Field(
        description="Fixed visual description used for every illustration: build, skin, hair "
        "(colour, length, style), eyes, typical clothing with colours, distinctive features"
    )
    personality: str
    speech_style: str = Field(
        description="How they talk: register, regional expressions, catchphrases, tú/usted or du/Sie"
    )
    motivation: str
    relationships: str = Field(description="How they relate to the other characters")


class Location(BaseModel):
    name: str
    description: str = Field(
        description="Visual and atmospheric description, reused for illustrations"
    )


class ChapterPlan(BaseModel):
    index: int = Field(description="0-based")
    title: str = Field(description="Chapter title in the target language")
    synopsis: str = Field(description="What happens, in English, 2-4 sentences")
    key_events: list[str]
    characters: list[str] = Field(description="Names of characters who appear")
    vocabulary_focus: list[str] = Field(
        description="5-10 target-language words or expressions this chapter teaches"
    )


class BookPlan(BaseModel):
    title: str = Field(description="Book title in the target language")
    title_english: str
    description: str = Field(description="Back-cover blurb in English, 2-3 sentences")
    genre: str
    setting: str = Field(description="Time and place, concretely (city, neighbourhood, era)")
    tone: str
    art_direction: str = Field(
        description="Illustration style for the whole book: medium, palette, line quality, mood. "
        "Storybook style for low levels."
    )
    characters: list[Character]
    locations: list[Location]
    story_arc: str = Field(description="Beginning, middle, end of the whole story, in English")
    chapters: list[ChapterPlan]
    grammar_focus: list[str] = Field(
        description="Grammar points the book practises, appropriate to the level"
    )


class Illustration(BaseModel):
    after_paragraph: int = Field(description="0-based index of the paragraph the picture follows")
    scene: str = Field(
        description="What the picture shows, concretely, in English: who, doing what, where, "
        "expression, key objects. Must depict what the paragraph says."
    )
    characters: list[str] = Field(description="Names of characters visible")


class VocabNote(BaseModel):
    term: str
    meaning: str
    note: str = Field(description="Usage or grammar note; empty if none")


class Question(BaseModel):
    question: str = Field(description="In the target language")
    answer: str = Field(description="Short answer in the target language")


class ChapterDraft(BaseModel):
    title: str = Field(description="Chapter title in the target language")
    paragraphs: list[str] = Field(
        description="The chapter text in the target language, one entry per paragraph. Dialogue lines "
        "are their own paragraphs, using the punctuation conventions of the language."
    )
    summary: str = Field(description="What happened, in English, 3-5 sentences, for continuity")
    new_facts: list[str] = Field(
        description="Facts established in this chapter that later chapters must respect "
        "(names, ages, places, objects, relationships, events), in English"
    )
    open_threads: list[str] = Field(
        description="Unresolved plot points after this chapter, in English"
    )
    illustrations: list[Illustration]
    vocabulary: list[VocabNote] = Field(description="8-15 words or expressions worth studying")
    grammar_notes: list[str] = Field(
        description="2-4 short notes on grammar used in the chapter, in English"
    )
    questions: list[Question] = Field(description="3-5 comprehension questions")


class ContinuityIssue(BaseModel):
    problem: str
    fix: str


class ContinuityReport(BaseModel):
    consistent: bool = Field(
        description="True if the chapter respects the bible and established facts"
    )
    issues: list[ContinuityIssue]
    level_appropriate: bool
    level_issues: list[str] = Field(
        description="Words or structures too hard for the level; empty if fine"
    )
    dialogue_natural: bool = Field(
        description="Does the dialogue sound like real speakers from the region?"
    )
    dialogue_issues: list[str]


class WordGloss(BaseModel):
    text: str = Field(description="The word exactly as written in the sentence")
    lemma: str
    pos: str
    meaning: str = Field(description="English meaning in this sentence")
    reading: str = Field(
        default="",
        description="How the word is read when the language guidance asks for readings; else empty",
    )


class ExpressionGloss(BaseModel):
    text: str
    meaning: str


class SentenceGloss(BaseModel):
    id: str = Field(description="The sentence id, unchanged")
    translation: str = Field(description="Natural English translation")
    words: list[WordGloss] = Field(description="Every word except proper names and punctuation")
    expressions: list[ExpressionGloss] = Field(description="Multi-word expressions in the sentence")


class GlossBatch(BaseModel):
    sentences: list[SentenceGloss]
