"""Sentence and word segmentation for every supported language."""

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

_ABBREVIATIONS["fr"] = {
    "m",
    "mme",
    "mlle",
    "dr",
    "pr",
    "st",
    "ste",
    "etc",
    "env",
    "cf",
    "p",
    "av",
    "bd",
    "n°",
}
_ABBREVIATIONS["it"] = {
    "sig",
    "sigg",
    "dott",
    "dott.ssa",
    "prof",
    "ing",
    "avv",
    "geom",
    "ecc",
    "pag",
    "es",
    "n",
    "s",
    "v",
}
_ABBREVIATIONS["pt"] = {
    "sr",
    "sra",
    "srta",
    "dr",
    "dra",
    "prof",
    "profa",
    "av",
    "etc",
    "pág",
    "n",
    "ex",
    "vs",
}
_ABBREVIATIONS["ru"] = {
    "г",
    "гг",
    "т",
    "д",
    "др",
    "пр",
    "см",
    "ул",
    "им",
    "тыс",
    "млн",
    "руб",
    "с",
    "стр",
    "т. е",
    "т. д",
    "т. п",
}

# pysbd has no Portuguese or Korean rules; these are the closest that do the right thing.
_PYSBD = {
    "es": "es",
    "de": "de",
    "fr": "fr",
    "it": "it",
    "ru": "ru",
    "ja": "ja",
    "zh": "zh",
    "pt": "es",
}

_segmenters: dict[str, pysbd.Segmenter] = {}


def _base(language: str) -> str:
    return language.split("-")[0].lower()


def _segmenter(language: str) -> pysbd.Segmenter:
    base = _base(language)
    if base not in _segmenters:
        _segmenters[base] = pysbd.Segmenter(language=_PYSBD.get(base, "en"), clean=False)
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


PIECE = 2000  # characters; the segmenter's time grows with the square of the length
_SENTENCE_END = re.compile(r"[.!?…][\"'”’»)\]]*\s|[。！？][」』”’）]*")


def pieces(text: str, size: int = PIECE) -> list[str]:
    """Cuts a long text at sentence ends (or spaces, or anywhere if it has neither)."""
    out: list[str] = []
    start = 0
    while len(text) - start > size:
        window = text[start : start + size]
        ends = [m.end() for m in _SENTENCE_END.finditer(window)]
        cut = ends[-1] if ends else window.rfind(" ") + 1 or size
        out.append(window[:cut].strip())
        start += cut
    out.append(text[start:].strip())
    return [p for p in out if p]


def split_sentences(text: str, language: str) -> list[str]:
    text = " ".join(text.split())
    if not text:
        return []
    segment = _segmenter(language).segment
    parts = [s.strip() for piece in pieces(text) for s in segment(piece) if s.strip()]
    merged: list[str] = []
    for part in parts:
        if merged and _ends_with_abbreviation(merged[-1], language):
            merged[-1] = f"{merged[-1]} {part}"
        else:
            merged.append(part)
    return merged


# Han characters and kana are written without spaces, so each counts as one unit there;
# everything else is split into words as usual.
_CJK = "぀-ヿ㐀-䶿一-鿿豈-﫿ㇰ-ㇿ"  # kana, Han
_WORD = re.compile(
    rf"[{_CJK}]|(?:(?![{_CJK}])[^\W\d_])+(?:['’-](?:(?![{_CJK}])[^\W\d_])+)*", re.UNICODE
)


def words(text: str) -> list[str]:
    return _WORD.findall(text)


def is_unspaced(text: str) -> bool:
    """Mostly Chinese or Japanese script."""
    letters = [c for c in text if c.isalpha()]
    if not letters:
        return False
    cjk = sum(1 for c in letters if re.match(f"[{_CJK}]", c))
    return cjk / len(letters) > 0.5


def word_count(text: str) -> int:
    return len(words(text))
