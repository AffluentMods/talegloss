"""Supported target languages.

Each language is a data definition, not code. Adding a language means adding a definition and
registering it in LANGUAGES; nothing else should branch on a language code.
"""

from talegloss.languages.base import CEFR_LEVELS, Language
from talegloss.languages.de_de import GERMAN
from talegloss.languages.es_mx import MEXICAN_SPANISH
from talegloss.languages.more import MORE

LANGUAGES: dict[str, Language] = {lang.code: lang for lang in (MEXICAN_SPANISH, GERMAN, *MORE)}


def get_language(code: str) -> Language | None:
    return LANGUAGES.get(code)


def for_base(base: str, prefer: str | None = None) -> Language | None:
    """The language for a bare code like 'es', preferring the given variant when it matches."""
    if prefer and prefer in LANGUAGES and LANGUAGES[prefer].base == base:
        return LANGUAGES[prefer]
    return next((lang for lang in LANGUAGES.values() if lang.base == base), None)


__all__ = ["CEFR_LEVELS", "LANGUAGES", "Language", "for_base", "get_language"]
