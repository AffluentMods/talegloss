"""What is sent to the AI for each task: which model, the prompts, the limits.

The routes and the evals both build their requests here, so the evals test exactly what learners
get. (Course requests live with the course, in learning/course.py.)

`quick` is for answers someone is waiting on. It turns thinking off where the model allows it;
otherwise thinking counts toward `max_tokens` and can use up a small limit before the answer
starts.
"""

from typing import Any

from talegloss.ai.models import ModelRole
from talegloss.ai.prompts import (
    SCENARIOS,
    explain_system,
    quick_system,
    study_system,
    translate_system,
    tutor_system,
    voice_check_system,
    voice_system,
    writing_system,
)
from talegloss.ai.schemas import (
    Coaching,
    QuickTranslation,
    StudySheet,
    TranslationResult,
    TutorReply,
    VoiceCheck,
    WordExplanation,
    WritingCheck,
)
from talegloss.languages import Language

LOW_CONFIDENCE = 0.55  # below this, a transcript is probably partly wrong


def _user(text: str) -> list[dict[str, Any]]:
    return [{"role": "user", "content": text}]


def _known(facts: list[str]) -> str:
    return f"[Already known about the learner: {'; '.join(facts)}]\n" if facts else ""


def translate(lang: Language, level: str, text: str, context: str = "") -> dict[str, Any]:
    prompt = f"Learner level: {level}\n"
    if context.strip():
        prompt += f"Context: {context.strip()}\n"
    return {
        "role": ModelRole.STANDARD,
        "purpose": "translate",
        "system": translate_system(lang),
        "messages": _user(f"{prompt}Text to translate:\n{text.strip()}"),
        "output_model": TranslationResult,
        # Two long texts and a word list: 2,000 characters in need this much out.
        "max_tokens": 8000,
        "effort": "low",
    }


def explain(
    lang: Language, level: str, selection: str, sentence: str, paragraph: str = ""
) -> dict[str, Any]:
    prompt = (
        f"Learner level: {level}\nSelected: {selection.strip()}\nSentence: {sentence.strip()}\n"
    )
    if paragraph.strip():
        prompt += f"Surrounding passage: {paragraph.strip()}\n"
    return {
        "role": ModelRole.FAST,
        "purpose": "explain",
        "system": explain_system(lang),
        "messages": _user(prompt),
        "output_model": WordExplanation,
        # Someone tapped a word and is waiting: thinking off took this from about 8s to 3s.
        "quick": True,
        "max_tokens": 2500,
    }


def message_translation(lang: Language, text: str, before: str = "") -> dict[str, Any]:
    context = f"The learner had just said: {before}\n" if before else ""
    return {
        "role": ModelRole.FAST,
        "purpose": "tutor.translate",
        "system": quick_system(lang),
        "messages": _user(
            f"{context}This is a message from a conversation, not a book. Text to translate:\n{text}"
        ),
        "output_model": QuickTranslation,
        "quick": True,
        "max_tokens": 1500,
    }


def chat(
    lang: Language,
    *,
    level: str,
    mode: str,
    scenario: str,
    remembered: str,
    history: list[dict[str, Any]],
    said: str,
) -> dict[str, Any]:
    note = f"[Level {level}. Correction mode: {mode}. Scenario: {SCENARIOS[scenario]}]\n"
    if remembered:
        note += f"[What you remember about the learner:\n{remembered}]\n"
    return {
        "role": ModelRole.STANDARD,
        "purpose": "tutor.chat",
        "system": tutor_system(lang),
        "messages": [*cached(history), *_user(note + said)],
        "output_model": TutorReply,
        "max_tokens": 3000,
        "effort": "low",
    }


def cached(history: list[dict[str, Any]]) -> list[dict[str, Any]]:
    """The conversation so far is the same next turn: marking its end keeps long talks quick and
    cheap."""
    if not history:
        return []
    last = history[-1]
    text = {"type": "text", "text": last["content"], "cache_control": {"type": "ephemeral"}}
    return [*history[:-1], {"role": last["role"], "content": [text]}]


def session_note(
    lang: Language,
    *,
    level: str,
    scenario: str,
    mode: str,
    speed: str,
    exercise: str = "",
    last_line: str = "",
    confidence: float | None = None,
    remembered: str = "",
) -> str:
    lines = [
        f"Learner: native English speaker learning {lang.name}, level {level}.",
        f"Situation: {SCENARIOS[scenario]}",
        f"Corrections: {mode}. Speaking speed: {speed}.",
        f"Current exercise: {exercise or 'none yet'}",
        f"Your last {lang.name} line: {last_line or 'none yet'}",
    ]
    if confidence is not None and confidence < LOW_CONFIDENCE:
        lines.append(
            "Speech recognition confidence: low. The transcript may be wrong; don't correct it."
        )
    if remembered:
        lines.append(f"What you remember about the learner:\n{remembered}")
    return "[Session\n" + "\n".join(lines) + "]\n"


def voice(lang: Language, *, note: str, history: list[dict[str, Any]], said: str) -> dict[str, Any]:
    """For `stream_text`: the reply is spoken while it is written."""
    return {
        "role": ModelRole.STANDARD,
        "purpose": "tutor.voice",
        "system": voice_system(lang),
        "messages": [*cached(history), *_user(note + said)],
        "quick": True,
        "max_tokens": 800,
    }


def voice_check(
    lang: Language,
    *,
    level: str,
    mode: str,
    low_confidence: bool,
    previous: str,
    said: str,
    reply: str,
    facts: list[str],
) -> dict[str, Any]:
    confidence = " Recognition confidence: low." if low_confidence else ""
    return {
        "role": ModelRole.FAST,
        "purpose": "tutor.voice_check",
        "system": voice_check_system(lang),
        "messages": _user(
            f"[Level {level}. Correction mode: {mode}.{confidence}]\n{_known(facts)}"
            f"Tutor said before: {previous or '(start of conversation)'}\n"
            f"Learner said: {said}\n"
            f"Tutor replied: {reply}"
        ),
        "output_model": VoiceCheck,
        "quick": True,
        "max_tokens": 1500,
    }


def writing_check(lang: Language, level: str, text: str, facts: list[str]) -> dict[str, Any]:
    return {
        "role": ModelRole.STANDARD,
        "purpose": "notebook.check",
        "system": writing_system(lang),
        "messages": _user(f"[Level {level}]\n{_known(facts)}{text}"),
        "output_model": WritingCheck,
        # The answer repeats the text twice and quotes it in the corrections, so its length
        # follows the text's. Streamed: long answers outlast a plain request.
        "max_tokens": min(48_000, 6000 + 2 * len(text)),
        "effort": "low",
        "stream": True,
    }


def study_sheet(lang: Language, level: str, text: str) -> dict[str, Any]:
    return {
        "role": ModelRole.STANDARD,
        "purpose": "notebook.study",
        "system": study_system(lang),
        "messages": _user(f"[Level {level}]\n{text}"),
        "output_model": StudySheet,
        "max_tokens": min(48_000, 8000 + 2 * len(text)),
        "effort": "low",
        "stream": True,
    }


def coaching(
    lang: Language, *, level: str, text: str, score: Any, issues: list[dict], uncertain: int
) -> dict[str, Any]:
    listing = "\n".join(
        f"- word '{i['word']}': expected [{i['expected']}], heard [{i['heard'] or 'nothing'}] ({i['kind']})"
        for i in issues
    )
    return {
        "role": ModelRole.FAST,
        "purpose": "speech.coach",
        "system": (
            f"You are a friendly {lang.name} pronunciation coach for an English speaker at level "
            f"{level}. Explain ONLY the issues listed (IPA sounds from an automatic assessor). Never add "
            "problems that are not listed. Give practical articulation tips, comparing with English sounds where "
            f"helpful. {lang.tutor_guidance[:400]}"
        ),
        "messages": _user(
            f"Sentence: {text}\nScore: {score}\nIssues:\n{listing}\nUnassessed sounds: {uncertain}"
        ),
        "output_model": Coaching,
        "quick": True,
        "max_tokens": 1500,
    }
