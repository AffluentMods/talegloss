"""Sentence and word segmentation for Spanish and German."""

import re
import warnings

with warnings.catch_warnings():
    warnings.simplefilter("ignore", SyntaxWarning)  # pysbd ships regexes with invalid escapes
    import pysbd

# Abbreviations that end with a period but do not end a sentence. pysbd misses some of these.
_ABBREVIATIONS = {
    "es": {
        "sr",
        "sra",
        "srta",
        "sres",
        "dr",
        "dra",
        "lic",
        "ing",
        "arq",
        "prof",
        "profa",
        "ud",
        "uds",
        "vd",
        "vds",
        "dn",
        "dña",
        "sta",
        "sto",
        "pág",
        "págs",
        "núm",
        "no",
        "tel",
        "av",
        "avda",
        "col",
        "etc",
        "aprox",
        "p. ej",
        "ej",
        "cía",
        "gral",
        "cap",
    },
    "de": {
        "z. b",
        "z.b",
        "u. a",
        "u.a",
        "d. h",
        "d.h",
        "usw",
        "bzw",
        "ca",
        "dr",
        "prof",
        "hr",
        "fr",
        "nr",
        "str",
        "vgl",
        "evtl",
        "ggf",
        "inkl",
        "bspw",
        "s",
        "st",
        "mio",
        "mrd",
        "abs",
        "jh",
        "jhd",
        "geb",
        "gest",
        "sog",
        "z",
        "u",
        "d",
    },
}

_segmenters: dict[str, pysbd.Segmenter] = {}


def _base(language: str) -> str:
    return language.split("-")[0].lower()


def _segmenter(language: str) -> pysbd.Segmenter:
    base = _base(language)
    if base not in _segmenters:
        _segmenters[base] = pysbd.Segmenter(
            language=base if base in ("es", "de") else "en", clean=False
        )
    return _segmenters[base]


def _ends_with_abbreviation(fragment: str, language: str) -> bool:
    text = fragment.rstrip()
    if not text.endswith("."):
        return False
    words = text[:-1].split()
    if not words:
        return False
    last = words[-1].lower().lstrip("(«\"'¿¡")
    two = " ".join(w.lower() for w in words[-2:])
    abbrs = _ABBREVIATIONS.get(_base(language), set())
    # Single capital letters ("J. García") are initials, not sentence ends.
    return last in abbrs or two in abbrs or (len(last) == 1 and last.isalpha())


def split_sentences(text: str, language: str) -> list[str]:
    text = " ".join(text.split())
    if not text:
        return []
    parts = [p.strip() for p in _segmenter(language).segment(text) if p.strip()]
    merged: list[str] = []
    for part in parts:
        if merged and _ends_with_abbreviation(merged[-1], language):
            merged[-1] = f"{merged[-1]} {part}"
        else:
            merged.append(part)
    return merged


_WORD = re.compile(r"[^\W\d_]+(?:['’-][^\W\d_]+)*", re.UNICODE)


def words(text: str) -> list[str]:
    return _WORD.findall(text)


def word_count(text: str) -> int:
    return len(words(text))
