"""Runs real Claude requests for the translator and word explainer and prints the answers.

On the server:  docker compose exec app python -m talegloss.evals
Costs a few cents. Results are recorded in ai_usage with purpose "eval.*" and no user.
"""

import asyncio
import json
import sys
import time

from talegloss.ai.claude import ClaudeError, ClaudeService
from talegloss.ai.models import ModelRegistry, ModelRole
from talegloss.ai.prompts import explain_system, translate_system
from talegloss.ai.schemas import TranslationResult, WordExplanation
from talegloss.config import get_settings
from talegloss.db.session import make_engine, make_sessionmaker
from talegloss.languages import get_language

TRANSLATE_CASES = [
    ("es-MX", "Está bien guapo."),
    ("es-MX", "¿Qué onda, güey? No manches, está cañón."),
    ("es-MX", "Me da dos tacos de pastor, por favor."),
    ("es-MX", "Ahorita vengo."),
    ("es-MX", "I have to work tomorrow, can we hang out on Saturday?"),
    ("de-DE", "Ich habe keine Lust, heute einkaufen zu gehen."),
    ("de-DE", "Can you call me back later?"),
]

EXPLAIN_CASES = [
    ("es-MX", "da", "Me da dos más, por favor."),
    ("es-MX", "despierta", "El zorro se despierta temprano."),
    ("de-DE", "an", "Ich rufe dich morgen an."),
]


async def main() -> int:
    settings = get_settings()
    engine = make_engine(settings.database_url)
    svc = ClaudeService(settings, ModelRegistry(settings), make_sessionmaker(engine))
    if not svc.configured:
        print("Claude is not configured (TALEGLOSS_ANTHROPIC_API_KEY is empty).")
        return 1
    failures = 0
    try:
        for code, text in TRANSLATE_CASES:
            lang = get_language(code)
            started = time.monotonic()
            try:
                r = await svc.structured(
                    role=ModelRole.STANDARD,
                    purpose="eval.translate",
                    system=translate_system(lang),
                    messages=[
                        {
                            "role": "user",
                            "content": f"Learner level: A2\nText to translate:\n{text}",
                        }
                    ],
                    output_model=TranslationResult,
                    max_tokens=4000,
                    effort="low",
                )
            except ClaudeError as e:
                failures += 1
                print(f"\n[{code}] {text}\n  FAILED: {e}")
                continue
            print(f"\n[{code}] {text}   ({time.monotonic() - started:.1f}s)")
            print(f"  natural:  {r.natural_translation}")
            print(f"  literal:  {r.literal_translation}")
            print(f"  why:      {r.explanation}")
            print(
                f"  register: {r.formality} | natural in region: {r.naturalness} {r.naturalness_note}"
            )
            for e in r.expressions:
                print(f"  expr:     {e.text} = {e.meaning} [{e.formality}, {e.region}] {e.usage}")
            for n in r.regional_notes:
                print(f"  region:   {n}")

        for code, sel, sentence in EXPLAIN_CASES:
            lang = get_language(code)
            try:
                w = await svc.structured(
                    role=ModelRole.FAST,
                    purpose="eval.explain",
                    system=explain_system(lang),
                    messages=[
                        {
                            "role": "user",
                            "content": f"Learner level: A2\nSelected: {sel}\nSentence: {sentence}",
                        }
                    ],
                    output_model=WordExplanation,
                    max_tokens=2500,
                )
            except ClaudeError as e:
                failures += 1
                print(f"\n[{code}] '{sel}' in: {sentence}\n  FAILED: {e}")
                continue
            print(f"\n[{code}] '{sel}' in: {sentence}")
            print(f"  {w.lemma} ({w.part_of_speech}): {w.meaning_in_context}")
            print(f"  grammar:  {w.grammar}")
            if w.expression:
                print(f"  expr:     {w.expression.text} = {w.expression.meaning}")
            print(f"  sentence: {w.sentence_translation}  | say: {w.pronunciation}")
    finally:
        await engine.dispose()

    print("\n" + json.dumps({"failures": failures}))
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(asyncio.run(main()))
