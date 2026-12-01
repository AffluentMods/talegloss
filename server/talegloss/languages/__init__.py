"""Supported target languages.

Each language is a data definition, not code. Adding a language means adding a module here
and registering it in LANGUAGES; nothing else should branch on a language code.
"""

from talegloss.languages.base import CEFR_LEVELS, Language
from talegloss.languages.de_de import GERMAN
from talegloss.languages.es_mx import MEXICAN_SPANISH

LANGUAGES: dict[str, Language] = {lang.code: lang for lang in (MEXICAN_SPANISH, GERMAN)}


def get_language(code: str) -> Language | None:
    return LANGUAGES.get(code)


__all__ = ["CEFR_LEVELS", "LANGUAGES", "Language", "get_language"]
