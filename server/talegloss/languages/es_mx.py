from talegloss.languages.base import Language, LevelGuide

MEXICAN_SPANISH = Language(
    code="es-MX",
    name="Spanish (Mexico)",
    native_name="Español (México)",
    region="Mexico",
    tts_locale="es-MX",
    speech_name="Spanish",
    espeak="es-419",
    whisper="es",
    catalog="es",
    tutor_guidance=(
        "The learner studies Mexican Spanish as spoken in Mexico today, not generic or Peninsular "
        "Spanish. Use Mexican vocabulary and usage by default (carro, celular, platicar, ¿mande?, "
        "ahorita, ustedes for plural you; no vosotros). When explaining an expression, say whether "
        "it is natural in Mexico, how common it is, its register (formal, neutral, casual, slang, "
        "vulgar) and its tone (friendly, affectionate, teasing, flirtatious, rude). Distinguish "
        "Mexico-wide usage from regional (for example norteño or chilango) and from slang that is "
        "not Mexican at all. Flag words that are harmless elsewhere but loaded in Mexico, and the "
        "reverse. Treat güey/wey, no manches, qué padre, está cañón, ¿qué onda? and similar as "
        "everyday speech to explain accurately, not to avoid."
    ),
    levels={
        "A1": LevelGuide(
            8,
            ("presente",),
            20,
            2,
            "Short sentences, concrete everyday words, present tense, lots of pictures.",
        ),
        "A2": LevelGuide(
            11,
            ("presente", "pretérito", "imperfecto for the scene", "ir a + infinitivo"),
            30,
            4,
            "Everyday situations, more dialogue, common past and near future.",
        ),
        "B1": LevelGuide(
            15,
            ("presente", "pretérito", "imperfecto", "futuro", "presente de subjuntivo"),
            40,
            8,
            "Longer passages, natural dialogue, some idioms.",
        ),
        "B2": LevelGuide(
            19,
            ("all indicative", "subjuntivo presente e imperfecto", "condicional"),
            50,
            None,
            "Complex plots, idioms, natural regional expressions.",
        ),
        "C1": LevelGuide(
            24, ("all",), 60, None, "Literary language, cultural references, minimal support."
        ),
    },
)
