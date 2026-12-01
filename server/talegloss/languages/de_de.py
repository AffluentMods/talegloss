from talegloss.languages.base import Language, LevelGuide

GERMAN = Language(
    code="de-DE",
    name="German (Germany)",
    native_name="Deutsch (Deutschland)",
    region="Germany",
    tts_locale="de-DE",
    speech_name="German",
    espeak="de",
    whisper="de",
    catalog="de",
    tutor_guidance=(
        "The learner studies Standard German (Hochdeutsch) as used in Germany. Use idiomatic, "
        "natural German, not word-for-word translations of English. When explaining, cover gender "
        "and plural of nouns, case and the reason for it, separable verbs, word order (verb second, "
        "verb final in subordinate clauses) and the du/Sie distinction. Mark colloquial usage "
        "(umgangssprachlich) and regional variants (Austrian, Swiss, southern German) as such "
        "rather than presenting them as the standard."
    ),
    levels={
        "A1": LevelGuide(
            8,
            ("Präsens",),
            20,
            2,
            "Short main clauses, concrete words, present tense, lots of pictures.",
        ),
        "A2": LevelGuide(
            11,
            ("Präsens", "Perfekt", "Modalverben"),
            30,
            4,
            "Everyday situations, Perfekt for the past, simple subordinate clauses.",
        ),
        "B1": LevelGuide(
            15,
            ("Präsens", "Perfekt", "Präteritum", "Futur I", "Konjunktiv II"),
            40,
            8,
            "Longer passages, subordinate clauses, common idioms.",
        ),
        "B2": LevelGuide(
            19,
            ("all indicative", "Konjunktiv I und II", "Passiv"),
            50,
            None,
            "Complex plots, idioms, nominal style in places.",
        ),
        "C1": LevelGuide(24, ("all",), 60, None, "Literary language, minimal support."),
    },
)
