"""Narrator voices. Kept free of server dependencies so the GPU worker can import it.

"instruct" is a voice-design description for the text-to-speech model.
"""

NARRATORS: dict[str, dict[str, dict]] = {
    "es-MX": {
        "lucia": {
            "label": "Lucía",
            "instruct": "A warm, clear female narrator in her thirties from Mexico City, natural Mexican "
            "Spanish accent, calm storytelling pace, friendly and expressive.",
        },
        "mateo": {
            "label": "Mateo",
            "instruct": "A relaxed male narrator in his forties from Guadalajara, Mexico, natural Mexican "
            "Spanish accent, deep warm voice, steady storytelling pace.",
        },
    },
    "de-DE": {
        "anna": {
            "label": "Anna",
            "instruct": "A clear, friendly female narrator in her thirties speaking standard German "
            "(Hochdeutsch) without regional accent, calm audiobook pace.",
        },
        "jonas": {
            "label": "Jonas",
            "instruct": "A calm male narrator in his forties speaking standard German (Hochdeutsch), warm "
            "voice, measured audiobook pace.",
        },
    },
}

LANGUAGE_NAMES = {"es-MX": "Spanish", "de-DE": "German"}
