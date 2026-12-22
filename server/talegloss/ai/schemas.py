"""Structured outputs Claude must return. Field descriptions are part of the prompt."""

from typing import Literal

from pydantic import BaseModel, Field, model_validator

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
    original: str = Field(description="Exact contiguous span copied verbatim from the learner text")
    corrected: str = Field(
        description="Replacement for that span, preserving the learner's intended meaning"
    )
    explanation: str
    meaning: str = Field(
        default="",
        description="Short English meaning of the corrected phrase, for the flashcard made from it",
    )
    importance: Literal["minor", "important"]

    def matches(self, source: str) -> bool:
        """Whether the correction can mark a real span of this learner turn."""
        return (
            bool(self.original.strip())
            and self.original in source
            and self.original != self.corrected
        )


class TutorReply(BaseModel):
    reply: str = Field(description="The tutor's message to the learner")
    corrections: list[Correction] = Field(
        description="Mistakes in the learner's last message, filtered by the correction mode"
    )
    new_vocabulary: list[VocabItem] = Field(
        description="Up to two new words or phrases. Copy text exactly from the reply and give its English meaning in context."
    )
    suggested_title: str = Field(description="A short title for this conversation (under 6 words)")
    learner_facts: list[str] = Field(
        default_factory=list,
        description="New things the learner said about themselves, not already known, worth remembering for later "
        "conversations (job, family, pets, plans, likes), omitting secrets and sensitive details. Use short English notes like 'works as a "
        "nurse' or 'has a dog called Toby'; empty if none",
    )


class VoiceCheck(BaseModel):
    """Feedback on one thing the learner said aloud, shown under it while the talk continues."""

    corrections: list[Correction] = Field(
        description="Mistakes in what the learner said, filtered by the correction mode. Ignore "
        "punctuation, capitalisation and spelling: this was transcribed from speech."
    )
    new_vocabulary: list[VocabItem] = Field(
        description="Words copied exactly from the tutor's reply that the learner may not know at their level; up to 2"
    )
    learner_facts: list[str] = Field(
        default_factory=list,
        description="New things the learner said about themselves, not already known, worth remembering for later "
        "conversations (job, family, pets, plans, likes), omitting secrets and sensitive details. Use short English notes like 'works as a "
        "nurse' or 'has a dog called Toby'; empty if none",
    )


class CardSuggestion(BaseModel):
    term: str = Field(
        description="The word or phrase in the target language, as it should be learned"
    )
    meaning: str = Field(description="English meaning")
    example: str = Field(description="A short example sentence in the target language")


class WritingCheck(BaseModel):
    """A teacher's marking of something the learner wrote."""

    corrected_text: str = Field(
        description="The learner's text with only the mistakes fixed, keeping their words and style"
    )
    natural_version: str = Field(
        description="How a native speaker would write the same thing naturally, at a level a "
        "little above the learner's"
    )
    corrections: list[Correction] = Field(description="Every mistake, in order of appearance")
    praise: str = Field(description="One honest, specific sentence about what they did well")
    title: str = Field(description="A short title for the entry in English (under 6 words)")
    tags: list[str] = Field(
        description="1 to 3 short lowercase English topic tags for sorting, e.g. 'travel', "
        "'family', 'past tense'"
    )
    cards: list[CardSuggestion] = Field(
        description="Up to 6 flashcards worth making from this text: corrected forms of their "
        "mistakes and useful words or phrases from the natural version"
    )
    learner_facts: list[str] = Field(
        default_factory=list,
        description="Things the text says about the learner's life worth remembering and not "
        "already known, as short English notes; empty if none",
    )


class QuizQuestion(BaseModel):
    question: str
    answer: str
    choices: list[str] = Field(
        default_factory=list,
        description="Two to four distinct answer choices including the exact answer, or empty for free response",
    )

    @model_validator(mode="after")
    def valid_choices(self) -> "QuizQuestion":
        if not self.choices:
            return self
        normalized = {choice.strip().casefold() for choice in self.choices}
        if (
            not 2 <= len(self.choices) <= 4
            or "" in normalized
            or len(normalized) != len(self.choices)
            or self.answer not in self.choices
        ):
            # One badly made question shouldn't cost the whole sheet: ask it without choices.
            self.choices = []
        return self


class SheetSection(BaseModel):
    heading: str
    points: list[str] = Field(description="Short, clear points; target-language examples inline")


class StudySheet(BaseModel):
    """Messy notes turned into something to study from."""

    title: str = Field(description="A clear title in English")
    summary: str = Field(description="Two or three sentences on what this sheet covers")
    sections: list[SheetSection] = Field(
        description="The notes reorganised into logical sections; fix any errors in them"
    )
    vocabulary: list[CardSuggestion] = Field(description="Key words and phrases, up to 15")
    questions: list[QuizQuestion] = Field(
        description="3 to 6 short questions to test yourself, with answers"
    )
    tags: list[str] = Field(description="1 to 3 short lowercase English topic tags")


class Tip(BaseModel):
    word: str
    issue: str = Field(description="What went wrong, plainly, in English")
    how_to_fix: str = Field(
        description="A concrete mouth or tongue instruction, or a comparison with an English sound"
    )


class Coaching(BaseModel):
    summary: str = Field(description="One or two encouraging, honest sentences about the attempt")
    tips: list[Tip] = Field(
        description="One tip per reported issue, most important first; at most 4"
    )
    uncertain_note: str = Field(
        description="If some sounds could not be assessed, say so plainly; empty otherwise"
    )
