"""Narrator voices. Kept free of server dependencies so the GPU worker can import it.

"instruct" is a voice-design description for the text-to-speech model.
"""

from talegloss.languages import LANGUAGES


def _pair(f_key, f_label, f_desc, m_key, m_label, m_desc) -> dict[str, dict]:
    return {
        f_key: {"label": f_label, "instruct": f_desc},
        m_key: {"label": m_label, "instruct": m_desc},
    }


NARRATORS: dict[str, dict[str, dict]] = {
    "es-MX": _pair(
        "lucia",
        "Lucía",
        "A warm, clear female narrator in her thirties from Mexico City, natural Mexican "
        "Spanish accent, calm storytelling pace, friendly and expressive.",
        "mateo",
        "Mateo",
        "A relaxed male narrator in his forties from Guadalajara, Mexico, natural Mexican "
        "Spanish accent, deep warm voice, steady storytelling pace.",
    ),
    "es-ES": _pair(
        "carmen",
        "Carmen",
        "A bright, clear female narrator in her thirties from Madrid, natural Castilian Spanish "
        "accent with distinción, lively but calm storytelling pace.",
        "javier",
        "Javier",
        "A warm male narrator in his forties from Madrid, natural Castilian Spanish accent, "
        "rich voice, steady audiobook pace.",
    ),
    "de-DE": _pair(
        "anna",
        "Anna",
        "A clear, friendly female narrator in her thirties speaking standard German "
        "(Hochdeutsch) without regional accent, calm audiobook pace.",
        "jonas",
        "Jonas",
        "A calm male narrator in his forties speaking standard German (Hochdeutsch), warm "
        "voice, measured audiobook pace.",
    ),
    "fr-FR": _pair(
        "camille",
        "Camille",
        "A soft, clear female narrator in her thirties from Paris, standard French accent, "
        "gentle and expressive storytelling pace.",
        "julien",
        "Julien",
        "A warm male narrator in his forties, standard Parisian French, calm deep voice, "
        "measured audiobook pace.",
    ),
    "it-IT": _pair(
        "giulia",
        "Giulia",
        "A warm, clear female narrator in her thirties speaking standard Italian with a light "
        "northern accent, expressive and melodic storytelling pace.",
        "marco",
        "Marco",
        "A friendly male narrator in his forties speaking standard Italian, warm voice, steady "
        "audiobook pace.",
    ),
    "pt-BR": _pair(
        "beatriz",
        "Beatriz",
        "A warm, cheerful female narrator in her thirties from São Paulo, natural Brazilian "
        "Portuguese accent, relaxed storytelling pace.",
        "rafael",
        "Rafael",
        "A calm male narrator in his forties from Rio de Janeiro, natural Brazilian Portuguese "
        "accent, warm voice, steady audiobook pace.",
    ),
    "ru-RU": _pair(
        "olga",
        "Olga",
        "A clear, kind female narrator in her thirties speaking standard Moscow Russian, calm "
        "storytelling pace, careful pronunciation.",
        "dmitri",
        "Dmitri",
        "A deep, calm male narrator in his forties speaking standard Russian, measured "
        "audiobook pace.",
    ),
    "ja-JP": _pair(
        "yui",
        "Yui",
        "A gentle, clear female narrator in her twenties speaking standard Tokyo Japanese, "
        "soft and friendly storytelling pace.",
        "haruto",
        "Haruto",
        "A calm male narrator in his thirties speaking standard Japanese, warm voice, measured "
        "audiobook pace.",
    ),
    "ko-KR": _pair(
        "jiwoo",
        "Jiwoo",
        "A bright, clear female narrator in her twenties speaking standard Seoul Korean, "
        "friendly storytelling pace.",
        "minjun",
        "Minjun",
        "A calm male narrator in his thirties speaking standard Seoul Korean, warm voice, "
        "steady audiobook pace.",
    ),
    "zh-CN": _pair(
        "xiaomei",
        "Xiaomei",
        "A clear, gentle female narrator in her twenties speaking standard Mandarin "
        "(Putonghua), precise tones, calm storytelling pace.",
        "haoran",
        "Haoran",
        "A warm male narrator in his thirties speaking standard Mandarin, clear tones, "
        "measured audiobook pace.",
    ),
}

# Language name the text-to-speech model expects, by language code.
LANGUAGE_NAMES = {code: lang.speech_name for code, lang in LANGUAGES.items() if lang.speech_name}
