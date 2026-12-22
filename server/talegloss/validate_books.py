"""Validate curated library editions before they are loaded into a database."""

import argparse
import json
import re
import sys
import unicodedata
from dataclasses import dataclass
from pathlib import Path
from typing import Annotated

from pydantic import BaseModel, ConfigDict, Field, StringConstraints, ValidationError

from talegloss.books.model import ChapterContent, Sentence, sentence_id
from talegloss.languages import get_language

LIBRARY = Path(__file__).with_name("library")
LEVELS = ("A1", "A2", "B1", "B2", "C1")
Title = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=300)]
BAD_TEXT = re.compile(r"[\u2013\u2014\ufffd]|[\u00c2\u00c3][\u0080-\u00bf\u00a0-\u00ff]|â[€‚][^\s]")


class ChapterSpec(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True)

    title: Title
    sentence_count: int = Field(gt=0)


class CastMember(BaseModel):
    """A speaking character: the name used in the text, and how the voice should sound."""

    model_config = ConfigDict(extra="forbid", strict=True)

    name: Title
    voice: str = Field(min_length=20, max_length=400)


class Manifest(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True)

    title: Title
    author: str = Field(default="", max_length=300)
    description: str = ""
    chapters: list[ChapterSpec] = Field(min_length=1)
    cast: list[CastMember] = []


@dataclass(frozen=True)
class Edition:
    language: str
    level: str
    slug: str
    manifest: Manifest
    chapters: list[ChapterContent]
    # cover.webp beside book.json, when the edition has one.
    cover: Path | None = None


class LibraryError(ValueError):
    pass


def _unique_keys(pairs: list[tuple[str, object]]) -> dict:
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError(f"duplicate JSON key {key!r}")
        result[key] = value
    return result


def validate_text(value: object) -> None:
    if isinstance(value, str):
        if (
            BAD_TEXT.search(value)
            or not unicodedata.is_normalized("NFC", value)
            or any(unicodedata.category(c) in {"Cc", "Cs"} and c not in "\t\n\r" for c in value)
        ):
            raise ValueError("disallowed dash, damaged text, or non-NFC Unicode")
    elif isinstance(value, list):
        for item in value:
            validate_text(item)
    elif isinstance(value, dict):
        for key, item in value.items():
            validate_text(key)
            validate_text(item)


def _load(path: Path) -> dict:
    try:
        data = json.loads(path.read_text(encoding="utf-8"), object_pairs_hook=_unique_keys)
        validate_text(data)
        return data
    except (OSError, ValueError) as exc:
        raise LibraryError(f"{path}: {exc}") from exc


def _check_chapter(content: ChapterContent, spec: ChapterSpec, index: int) -> None:
    if content.sentence_count() != spec.sentence_count:
        raise ValueError(
            f"expected {spec.sentence_count} sentences, found {content.sentence_count()}"
        )
    for pi, paragraph in enumerate(content.paragraphs):
        pid = f"c{index}p{pi}"
        if paragraph.id != pid or not paragraph.sentences:
            raise ValueError(f"expected nonempty paragraph {pid}")
        if paragraph.kind == "image" or paragraph.image_key:
            raise ValueError(f"{pid}: bundled editions support text and headings only")
        for si, sentence in enumerate(paragraph.sentences):
            sid = sentence_id(index, pi, si)
            if sentence.id != sid or not sentence.text.strip() or not sentence.translation.strip():
                raise ValueError(
                    f"{sid}: expected a matching ID, source text and English translation"
                )
            validate_sentence_glosses(sentence)


def validate_sentence_glosses(sentence: Sentence) -> None:
    validate_text(sentence.model_dump())
    if not sentence.translation.strip():
        raise ValueError(f"{sentence.id}: expected English translation")
    for gloss in [*sentence.words, *sentence.expressions]:
        if (
            not gloss.text
            or gloss.text != gloss.text.strip()
            or not gloss.meaning.strip()
            or gloss.text not in sentence.text
        ):
            raise ValueError(f"{sentence.id}: invalid gloss for {gloss.text!r}")


def load_edition(directory: Path) -> Edition:
    language, level, slug = directory.parent.parent.name, directory.parent.name, directory.name
    if (
        get_language(language) is None
        or level not in LEVELS
        or not re.fullmatch(r"[a-z0-9]+(?:-[a-z0-9]+)*", slug)
    ):
        raise LibraryError(f"{directory}: expected a supported language, level and lowercase slug")

    path = directory / "book.json"
    try:
        manifest = Manifest.model_validate(_load(path))
        filenames = [f"{i + 1:02d}.json" for i in range(len(manifest.chapters))]
        if {p.name for p in directory.glob("*.json")} != {"book.json", *filenames}:
            raise LibraryError(
                f"{directory}: expected book.json and chapters {', '.join(filenames)}"
            )
        chapters = []
        for index, (filename, spec) in enumerate(zip(filenames, manifest.chapters, strict=True)):
            path = directory / filename
            chapter = ChapterContent.model_validate(_load(path), extra="forbid", strict=True)
            _check_chapter(chapter, spec, index)
            chapters.append(chapter)
    except LibraryError:
        raise
    except (ValidationError, ValueError) as exc:
        raise LibraryError(f"{path}: {exc}") from exc
    cover = directory / "cover.webp"
    if cover.is_file():
        head = cover.read_bytes()[:12]
        if head[:4] != b"RIFF" or head[8:12] != b"WEBP":
            raise LibraryError(f"{cover}: expected a WebP image")
    return Edition(language, level, slug, manifest, chapters, cover if cover.is_file() else None)


def load_library(root: Path) -> list[Edition]:
    directories = sorted({path.parent for path in root.glob("*/*/*/*.json")})
    if not directories:
        raise LibraryError(f"{root}: no edition JSON found")
    return [load_edition(directory) for directory in directories]


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--library", type=Path, default=LIBRARY)
    parser.add_argument(
        "--edition", type=Path, help="Validate only this language/level/slug directory"
    )
    args = parser.parse_args()
    try:
        editions = [load_edition(args.edition)] if args.edition else load_library(args.library)
    except LibraryError as exc:
        print(exc, file=sys.stderr)
        return 1
    for edition in editions:
        print(
            f"{edition.language}/{edition.level}/{edition.slug}: {len(edition.chapters)} chapters"
        )
    return 0


if __name__ == "__main__":
    sys.exit(main())
