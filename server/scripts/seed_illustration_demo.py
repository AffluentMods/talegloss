"""Creates a small illustrated book in a local database and queues its GPU jobs.

Used to test the GPU worker and ComfyUI end to end without calling Claude:
    TALEGLOSS_DATABASE_URL=sqlite+aiosqlite:///... uv run python scripts/seed_illustration_demo.py
"""

import asyncio
import sys
import uuid

from sqlalchemy import select

from talegloss.auth import hash_password
from talegloss.books.generation_schemas import BookPlan, ChapterPlan, Character, Location
from talegloss.books.illustrate import plan_chapter_images
from talegloss.books.model import ChapterContent, Paragraph, Sentence, WordGloss, sentence_id
from talegloss.books.segment import split_sentences, words
from talegloss.config import get_settings
from talegloss.db.models import Book, Chapter, StoryBible, User
from talegloss.db.session import make_engine, make_sessionmaker

PLAN = BookPlan(
    title="Lupita y el zorro",
    title_english="Lupita and the Fox",
    description="A girl in a snowy Mexican village befriends a fox.",
    genre="adventure",
    setting="A small village in the mountains near Toluca, Mexico, in winter",
    tone="warm",
    art_direction="Children's storybook illustration, soft gouache and colored pencil, warm muted palette, gentle light",
    characters=[
        Character(
            name="Lupita",
            role="protagonist",
            age="8",
            appearance="an 8-year-old Mexican girl, warm brown skin, round face, big dark eyes, thick black hair in two "
            "braids tied with red ribbons, mustard-yellow knitted sweater, dark green skirt, white socks, red sneakers",
            personality="curious, brave",
            speech_style="casual, tú",
            motivation="find a friend",
            relationships="befriends Canelo",
        ),
        Character(
            name="Canelo",
            role="a fox, Lupita's friend",
            age="young",
            appearance="a small red fox with a bright orange coat, white chest and white tail tip, black legs, large "
            "pointed ears, blue bandana around his neck",
            personality="shy, playful",
            speech_style="does not talk",
            motivation="find food",
            relationships="trusts Lupita",
        ),
    ],
    locations=[
        Location(name="El bosque", description="pine forest in fresh snow near an adobe house")
    ],
    story_arc="Lupita meets a fox in the snow and they become friends.",
    chapters=[
        ChapterPlan(
            index=0,
            title="La nieve",
            synopsis="Meet.",
            key_events=["meet"],
            characters=["Lupita", "Canelo"],
            vocabulary_focus=["nieve"],
        )
    ],
    grammar_focus=["presente"],
)

TEXT = [
    "Es invierno en el pueblo. Hay mucha nieve.",
    "Lupita sale de su casa. Lleva su suéter amarillo.",
    "En el bosque ve un zorro pequeño. El zorro tiene un pañuelo azul.",
    "Lupita le da un pedazo de pan. El zorro lo come despacio.",
    "Ahora son amigos. El zorro se llama Canelo.",
]
TRANSLATIONS = {
    "Es invierno en el pueblo.": "It's winter in the village.",
    "Hay mucha nieve.": "There's a lot of snow.",
    "Lupita sale de su casa.": "Lupita leaves her house.",
    "Lleva su suéter amarillo.": "She's wearing her yellow sweater.",
    "En el bosque ve un zorro pequeño.": "In the forest she sees a small fox.",
    "El zorro tiene un pañuelo azul.": "The fox has a blue bandana.",
    "Lupita le da un pedazo de pan.": "Lupita gives it a piece of bread.",
    "El zorro lo come despacio.": "The fox eats it slowly.",
    "Ahora son amigos.": "Now they're friends.",
    "El zorro se llama Canelo.": "The fox is called Canelo.",
}
GLOSSES = {
    "invierno": "winter",
    "pueblo": "village",
    "nieve": "snow",
    "sale": "leaves, goes out",
    "casa": "house",
    "lleva": "wears",
    "suéter": "sweater",
    "amarillo": "yellow",
    "bosque": "forest",
    "zorro": "fox",
    "pequeño": "small",
    "pañuelo": "bandana, scarf",
    "azul": "blue",
    "pedazo": "piece",
    "pan": "bread",
    "come": "eats",
    "despacio": "slowly",
    "amigos": "friends",
    "llama": "is called",
}
ILLUSTRATIONS = [
    {
        "after_paragraph": 1,
        "scene": "Lupita steps out of her adobe house into the snow, smiling.",
        "characters": ["Lupita"],
    },
    {
        "after_paragraph": 3,
        "scene": "Lupita kneels in the snow and offers a piece of bread to Canelo, who sniffs it curiously.",
        "characters": ["Lupita", "Canelo"],
    },
]


async def main() -> None:
    s = get_settings()
    engine = make_engine(s.database_url)
    maker = make_sessionmaker(engine)
    async with maker() as session:
        user = User(
            username="demo", password_hash=hash_password("demo password 123"), display_name="Demo"
        )
        session.add(user)
        await session.flush()
        book = Book(
            user_id=user.id,
            kind="original",
            title=PLAN.title,
            language="es-MX",
            status="ready",
            level="A1",
            chapter_count=1,
        )
        session.add(book)
        await session.flush()
        session.add(
            StoryBible(book_id=book.id, plan=PLAN.model_dump(), request={"illustrate": True})
        )
        paras = []
        for pi, text in enumerate(TEXT):
            sents = split_sentences(text, "es-MX")
            paras.append(
                Paragraph(
                    id=f"c0p{pi}",
                    sentences=[
                        Sentence(id=sentence_id(0, pi, si), text=t) for si, t in enumerate(sents)
                    ],
                )
            )
        session.add(
            Chapter(
                id=uuid.uuid4(),
                book_id=book.id,
                index=0,
                title="La nieve",
                content=ChapterContent(paragraphs=paras).model_dump(),
                extra={"illustrations": ILLUSTRATIONS},
            )
        )
        await session.flush()
        n = await plan_chapter_images(session, book, 0) if "--no-images" not in sys.argv else 0
        if "--narrate" in sys.argv:
            from talegloss.books.narrate import plan_chapter_narration

            # Narrator-only mode needs no Claude call, so this works offline.
            book.meta = {
                **book.meta,
                "narration": {"narrator": "lucia", "mode": "narrator", "status": "narrating"},
            }
            await plan_chapter_narration(None, session, book, 0)
            n += 1
        if "--glossed" in sys.argv:
            ch = await session.scalar(select(Chapter).where(Chapter.book_id == book.id))
            content = ChapterContent.model_validate(ch.content)
            for p in content.paragraphs:
                for s in p.sentences:
                    s.translation = TRANSLATIONS.get(s.text, "")
                    s.words = [
                        WordGloss(
                            text=w, lemma=w.lower(), pos="", meaning=GLOSSES.get(w.lower(), "")
                        )
                        for w in words(s.text)
                    ]
            ch.content = content.model_dump()
            book.has_translations = True
        await session.commit()
        print(f"book {book.id}: queued {n} GPU jobs")
    await engine.dispose()


if __name__ == "__main__":
    asyncio.run(main())
