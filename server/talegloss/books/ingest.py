"""Stores a parsed book: segments sentences, saves images, estimates the level."""

import io
import uuid

from PIL import Image, UnidentifiedImageError
from sqlalchemy import delete
from sqlalchemy.ext.asyncio import AsyncSession
from wordfreq import zipf_frequency

from talegloss.books.difficulty import estimate
from talegloss.books.model import ChapterContent, Paragraph, Sentence, sentence_id
from talegloss.books.parsers import ParsedBook
from talegloss.books.segment import split_sentences, word_count, words
from talegloss.db.models import Book, Chapter
from talegloss.languages import LANGUAGES, for_base
from talegloss.providers.storage import Storage

MAX_IMAGE_SIDE = 1600


def to_webp(data: bytes, max_side: int = MAX_IMAGE_SIDE) -> bytes | None:
    try:
        with Image.open(io.BytesIO(data)) as im:
            im.load()
            mode = "RGBA" if im.mode in ("RGBA", "LA", "P") else "RGB"
            im = im.convert(mode)
            im.thumbnail((max_side, max_side))
            out = io.BytesIO()
            im.save(out, "WEBP", quality=82, method=4)
            return out.getvalue()
    except (UnidentifiedImageError, OSError, ValueError):
        return None


_LATIN = ("es", "de", "fr", "it", "pt", "en")


def detect_language(sample: str, prefer: str | None = None) -> str:
    """Guesses the language of a text: script first, then word frequencies for Latin script.

    Returns a full code from LANGUAGES (the preferred variant when it matches) or "en".
    """
    letters = [c for c in sample[:20000] if c.isalpha()]
    if not letters:
        return prefer or "en"

    def share(lo: int, hi: int) -> float:
        return sum(1 for c in letters if lo <= ord(c) <= hi) / len(letters)

    kana = share(0x3040, 0x30FF)
    han = share(0x4E00, 0x9FFF)
    if share(0xAC00, 0xD7AF) > 0.3:
        base = "ko"
    elif kana > 0.05:
        base = "ja"
    elif han > 0.3:
        base = "zh"
    elif share(0x0400, 0x04FF) > 0.3:
        base = "ru"
    else:
        tokens = [w.lower() for w in words(sample)][:3000]
        scores = {
            b: sum(zipf_frequency(t, b) for t in tokens) / max(len(tokens), 1) for b in _LATIN
        }
        base = max(scores, key=scores.get)
    if base == "en":
        return "en"
    lang = for_base(base, prefer)
    return lang.code if lang else "en"


def _norm_language(code: str | None, prefer: str | None = None) -> str | None:
    if not code:
        return None
    base = code.lower().split("-")[0]
    if base == "en":
        return "en"
    exact = next((c for c in LANGUAGES if c.lower() == code.lower()), None)
    if exact:
        return exact
    lang = for_base(base, prefer)
    return lang.code if lang else None


async def store_parsed(
    session: AsyncSession,
    storage: Storage,
    book: Book,
    parsed: ParsedBook,
    fallback_language: str,
) -> None:
    """Replaces the book's chapters with the parsed content and marks it ready."""
    sample = " ".join(b.text for c in parsed.chapters[:5] for b in c.blocks if b.kind == "text")[
        :20000
    ]
    language = _norm_language(parsed.language, fallback_language) or detect_language(
        sample, fallback_language
    )

    await session.execute(delete(Chapter).where(Chapter.book_id == book.id))
    all_sentences: list[str] = []
    total_words = 0
    image_n = 0
    for ci, pch in enumerate(parsed.chapters):
        paragraphs: list[Paragraph] = []
        for block in pch.blocks:
            pi = len(paragraphs)
            pid = f"c{ci}p{pi}"
            if block.kind == "image" and block.image:
                webp = to_webp(block.image)
                if webp is None:
                    continue
                key = f"books/{book.id}/images/{image_n}.webp"
                image_n += 1
                storage.put(key, webp)
                paragraphs.append(Paragraph(id=pid, kind="image", image_key=key))
                continue
            if block.kind == "heading":
                paragraphs.append(
                    Paragraph(
                        id=pid,
                        kind="heading",
                        sentences=[Sentence(id=sentence_id(ci, pi, 0), text=block.text)],
                    )
                )
                continue
            sents = split_sentences(block.text, language)
            if not sents:
                continue
            all_sentences.extend(sents)
            paragraphs.append(
                Paragraph(
                    id=pid,
                    sentences=[
                        Sentence(id=sentence_id(ci, pi, si), text=s) for si, s in enumerate(sents)
                    ],
                )
            )
        content = ChapterContent(paragraphs=paragraphs)
        wc = sum(word_count(s.text) for p in paragraphs for s in p.sentences)
        total_words += wc
        session.add(
            Chapter(
                id=uuid.uuid4(),
                book_id=book.id,
                index=ci,
                title=pch.title[:300] or f"{ci + 1}",
                word_count=wc,
                content=content.model_dump(),
            )
        )

    if parsed.cover:
        webp = to_webp(parsed.cover, 1200)
        if webp:
            book.cover_key = f"books/{book.id}/cover.webp"
            storage.put(book.cover_key, webp)

    level, detail = estimate(all_sentences, language)
    book.language = language
    book.title = (parsed.title or book.title)[:300]
    book.author = (parsed.author or book.author)[:300]
    book.description = parsed.description or book.description
    book.level = level
    book.level_detail = detail
    book.word_count = total_words
    book.chapter_count = len(parsed.chapters)
    book.has_illustrations = image_n > 0
    book.status = "ready"
    book.status_message = ""
