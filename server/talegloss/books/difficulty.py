"""Estimates a CEFR level from the text itself, not from a label.

Two measurable signals: average sentence length, and how much of the running text is outside the
most frequent words of the language (word frequencies from the wordfreq project). Proper names are
ignored. The thresholds are a heuristic calibrated to graded readers; results are reported as an
estimate and need a reasonable amount of text to mean anything.
"""

import math
from collections.abc import Iterable
from functools import lru_cache
from statistics import mean

import langcodes
from wordfreq import get_frequency_dict
from wordfreq.preprocess import preprocess_text

from talegloss.books.segment import words

# Zipf 4.0 is roughly the 10,000th most common word; 5.0 roughly the 1,000th.
_COMMON = 4.5
_LEVELS = ["A1", "A2", "B1", "B2", "C1"]
MIN_WORDS = 150  # below this, the estimate is too noisy to act on
# wordfreq can only tokenize these with optional native packages (MeCab, jieba), and our own word
# split doesn't match the heuristic for them (Chinese and Japanese per character, Korean with its
# particles attached), so their estimate is shown but never treated as reliable.
_UNRELIABLE = {"ja", "zh", "ko"}


@lru_cache(maxsize=16)
def _table(base: str) -> dict[str, float]:
    try:
        return get_frequency_dict(base)
    except LookupError:
        return {}


def zipf(word: str, base: str) -> float:
    """Zipf frequency of one already-split word, looked up directly in wordfreq's table, so no
    tokenizer (and none of its optional dependencies) is needed for any language."""
    try:
        key = preprocess_text(word, langcodes.Language.get(base))
    except Exception:
        key = word.casefold()
    freq = _table(base).get(key, 0.0)
    return round(math.log10(freq) + 9, 2) if freq > 0 else 0.0


def _content_tokens(sentence: str, base: str, names: set[str]) -> list[str]:
    """Lower-cased words, skipping proper names (capitalised words inside a sentence outside German, and a
    capitalised first word the language doesn't know in lower case)."""
    out = []
    for i, w in enumerate(words(sentence)):
        if w.casefold() in names:
            continue
        if w[:1].isupper():
            if i > 0 and base != "de":
                continue
            if zipf(w.lower(), base) == 0:
                continue
        out.append(w.lower())
    return out


def estimate(sentences: list[str], language: str, names: Iterable[str] = ()) -> tuple[str, dict]:
    base = language.split("-")[0]
    sample = sentences[:4000]
    lengths = [len(words(s)) for s in sample if words(s)]
    if not lengths:
        return "", {}
    proper_names = {part.casefold() for name in names for part in words(name)}
    tokens = [t for s in sample for t in _content_tokens(s, base, proper_names)]
    distinct = set(tokens)
    rare_types = {w for w in distinct if zipf(w, base) < _COMMON}
    # Share of running words that are rare: stable as a book gets longer, unlike a share of types.
    rare_share = sum(1 for w in tokens if w in rare_types) / max(1, len(tokens))
    avg_len = mean(lengths)

    # Score each signal on 0..4 and average.
    len_score = min(4.0, max(0.0, (avg_len - 7) / 4))  # 7 words -> A1, 23+ -> C1
    rare_score = min(4.0, max(0.0, (rare_share - 0.05) / 0.04))  # 5% -> A1, 21%+ -> C1
    score = (len_score + rare_score) / 2
    # Where the heuristic doesn't fit the language, a level label would mislead: leave it out.
    level = "" if base in _UNRELIABLE else _LEVELS[min(4, int(round(score)))]
    return level, {
        "avg_sentence_words": round(avg_len, 1),
        "rare_word_share": round(rare_share, 3),
        "distinct_words": len(distinct),
        "words": sum(lengths),
        "reliable": sum(lengths) >= MIN_WORDS and base not in _UNRELIABLE,
        "method": "heuristic",
    }
