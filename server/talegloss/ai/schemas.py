"""Structured outputs Claude must return. Field descriptions are part of the prompt."""

from typing import Literal

from pydantic import BaseModel, Field

Register = Literal["formal", "neutral", "casual", "slang", "vulgar", "mixed"]
Confidence = Literal["high", "medium", "low"]


class VocabItem(BaseModel):
    text: str = Field(description="The word as it appears, in the target language")
    lemma: str = Field(description="Dictionary form (infinitive for verbs, singular for nouns)")
    part_of_speech: str = Field(
        description="noun, verb, adjective, adverb, pronoun, preposition, ..."
    )
    meaning: str = Field(description="English meaning in this context")
    notes: str = Field(
        description="Grammar note when useful (tense and person, gender and plural, case); empty otherwise"
    )


class Expression(BaseModel):
    text: str = Field(description="The full multi-word expression, idiom or slang phrase")
    meaning: str = Field(description="What it means, in English")
    literal: str = Field(description="Word-for-word English rendering")
    usage: str = Field(
        description="When and how people use it, and how it sounds (friendly, rude, flirtatious, ...)"
    )
    formality: Register
    region: str = Field(
        description="Where it is used, e.g. 'Mexico-wide', 'northern Mexico', 'Spain only', 'standard German'"
    )


class Alternative(BaseModel):
    text: str
    when_to_use: str


class Example(BaseModel):
    target: str = Field(description="Example sentence in the target language")
    english: str


class TranslationResult(BaseModel):
    detected_language: str = Field(
        description="Language of the input: 'en' or the target language code"
    )
    natural_translation: str = Field(description="What a native speaker would actually say")
    literal_translation: str = Field(description="Word-for-word rendering showing the structure")
    explanation: str = Field(
        description="1-4 sentences in English on how the meaning arises and anything surprising"
    )
    formality: Register
    tone: str = Field(
        description="How it sounds (warm, blunt, teasing, polite...); empty if unremarkable"
    )
    naturalness: Literal["natural", "understandable", "unnatural", "not_applicable"] = Field(
        description="For target-language input: would a native speaker in the region say it this way? "
        "not_applicable for English input"
    )
    naturalness_note: str = Field(
        description="Why, and what a native would say instead; empty if natural"
    )
    vocabulary: list[VocabItem] = Field(
        description="Content words worth learning from the target-language side; skip articles and trivial words"
    )
    expressions: list[Expression]
    alternatives: list[Alternative] = Field(description="Other natural ways to say it; up to 3")
    examples: list[Example] = Field(description="Up to 2 short examples using the key structure")
    regional_notes: list[str] = Field(description="Only real regional differences; empty otherwise")
    confidence: Confidence


class WordExplanation(BaseModel):
    selection: str = Field(description="The selected text, exactly")
    lemma: str
    part_of_speech: str
    meaning_in_context: str = Field(description="English meaning in this sentence")
    other_meanings: list[str] = Field(description="Other common meanings, up to 3")
    grammar: str = Field(
        description="Why this form: tense, person, mood, gender, case, separable verb, etc."
    )
    gender: str = Field(description="For nouns: masculine, feminine or neuter; empty otherwise")
    plural: str = Field(description="For nouns: plural form; empty otherwise")
    expression: Expression | None = Field(
        description="If the selection is part of a larger expression, the whole expression; else null"
    )
    sentence_translation: str = Field(
        description="Natural English translation of the whole sentence"
    )
    formality: Register
    pronunciation: str = Field(
        description="Syllables with the stressed one in capitals, e.g. 'des-PIER-ta', unless the "
        "language guidance says how readings are written for this language"
    )
    examples: list[Example] = Field(description="Up to 2")
    confidence: Confidence


class QuickTranslation(BaseModel):
    translation: str = Field(description="Natural English translation of the text")
    note: str = Field(
        description="One short note only if something would confuse a learner (idiom, slang, "
        "unusual grammar); empty otherwise"
    )


class Correction(BaseModel):
    original: str
    corrected: str
    explanation: str
    importance: Literal["minor", "important"]


class TutorReply(BaseModel):
    reply: str = Field(description="The tutor's message to the learner")
    corrections: list[Correction] = Field(
        description="Mistakes in the learner's last message, filtered by the correction mode"
    )
    new_vocabulary: list[VocabItem] = Field(
        description="Words in the reply the learner may not know; up to 5"
    )
    suggested_title: str = Field(description="A short title for this conversation (under 6 words)")


class VoiceCheck(BaseModel):
    """Feedback on one thing the learner said aloud, shown under it while the talk continues."""

    corrections: list[Correction] = Field(
        description="Mistakes in what the learner said, filtered by the correction mode. Ignore "
        "punctuation, capitalisation and spelling: this was transcribed from speech."
    )
    new_vocabulary: list[VocabItem] = Field(
        description="Words in the tutor's reply the learner may not know at their level; up to 3"
    )
