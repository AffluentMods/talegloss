"""Words worth keeping from a chapter, for books that come without a study section.

Picks from the chapter's own glosses: words a learner at the book's level is unlikely to know yet
but will meet again, preferring the ones the chapter repeats.
"""

from collections import Counter

from talegloss.books.difficulty import zipf
from talegloss.books.model import ChapterContent, Sentence

LIMIT = 6
MAX_EXPRESSIONS = 2
# Zipf bands worth learning at each level: rare enough to be new, common enough to be useful.
_BANDS = {
    "A1": (3.6, 5.2),
    "A2": (3.4, 4.9),
    "B1": (3.1, 4.6),
    "B2": (2.8, 4.3),
    "C1": (2.4, 4.0),
}


def _entry(term: str, meaning: str, s: Sentence) -> dict:
    return {
        "term": term,
        "meaning": meaning,
        "note": "",
        "context": s.text,
        "context_translation": s.translation,
    }


def key_words(content: ChapterContent, language: str, level: str) -> list[dict]:
    base = language.split("-")[0]
    low, high = _BANDS.get(level, _BANDS["B1"])
    middle = (low + high) / 2
    keep_capitals = base == "de"
    seen: dict[str, tuple[str, str, Sentence]] = {}
    count: Counter[str] = Counter()
    expressions: dict[str, tuple[str, str, Sentence]] = {}
    for p in content.paragraphs:
        for s in p.sentences:
            for w in s.words:
                # A meaning in brackets explains a word's part in a phrase; it is no card on its own.
                if not w.meaning or w.meaning.startswith("(") or len(w.text) < 3:
                    continue
                # Outside German a capital inside a sentence is a name.
                first = s.text.lstrip("¡¿“„‘‚\"' ").startswith(w.text)
                if w.text[:1].isupper() and not keep_capitals:
                    if not first:
                        continue
                    key = w.text.lower()
                else:
                    key = w.text
                # A German word at the start of a sentence may only be capitalised there.
                if keep_capitals and first and key.lower() in seen:
                    key = key.lower()
                count[key] += 1
                seen.setdefault(key, (key, w.meaning, s))
            for e in s.expressions:
                if e.meaning and " " in e.text and len(e.text) <= 40:
                    expressions.setdefault(e.text.casefold(), (e.text, e.meaning, s))
    ranked = sorted(
        (k for k in seen if low <= zipf(k, base) <= high),
        key=lambda k: (-min(count[k], 4), abs(zipf(k, base) - middle), k),
    )
    picked = [_entry(*expressions[k]) for k in list(expressions)[:MAX_EXPRESSIONS]]
    meanings = {e["meaning"].casefold() for e in picked}
    for k in ranked:
        if len(picked) >= LIMIT:
            break
        term, meaning, s = seen[k]
        # Two forms of one word usually share a meaning; keep the first.
        if meaning.casefold() in meanings or any(term in e["term"].split() for e in picked):
            continue
        meanings.add(meaning.casefold())
        picked.append(_entry(term, meaning, s))
    return picked
