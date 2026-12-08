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

from wordfreq import zipf_frequency

from talegloss.books.difficulty import estimate
from talegloss.books.segment import words
from talegloss.languages import get_language

LIBRARY = Path(__file__).resolve().parents[1] / "library"
LEVELS = ["A1", "A2", "B1", "B2", "C1"]
# The low end of the "aim for" band in STANDARDS.md; the high end is LevelGuide's maximum.
BAND_LOW = {"A1": 5, "A2": 7, "B1": 10, "B2": 12, "C1": 14}
# Chapter length range and book target per level (STANDARDS.md section 1). A chapter or book well
# under its length is a summary of the story, not the story, whatever its level reads as.
LENGTH = {
    "A1": (400, 500, 1800),
    "A2": (650, 850, 4500),
    "B1": (1000, 1250, 9000),
    "B2": (1400, 1800, 16000),
    "C1": (1800, 2400, 29000),
}
SHORT = 0.85  # under 85% of the low end (chapter) or of the target (book) is flagged
# Below the band only matters where too-simple text is a real problem.
CHECK_LOW = {"B2", "C1"}
_TAKES_NAMES = "names" in inspect.signature(estimate).parameters
# STANDARDS.md asks writers to repeat every new word at least three times. A word the book uses
# that often has been taught by the book itself. The raw estimate counts every repeat as another
# rare word, which pushes a simple A1 chapter full of Oma, Schlüssel and Bäckerei up to B1, so
# the gate's own level leaves taught words and names out.
TAUGHT_AFTER = 3
# Only where the standards require repetition (A1 and A2). At B1 and up the exemption could only
# lower the level, and more so the longer the book, so a long B2 or C1 drifted towards B1.
TAUGHT_LEVELS = {"A1", "A2"}
# A word is rare below this wordfreq Zipf score. The estimator uses 4.5. At A1 and A2 that makes
# ordinary verb forms rare (trinke, koche, cocino, compro), so a textbook A1 paragraph read A2 in
# both languages; 4.0 reads it A1. From B1 up, 4.0 lowers the rare share so much that a mid-band B2
# chapter reads B1 (the German B2 did), so the estimator's own 4.5 applies there.
COMMON_ZIPF = 4.0  # A1 and A2
COMMON_ZIPF_HIGHER = 4.5  # B1 and up


def _threshold(level: str) -> float:
    return COMMON_ZIPF if level in TAUGHT_LEVELS else COMMON_ZIPF_HIGHER


CAPITALISED_NOUNS = {"de"}  # languages where a capital letter doesn't mean a name


@dataclass
class Result:
    name: str  # chapter file name, or "book"
    words: int
    avg_sentence: float
    max_sentence: int
    estimate: str  # the gate's level: names and taught words left out
    raw_estimate: str  # difficulty.estimate() as it stands
    rare_share: float | None
    reliable: bool
    flags: list[str] = field(default_factory=list)  # sends the chapter back to its writer
    notes: list[str] = field(default_factory=list)  # for the reviewer; doesn't flag
    rarest: list[str] = field(default_factory=list)  # the least common words, for the writer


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
    taught: list[str] = field(default_factory=list)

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
    """Chapter files in reading order (01.json, 02.json ... 10.json; any numbering sorts right)."""

    def key(p: Path):
        return [int(t) if t.isdigit() else t for t in re.split(r"(\d+)", p.stem)]

    # book.json is the edition's manifest (FORMAT.md), not a chapter.
    return sorted((p for p in folder.glob("*.json") if p.name != "book.json"), key=key)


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


def _tokens(sentence: str, base: str, skip: set[str]) -> list[str]:
    """Lower-cased words, leaving out names, taught words and (outside German) capitalised words."""
    out = []
    for i, word in enumerate(words(sentence)):
        for w in word.split("-"):  # "Hamburg-Ottensen" is two names, not one odd word
            low = w.lower()
            if not low or low in skip or not any(c.isalpha() for c in low):
                continue
            if low.endswith("s") and low[:-1] in skip:
                continue  # a name in the genitive: "Neles", "Wellers", "Lisas"
            if i > 0 and w[:1].isupper() and base not in CAPITALISED_NOUNS:
                continue  # mid-sentence capital: most likely a name the outline missed
            out.append(low)
    return out


def taught_words(sentences: list[str], names: list[str], language: str = "") -> list[str]:
    """Uncommon words the book repeats at least TAUGHT_AFTER times, apart from names."""
    known = {part.lower() for n in names for part in n.split()}
    counts: dict[str, int] = {}
    for sentence in sentences:
        for w in words(sentence):
            counts[w.lower()] = counts.get(w.lower(), 0) + 1
    base = language.split("-")[0]
    return sorted(
        w
        for w, c in counts.items()
        if c >= TAUGHT_AFTER
        and w not in known
        and (not base or zipf_frequency(w, base) < COMMON_ZIPF)
    )


def _length_score(avg: float, limits: tuple[int, ...]) -> float:
    """0..4: 0 at or below the A1 limit, i at level i's limit, linear in between (as the estimator)."""
    if avg <= limits[0]:
        return 0.0
    for i in range(1, len(limits)):
        if avg <= limits[i]:
            return i - 1 + (avg - limits[i - 1]) / (limits[i] - limits[i - 1])
    return 4.0


def _adjusted_level(
    sentences: list[str],
    language: str,
    names: list[str],
    taught: list[str],
    threshold: float = COMMON_ZIPF_HIGHER,
) -> tuple[str, float | None, float, list[str]]:
    """The level, rare-word share and average sentence length, with names and taught words left out."""
    lang = get_language(language)
    base = language.split("-")[0]
    lengths = [len(words(s)) for s in sentences if words(s)]
    if not lengths:
        return "", None, 0.0, []
    avg = sum(lengths) / len(lengths)
    limits = tuple(lang.levels[lvl].max_avg_sentence_words for lvl in LEVELS)
    skip = {part.lower() for n in names for part in n.split()}
    tokens = [t for s in sentences for t in _tokens(s, base, skip)]
    known = set(taught)  # taught words stay in the count, as known words
    rare_tokens = [t for t in tokens if t not in known and zipf_frequency(t, base) < threshold]
    share = len(rare_tokens) / max(1, len(tokens))
    rare_score = min(4.0, max(0.0, (share - 0.05) / 0.04))  # 5% -> A1, 21%+ -> C1, as the estimator
    score = (_length_score(avg, limits) + rare_score) / 2
    counts: dict[str, int] = {}
    for t in rare_tokens:
        counts[t] = counts.get(t, 0) + 1
    rarest = sorted(counts, key=lambda w: (zipf_frequency(w, base), -counts[w]))[:12]
    # Half up (2.5 is B2), not Python's round-half-to-even.
    return LEVELS[min(4, int(score + 0.5))], share, avg, rarest


def _measure(
    name: str,
    sentences: list[str],
    language: str,
    level: str,
    names: list[str],
    taught: list[str] = (),
) -> Result:
    guide = get_language(language).levels[level]
    # Names are left out of the vocabulary count when the estimator supports it.
    if _TAKES_NAMES:
        est, detail = estimate(sentences, language, names)
    else:
        est, detail = estimate(sentences, language)
    lengths = [len(s.split()) for s in sentences] or [0]
    level_now, share, avg, rarest = _adjusted_level(
        sentences, language, names, list(taught), _threshold(level)
    )
    r = Result(
        name=name,
        words=int(detail.get("words", 0)),
        avg_sentence=round(avg, 1),
        max_sentence=max(lengths),
        estimate=level_now,
        raw_estimate=est,
        rare_share=round(share, 3) if share is not None else None,
        reliable=bool(detail.get("reliable", False)),
        rarest=rarest,
    )
    est = level_now
    if r.avg_sentence > guide.max_avg_sentence_words:
        r.flags.append(
            f"sentences too long: {r.avg_sentence} > {guide.max_avg_sentence_words} words on average"
        )
    low, high, target = LENGTH[level]
    if name == "book":
        if r.words < SHORT * target:
            r.flags.append(
                f"book too short: {r.words} words, the target for {level} is about {target}"
            )
    elif r.words < SHORT * low:
        r.flags.append(f"chapter too short: {r.words} words, {level} chapters are {low} to {high}")
    elif r.words > 1.25 * high:
        r.notes.append(f"chapter long: {r.words} words, {level} chapters are {low} to {high}")
    if level in CHECK_LOW and r.avg_sentence < BAND_LOW[level]:
        r.flags.append(
            f"sentences too short for {level}: {r.avg_sentence} < {BAND_LOW[level]} words on average"
        )
    if est and r.reliable:
        gap = LEVELS.index(est) - LEVELS.index(level)
        length_ok = not any("too long" in f for f in r.flags)
        if gap >= 2 or (gap == 1 and not length_ok):
            r.flags.append(f"reads harder than {level}: estimated {est}")
        elif gap == 1:
            r.notes.append(
                f"vocabulary nearer {est} than {level}: reviewer to check the rarest words"
            )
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
    chapters: list[tuple[str, list[str]]] = []
    for f in files:
        try:
            chapters.append((f.name, chapter_sentences(f)))
        except (json.JSONDecodeError, KeyError, TypeError, AttributeError) as e:
            report.problems.append(f"{f.name}: can't read ({e})")
    everything = [s for _, sentences in chapters for s in sentences]
    # Taught words are counted over the whole book: a word taught in chapter 1 is known in chapter 3.
    report.taught = (
        taught_words(everything, report.names, language) if level in TAUGHT_LEVELS else []
    )
    for name, sentences in chapters:
        report.chapters.append(
            _measure(name, sentences, language, level, report.names, report.taught)
        )
    if everything:
        report.book = _measure("book", everything, language, level, report.names, report.taught)
    return report


def all_books(library: Path = LIBRARY) -> list[Path]:
    return sorted(p for p in library.glob("*/*/*") if p.is_dir() and p.parent.name in LEVELS)


def _print(report: BookReport) -> None:
    print(
        f"\n{report.language} {report.level} {report.slug}: {'FLAGGED' if report.flagged else 'passes'}"
    )
    for p in report.problems:
        print(f"  ! {p}")
    if report.taught:
        more = " ..." if len(report.taught) > 30 else ""
        print(
            f"  taught by repetition (not counted as rare): {', '.join(report.taught[:30])}{more}"
        )
    rows = [*report.chapters, *([report.book] if report.book else [])]
    for r in rows:
        rare = f"{r.rare_share:.1%}" if r.rare_share is not None else "n/a"
        trust = "" if r.reliable else " (too short to trust)"
        print(
            f"  {r.name:<22} {r.words:>6} words  avg {r.avg_sentence:>5} (longest {r.max_sentence:>3})"
            f"  rare {rare:>6}  level {r.estimate or '?'} (raw estimate {r.raw_estimate or '?'}){trust}"
        )
        for flag in r.flags:
            print(f"      ! {flag}")
        for note in r.notes:
            print(f"      note: {note}")
        if (r.flags or r.notes) and r.rarest:
            print(f"      rarest words: {', '.join(r.rarest)}")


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
