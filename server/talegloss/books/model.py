"""The reader-friendly representation every book is converted into.

Imports, catalog books and AI-written books all become the same structure, so the reader,
word lookup and audio sync work identically for every book.
"""

from typing import Literal

from pydantic import BaseModel


class WordGloss(BaseModel):
    text: str
    lemma: str = ""
    pos: str = ""
    meaning: str = ""
    reading: str = ""  # furigana, pinyin, stress-marked form... per language


class ExpressionGloss(BaseModel):
    text: str
    meaning: str = ""


class Sentence(BaseModel):
    id: str  # stable within the book: c{chapter}p{paragraph}s{sentence}
    text: str
    translation: str = ""  # filled for AI-written books; on demand for others
    words: list[WordGloss] = []  # precomputed glosses (AI-written books)
    expressions: list[ExpressionGloss] = []


class Paragraph(BaseModel):
    id: str
    kind: Literal["text", "heading", "image"] = "text"
    sentences: list[Sentence] = []
    image_key: str = ""  # storage key for kind == image
    caption: str = ""


class ChapterContent(BaseModel):
    paragraphs: list[Paragraph] = []

    def sentence_count(self) -> int:
        return sum(len(p.sentences) for p in self.paragraphs)


def sentence_id(chapter: int, paragraph: int, sentence: int) -> str:
    return f"c{chapter}p{paragraph}s{sentence}"
