"""Runs the API on this computer with SQLite, for trying the Android app in an emulator.

    uv run python scripts/dev_server.py --data <folder> [--port 8000]

The emulator reaches it at http://10.0.2.2:8000 (debug builds allow plain HTTP to that address).
Claude features work when TALEGLOSS_ANTHROPIC_API_KEY is set; everything else works without it.
"""

import argparse
import asyncio
import os
import sys
from pathlib import Path


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--data", required=True, help="Folder for the database and files")
    parser.add_argument("--port", type=int, default=8000)
    parser.add_argument(
        "--fake-claude",
        action="store_true",
        help="Answer spoken turns with a canned streamed reply (no API key needed)",
    )
    args = parser.parse_args()

    data = Path(args.data).resolve()
    data.mkdir(parents=True, exist_ok=True)
    os.environ.setdefault(
        "TALEGLOSS_DATABASE_URL", f"sqlite+aiosqlite:///{(data / 'dev.db').as_posix()}"
    )
    os.environ.setdefault("TALEGLOSS_STORAGE_ROOT", str(data / "files"))
    sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

    from sqlalchemy.ext.asyncio import create_async_engine

    from talegloss.db.models import Base

    async def create() -> None:
        engine = create_async_engine(os.environ["TALEGLOSS_DATABASE_URL"])
        async with engine.begin() as conn:
            await conn.run_sync(Base.metadata.create_all)
        await engine.dispose()

    asyncio.run(create())

    import uvicorn

    from talegloss.main import create_app

    uvicorn.run(
        create_app(claude_client=_FakeClaude() if args.fake_claude else None),
        host="0.0.0.0",
        port=args.port,
    )


class _FakeClaude:
    """Just enough of the Anthropic client to try the live conversation screen offline."""

    # Written in the voice tutor's markup: English for the English voice, <t> for the target one.
    REPLY = (
        "<exercise>Ordering tacos: vendor asked ¿con todo?</exercise>"
        "Nice. Here is how a taco vendor greets you: <t>¡Buenas! ¿Qué le damos?</t> "
        "It means, what can we get you. Now you try ordering: "
        "<t>Dos tacos al pastor, por favor.</t>"
    )

    def __init__(self) -> None:
        from types import SimpleNamespace

        usage = SimpleNamespace(
            input_tokens=0,
            output_tokens=0,
            cache_read_input_tokens=0,
            cache_creation_input_tokens=0,
        )
        final = SimpleNamespace(
            stop_reason="end_turn", model="fake", stop_details=None, usage=usage
        )
        reply = self.REPLY

        class Stream:
            async def __aenter__(self):
                return self

            async def __aexit__(self, *exc):
                return False

            @property
            def text_stream(self):
                async def gen():
                    import asyncio

                    for word in reply.split(" "):
                        await asyncio.sleep(0.12)
                        yield word + " "

                return gen()

            async def get_final_message(self):
                return final

        correction = {
            "original": "yo es",
            "corrected": "yo soy",
            "explanation": "With yo, ser is soy.",
            "importance": "important",
        }
        canned = {
            "VoiceCheck": {
                "corrections": [correction],
                "new_vocabulary": [
                    {
                        "text": "gusto",
                        "lemma": "gusto",
                        "part_of_speech": "noun",
                        "meaning": "pleasure",
                        "notes": "",
                    }
                ],
                "learner_facts": ["likes the beach"],
            },
            "WritingCheck": {
                "corrected_text": "Ayer fui a la playa con mi hermana. Hacía mucho sol.",
                "natural_version": "Ayer me fui a la playa con mi hermana; hacía un solazo.",
                "corrections": [
                    {
                        "original": "fue",
                        "corrected": "fui",
                        "explanation": "With yo, the past of ir is fui.",
                        "importance": "important",
                    },
                    {
                        "original": "hizo mucho sol",
                        "corrected": "hacía mucho sol",
                        "explanation": "Describing the weather in the past uses the imperfect.",
                        "importance": "minor",
                    },
                ],
                "praise": "Clear and well ordered, and you used the past tense throughout.",
                "title": "A day at the beach",
                "tags": ["travel", "past tense"],
                "cards": [
                    {"term": "la playa", "meaning": "the beach", "example": "Vamos a la playa."},
                    {"term": "hacía sol", "meaning": "it was sunny", "example": "Ayer hacía sol."},
                ],
                "learner_facts": ["has a sister"],
            },
            "StudySheet": {
                "title": "Ser and estar",
                "summary": "Both mean 'to be'. Ser is for what something is; estar for how or where it is.",
                "sections": [
                    {
                        "heading": "Ser",
                        "points": [
                            "Identity and origin: Soy Ana. Soy de México.",
                            "Time: Son las tres.",
                        ],
                    },
                    {
                        "heading": "Estar",
                        "points": [
                            "Feelings: Estoy cansada.",
                            "Location: El libro está en la mesa.",
                        ],
                    },
                ],
                "vocabulary": [
                    {
                        "term": "estar cansado",
                        "meaning": "to be tired",
                        "example": "Estoy muy cansado hoy.",
                    },
                    {"term": "ser de", "meaning": "to be from", "example": "Soy de Guadalajara."},
                ],
                "questions": [
                    {"question": "Yo ___ cansado. (ser / estar)", "answer": "estoy"},
                    {"question": "Ella ___ de Monterrey.", "answer": "es"},
                ],
                "tags": ["grammar", "ser and estar"],
            },
        }

        unit_titles = ["Saying hello", "At the taquería", "Getting around", "My family"]
        canned["Outline"] = {
            "units": [
                {
                    "index": u,
                    "title": title,
                    "situation": "Everyday life",
                    "grammar": ["ser and estar", "querer + noun", "ir a + place", "tener"][u],
                    "vocabulary_theme": "basics",
                    "lessons": [
                        {"index": i, "title": t, "focus": f}
                        for i, (t, f) in enumerate(
                            [
                                ("First words", "greetings"),
                                ("Who are you?", "ser"),
                                ("How are you?", "estar"),
                                ("Putting it together", "review"),
                            ]
                        )
                    ],
                }
                for u, title in enumerate(unit_titles)
            ]
        }
        canned["LessonContent"] = {
            "title": "First words",
            "intro": "Say hello and goodbye, and ask how someone is. Spanish greetings change with the time of day.",
            "vocabulary": [
                {"target": "hola", "english": "hello"},
                {"target": "buenos días", "english": "good morning"},
                {"target": "¿cómo estás?", "english": "how are you?"},
                {"target": "gracias", "english": "thank you"},
            ],
            "exercises": [
                {
                    "type": "choose_translation",
                    "instruction": "What does this mean?",
                    "target": "Buenos días",
                    "english": "Good morning",
                    "options": ["Good night", "Good morning", "Goodbye", "Thank you"],
                    "answer": "Good morning",
                    "accepted": [],
                    "pairs": [],
                    "explanation": "Buenos días is used until about noon.",
                },
                {
                    "type": "fill_gap",
                    "instruction": "Fill the gap",
                    "target": "¿Cómo ___?",
                    "english": "How are you?",
                    "options": ["estás", "eres", "tienes", "vas"],
                    "answer": "estás",
                    "accepted": [],
                    "pairs": [],
                    "explanation": "Feelings and states use estar.",
                },
                {
                    "type": "build_sentence",
                    "instruction": "Build the sentence",
                    "target": "Hola, buenos días",
                    "english": "Hello, good morning",
                    "options": ["días", "Hola,", "noches", "buenos", "gracias"],
                    "answer": "Hola, buenos días",
                    "accepted": [],
                    "pairs": [],
                    "explanation": "Greeting first, then the time of day.",
                },
            ],
        }
        canned["AnswerCheck"] = {"correct": True, "feedback": "That works too."}

        async def parse(**kwargs):
            model = kwargs["output_format"]
            parsed = model.model_validate(canned[model.__name__])
            return SimpleNamespace(**vars(final), parsed_output=parsed)

        class ParsedStream(Stream):
            def __init__(self, kwargs):
                self.kwargs = kwargs

            async def get_final_message(self):
                return await parse(**self.kwargs)

        def stream(**kwargs):
            return ParsedStream(kwargs) if "output_format" in kwargs else Stream()

        self.messages = SimpleNamespace(stream=stream, parse=parse)
        self.beta = SimpleNamespace(messages=SimpleNamespace(parse=parse, stream=stream))


if __name__ == "__main__":
    main()
