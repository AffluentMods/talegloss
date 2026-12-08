"""The level gate for the library: does each chapter read at the level its book is written for?

    cd server
    python -m talegloss.books.level_gate talegloss/library/es-MX/A1/key-thief
    python -m talegloss.books.level_gate --all
    python -m talegloss.books.level_gate --all --json

For every chapter, and for the whole book, it runs `difficulty.estimate()` with the character and
place names from the book's outline (so names don't count as hard words), and checks the average
sentence length against the level's limits from `LevelGuide`. Rules: library/STANDARDS.md,
section 5. Exits with status 1 if any chapter or book is flagged.

The estimator measures sentence length and word rarity. It can't tell whether a learner can follow
the story, so a flag sends the chapter back for a look, and the reviewer makes the final call.
"""

from __future__ import annotations

import argparse
import inspect
import json
import re
import sys
from dataclasses import asdict, dataclass, field
from pathlib import Path

from talegloss.books.difficulty import estimate
from talegloss.languages import get_language

LIBRARY = Path(__file__).resolve().parents[1] / "library"
LEVELS = ["A1", "A2", "B1", "B2", "C1"]
# The low end of the "aim for" band in STANDARDS.md; the high end is LevelGuide's maximum.
BAND_LOW = {"A1": 5, "A2": 7, "B1": 10, "B2": 12, "C1": 14}
# Below the band only matters where too-simple text is a real problem.
CHECK_LOW = {"B2", "C1"}
_TAKES_NAMES = "names" in inspect.signature(estimate).parameters


@dataclass
class Result:
    name: str  # chapter file name, or "book"
    words: int
    avg_sentence: float
    max_sentence: int
    estimate: str
    rare_share: float | None
    reliable: bool
    flags: list[str] = field(default_factory=list)


@dataclass
class BookReport:
    path: str
    language: str
    level: str
    slug: str
    names: list[str]
    chapters: list[Result]
    book: Result | None
    problems: list[str] = field(default_factory=list)

    @property
    def flagged(self) -> bool:
        return bool(self.problems) or any(
            r.flags for r in [*self.chapters, *([self.book] if self.book else [])]
        )


def outline_names(slug: str, level: str, language: str, library: Path = LIBRARY) -> list[str]:
    """Names from the outline's ```names block for one language (empty if none found)."""
    path = library / "outlines" / f"{level.lower()}-{slug}.md"
    if not path.exists():
        return []
    text = path.read_text(encoding="utf-8")
    block = re.search(r"```names\s*\n(.*?)```", text, re.S)
    if not block:
        return []
    for line in block.group(1).splitlines():
        key, _, rest = line.partition(":")
        if key.strip() == language:
            return [n.strip() for n in rest.split(",") if n.strip()]
    return []


def chapter_files(folder: Path) -> list[Path]:
    """Chapter JSON files in reading order (chapter-2 before chapter-10)."""

    def key(p: Path):
        return [int(t) if t.isdigit() else t for t in re.split(r"(\d+)", p.stem)]

    return sorted((p for p in folder.glob("*.json")), key=key)


def chapter_sentences(path: Path) -> list[str]:
    """The text sentences of a chapter file in the ChapterContent shape (headings left out).

    Accepts {"paragraphs": [...]} or a wrapper with the content under "content".
    """
    data = json.loads(path.read_text(encoding="utf-8"))
    if (
        isinstance(data, dict)
        and "paragraphs" not in data
        and isinstance(data.get("content"), dict)
    ):
        data = data["content"]
    out = []
    for para in data.get("paragraphs", []):
        if para.get("kind", "text") != "text":
            continue
        out += [s["text"] for s in para.get("sentences", []) if s.get("text", "").strip()]
    return out


def _measure(
    name: str, sentences: list[str], language: str, level: str, names: list[str]
) -> Result:
    guide = get_language(language).levels[level]
    # Names are left out of the vocabulary count when the estimator supports it.
    if _TAKES_NAMES:
        est, detail = estimate(sentences, language, names)
    else:
        est, detail = estimate(sentences, language)
    lengths = [len(s.split()) for s in sentences] or [0]
    r = Result(
        name=name,
        words=int(detail.get("words", 0)),
        avg_sentence=float(detail.get("avg_sentence_words", 0.0)),
        max_sentence=max(lengths),
        estimate=est,
        rare_share=detail.get("rare_word_share"),
        reliable=bool(detail.get("reliable", False)),
    )
    if r.avg_sentence > guide.max_avg_sentence_words:
        r.flags.append(
            f"sentences too long: {r.avg_sentence} > {guide.max_avg_sentence_words} words on average"
        )
    if level in CHECK_LOW and r.avg_sentence < BAND_LOW[level]:
        r.flags.append(
            f"sentences too short for {level}: {r.avg_sentence} < {BAND_LOW[level]} words on average"
        )
    if est and r.reliable:
        gap = LEVELS.index(est) - LEVELS.index(level)
        if gap >= 1:
            r.flags.append(f"reads harder than {level}: estimated {est}")
        elif gap <= -2 or (gap == -1 and level in CHECK_LOW):
            r.flags.append(f"reads easier than {level}: estimated {est}")
    return r


def check_book(folder: Path, library: Path = LIBRARY) -> BookReport:
    """Gates one book folder: library/<language>/<level>/<slug>."""
    folder = folder.resolve()
    slug, level, language = folder.name, folder.parent.name, folder.parent.parent.name
    report = BookReport(str(folder), language, level, slug, [], [], None)
    if level not in LEVELS:
        report.problems.append(f"unknown level folder {level!r}")
        return report
    if get_language(language) is None:
        report.problems.append(f"unknown language folder {language!r}")
        return report
    report.names = outline_names(slug, level, language, library)
    if not report.names:
        report.problems.append("no names for this language in the outline's names block")
    files = chapter_files(folder)
    if not files:
        report.problems.append("no chapter files")
        return report
    everything: list[str] = []
    for f in files:
        try:
            sentences = chapter_sentences(f)
        except (json.JSONDecodeError, KeyError, TypeError, AttributeError) as e:
            report.problems.append(f"{f.name}: can't read ({e})")
            continue
        everything += sentences
        report.chapters.append(_measure(f.name, sentences, language, level, report.names))
    if everything:
        report.book = _measure("book", everything, language, level, report.names)
    return report


def all_books(library: Path = LIBRARY) -> list[Path]:
    return sorted(p for p in library.glob("*/*/*") if p.is_dir() and p.parent.name in LEVELS)


def _print(report: BookReport) -> None:
    print(
        f"\n{report.language} {report.level} {report.slug}: {'FLAGGED' if report.flagged else 'passes'}"
    )
    for p in report.problems:
        print(f"  ! {p}")
    rows = [*report.chapters, *([report.book] if report.book else [])]
    for r in rows:
        rare = f"{r.rare_share:.1%}" if r.rare_share is not None else "n/a"
        trust = "" if r.reliable else " (too short to trust)"
        print(
            f"  {r.name:<22} {r.words:>6} words  avg {r.avg_sentence:>5} (longest {r.max_sentence:>3})"
            f"  rare {rare:>6}  estimate {r.estimate or '?'}{trust}"
        )
        for flag in r.flags:
            print(f"      ! {flag}")


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description="Check library books against their level")
    ap.add_argument(
        "books", nargs="*", type=Path, help="book folders: library/<language>/<level>/<slug>"
    )
    ap.add_argument("--all", action="store_true", help="every book in the library")
    ap.add_argument("--json", action="store_true", help="machine-readable output")
    args = ap.parse_args(argv)
    if not args.all and not args.books:
        ap.error("give book folders or --all")
    folders = all_books() if args.all else args.books
    if not folders:
        print("No books in the library yet.")
        return 0
    reports = [check_book(f) for f in folders]
    if args.json:
        print(
            json.dumps(
                [{**asdict(r), "flagged": r.flagged} for r in reports], ensure_ascii=False, indent=2
            )
        )
    else:
        for r in reports:
            _print(r)
        flagged = sum(r.flagged for r in reports)
        print(f"\n{len(reports)} book(s) checked, {flagged} flagged.")
    return 1 if any(r.flagged for r in reports) else 0


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    sys.exit(main())
