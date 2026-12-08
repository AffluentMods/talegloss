"""The library's level gate (talegloss/books/level_gate.py)."""

import json
from pathlib import Path

from talegloss.books import level_gate
from talegloss.books.level_gate import check_book, outline_names

A1_ES = [
    "Sofi busca la llave.",
    "La llave no está en la mesa.",
    "Abuela Lupe mira en la cocina.",
    "Michi es un gato blanco.",
    "El gato tiene una oreja negra.",
    "Sofi corre a la calle.",
    "Hay mucha gente en la calle.",
    "Don Beto vende fruta.",
    "¿Ves un gato blanco?",
    "Sí, el gato va a la derecha.",
]

LONG_ES = (
    "Mientras la ciudad, todavía empapada por la lluvia de la madrugada, se desperezaba con el "
    "rumor de los primeros camiones y el olor a tamales que salía de las esquinas, Ximena pedaleaba "
    "sin prisa, repasando en silencio la lista interminable de entregas que, como cada martes, la "
    "obligaría a cruzar media capital antes de que el sol terminara de asomarse."
)


def _chapter(sentences: list[str]) -> dict:
    return {
        "paragraphs": [
            {"id": "c1p0", "kind": "heading", "sentences": [{"id": "c1p0s0", "text": "La mañana"}]},
            {
                "id": "c1p1",
                "kind": "text",
                "sentences": [
                    {"id": f"c1p1s{i}", "text": t, "translation": "x"}
                    for i, t in enumerate(sentences)
                ],
            },
        ]
    }


def _library(tmp_path: Path, level: str, slug: str, chapters: list[list[str]], names: str) -> Path:
    lib = tmp_path / "library"
    (lib / "outlines").mkdir(parents=True)
    (lib / "outlines" / f"{level.lower()}-{slug}.md").write_text(
        f"# Test\n\n```names\nes-MX: {names}\nde-DE: Mia\n```\n", encoding="utf-8"
    )
    book = lib / "es-MX" / level / slug
    book.mkdir(parents=True)
    for i, sentences in enumerate(chapters, 1):
        (book / f"chapter-{i}.json").write_text(
            json.dumps(_chapter(sentences), ensure_ascii=False), encoding="utf-8"
        )
    return book


def test_names_come_from_the_outline(tmp_path):
    book = _library(tmp_path, "A1", "key-thief", [A1_ES], "Sofi, Lupe, Michi, Beto")
    assert outline_names("key-thief", "A1", "es-MX", book.parents[2]) == [
        "Sofi",
        "Lupe",
        "Michi",
        "Beto",
    ]
    assert outline_names("key-thief", "A1", "de-DE", book.parents[2]) == ["Mia"]


def test_simple_a1_text_passes_on_length_and_headings_are_ignored(tmp_path):
    book = _library(tmp_path, "A1", "key-thief", [A1_ES * 3], "Sofi, Lupe, Michi, Beto")
    report = check_book(book, book.parents[2])
    assert not report.problems
    ch = report.chapters[0]
    assert ch.avg_sentence < 8
    assert not [f for f in ch.flags if "too long" in f]
    assert ch.words == sum(len(s.split()) for s in A1_ES * 3)  # the heading isn't counted


def test_long_sentences_are_flagged_at_a1(tmp_path):
    book = _library(tmp_path, "A1", "key-thief", [[LONG_ES] * 4], "Ximena")
    report = check_book(book, book.parents[2])
    assert report.flagged
    assert any("too long" in f for f in report.chapters[0].flags)


def test_too_simple_text_is_flagged_at_c1(tmp_path):
    book = _library(tmp_path, "C1", "embers", [A1_ES * 3], "Sofi, Lupe, Michi, Beto")
    report = check_book(book, book.parents[2])
    assert any("too short for C1" in f for f in report.chapters[0].flags)


def test_missing_names_and_chapters_are_reported(tmp_path):
    lib = tmp_path / "library"
    empty = lib / "es-MX" / "B1" / "nothing"
    empty.mkdir(parents=True)
    report = check_book(empty, lib)
    assert "no chapter files" in report.problems
    assert any("no names" in p for p in report.problems)


def test_chapters_are_read_in_order(tmp_path):
    book = _library(tmp_path, "A1", "key-thief", [A1_ES] * 11, "Sofi")
    names = [p.name for p in level_gate.chapter_files(book)]
    assert names[:3] == ["chapter-1.json", "chapter-2.json", "chapter-3.json"]
    assert names[-1] == "chapter-11.json"


def test_wrapped_chapter_content_is_accepted(tmp_path):
    book = _library(tmp_path, "A1", "key-thief", [], "Sofi")
    (book / "chapter-1.json").write_text(
        json.dumps({"title": "La mañana", "content": _chapter(A1_ES)}, ensure_ascii=False),
        encoding="utf-8",
    )
    assert level_gate.chapter_sentences(book / "chapter-1.json") == A1_ES


def test_the_real_outlines_have_names_for_both_languages():
    for path in sorted((level_gate.LIBRARY / "outlines").glob("*.md")):
        level, slug = path.stem.split("-", 1)
        for lang in ("es-MX", "de-DE"):
            assert outline_names(slug, level.upper(), lang), f"{path.name} has no names for {lang}"
