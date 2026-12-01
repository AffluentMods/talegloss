"""The other supported languages. Each is data only; nothing else branches on a language code."""

from talegloss.languages.base import Language, LevelGuide


def _guides(
    a1: tuple, a2: tuple, b1: tuple, b2: tuple, c1: tuple, lengths=(8, 11, 15, 19, 24)
) -> dict:
    notes = (
        "Short sentences, concrete everyday words, lots of pictures.",
        "Everyday situations, more dialogue, common past and future.",
        "Longer passages, natural dialogue, some idioms.",
        "Complex plots, idioms, natural regional expressions.",
        "Literary language, cultural references, minimal support.",
    )
    pics = (2, 4, 8, None, None)
    new = (20, 30, 40, 50, 60)
    return {
        lvl: LevelGuide(lengths[i], structures, new[i], pics[i], notes[i])
        for i, (lvl, structures) in enumerate(
            zip(("A1", "A2", "B1", "B2", "C1"), (a1, a2, b1, b2, c1), strict=True)
        )
    }


PENINSULAR_SPANISH = Language(
    code="es-ES",
    name="Spanish (Spain)",
    native_name="Español (España)",
    region="Spain",
    tts_locale="es-ES",
    speech_name="Spanish",
    espeak="es",
    whisper="es",
    catalog="es",
    tutor_guidance=(
        "The learner studies Spanish as spoken in Spain (castellano peninsular). Use vosotros for "
        "plural informal you, Peninsular vocabulary (coche, móvil, ordenador, zumo, vale) and the "
        "distinción between c/z and s. Explain register and tone, and mark slang (tío/tía, guay, "
        "mola, flipar, currar) and regional forms (Andalusian, Canarian) as such. Point out where "
        "Latin American usage differs when it would confuse the learner."
    ),
    levels=_guides(
        ("presente",),
        ("presente", "pretérito perfecto", "pretérito indefinido", "ir a + infinitivo"),
        ("imperfecto", "futuro", "presente de subjuntivo"),
        ("subjuntivo imperfecto", "condicional"),
        ("all",),
    ),
)

FRENCH = Language(
    code="fr-FR",
    name="French (France)",
    native_name="Français (France)",
    region="France",
    tts_locale="fr-FR",
    speech_name="French",
    espeak="fr-fr",
    whisper="fr",
    catalog="fr",
    tutor_guidance=(
        "The learner studies French as spoken in France. Explain tu/vous, gender and agreement, "
        "liaison and elision, and the gap between written and spoken French (dropped ne in "
        "negation, on for nous, informal questions). Mark familier and argot (bouffe, boulot, "
        "mec, kiffer, verlan such as relou, chelou) and Québec or Belgian usage as such."
    ),
    levels=_guides(
        ("présent",),
        ("présent", "passé composé", "futur proche"),
        ("imparfait", "futur simple", "subjonctif présent"),
        ("conditionnel", "plus-que-parfait", "subjonctif"),
        ("all, including passé simple in narration",),
    ),
)

ITALIAN = Language(
    code="it-IT",
    name="Italian",
    native_name="Italiano",
    region="Italy",
    tts_locale="it-IT",
    speech_name="Italian",
    espeak="it",
    whisper="it",
    catalog="it",
    tutor_guidance=(
        "The learner studies standard Italian as spoken in Italy. Explain tu/Lei, gender and "
        "agreement, articles and articulated prepositions, and double consonants. Mark colloquial "
        "usage (dai, boh, figurati, magari) and regional variety (Roman, Neapolitan, Milanese) as "
        "such, and note gestures or tone when they carry the meaning."
    ),
    levels=_guides(
        ("presente",),
        ("presente", "passato prossimo", "futuro semplice"),
        ("imperfetto", "congiuntivo presente", "condizionale"),
        ("congiuntivo imperfetto", "trapassato"),
        ("all, including passato remoto in narration",),
    ),
)

BRAZILIAN_PORTUGUESE = Language(
    code="pt-BR",
    name="Portuguese (Brazil)",
    native_name="Português (Brasil)",
    region="Brazil",
    tts_locale="pt-BR",
    speech_name="Portuguese",
    espeak="pt-br",
    whisper="pt",
    catalog="pt",
    tutor_guidance=(
        "The learner studies Brazilian Portuguese as spoken in Brazil today. Use você and a gente "
        "as in everyday speech, Brazilian vocabulary (ônibus, celular, trem) and spelling. Explain "
        "register and tone; mark gírias (legal, cara, beleza, valeu, saudade nuances) and regional "
        "usage (carioca, paulista, nordestino). Point out European Portuguese differences only when "
        "they matter."
    ),
    levels=_guides(
        ("presente",),
        ("presente", "pretérito perfeito", "ir + infinitivo"),
        ("pretérito imperfeito", "futuro", "subjuntivo presente"),
        ("subjuntivo imperfeito e futuro", "condicional"),
        ("all",),
    ),
)

RUSSIAN = Language(
    code="ru-RU",
    name="Russian",
    native_name="Русский",
    region="Russia",
    tts_locale="ru-RU",
    speech_name="Russian",
    espeak="ru",
    whisper="ru",
    catalog="ru",
    script="cyrillic",
    reading="the word with its stress marked by an acute accent on the stressed vowel, e.g. молоко́",
    tutor_guidance=(
        "The learner studies modern standard Russian. Explain case and why it is used, verb aspect "
        "(perfective vs imperfective), verbs of motion, gender and agreement, and ты/вы. Learners "
        "cannot see stress, so always give the stress-marked form of words you explain. Mark "
        "colloquial and slang usage (прикольно, блин, норм) and its tone. Do not transliterate "
        "unless asked."
    ),
    levels=_guides(
        ("present", "nominative and accusative"),
        ("past", "future", "all six cases in common uses"),
        ("aspect pairs", "verbs of motion", "conditional"),
        ("participles", "gerunds"),
        ("all",),
    ),
)

JAPANESE = Language(
    code="ja-JP",
    name="Japanese",
    native_name="日本語",
    region="Japan",
    tts_locale="ja-JP",
    speech_name="Japanese",
    espeak="ja",
    whisper="ja",
    catalog="ja",
    script="cjk",
    reading="the reading in hiragana (furigana), e.g. 食べる → たべる",
    tutor_guidance=(
        "The learner studies standard Japanese (Tokyo). Explain politeness levels (plain form vs "
        "です/ます, keigo where it appears), particles and why each is used, and verb forms. Give "
        "the hiragana reading for any kanji you explain. Mark casual speech, gendered or "
        "rough speech, and Kansai or other dialect as such. At low levels prefer common kanji and "
        "provide readings generously."
    ),
    levels=_guides(
        ("です/ます present and past", "basic particles"),
        ("て-form", "plain form", "たい/ている"),
        ("conditionals", "potential", "passive"),
        ("causative", "keigo"),
        ("all",),
        lengths=(14, 20, 28, 36, 45),
    ),
)

KOREAN = Language(
    code="ko-KR",
    name="Korean",
    native_name="한국어",
    region="South Korea",
    tts_locale="ko-KR",
    speech_name="Korean",
    espeak="ko",
    whisper="ko",
    catalog="ko",
    script="hangul",
    reading="the Revised Romanization, e.g. 감사합니다 → gamsahamnida",
    tutor_guidance=(
        "The learner studies standard Korean (Seoul). Explain speech levels (합니다체, 해요체, 반말) "
        "and when each is used, particles, verb endings and honorifics. Mark slang and internet "
        "language (대박, 헐, 짱) and dialect as such. Keep romanization only in the reading field."
    ),
    levels=_guides(
        ("해요체 present", "basic particles"),
        ("past", "future", "-고 싶다", "-아/어서"),
        ("connective endings", "indirect speech"),
        ("honorific forms", "nuanced endings"),
        ("all",),
        lengths=(6, 8, 11, 14, 18),
    ),
)

MANDARIN = Language(
    code="zh-CN",
    name="Mandarin Chinese",
    native_name="中文（普通话）",
    region="mainland China",
    tts_locale="zh-CN",
    speech_name="Chinese",
    espeak="cmn",
    whisper="zh",
    catalog="zh",
    script="cjk",
    reading="pinyin with tone marks, e.g. 你好 → nǐ hǎo",
    tutor_guidance=(
        "The learner studies Mandarin Chinese as used in mainland China, written in simplified "
        "characters. Give pinyin with tone marks for words you explain, explain measure words, "
        "aspect particles (了, 过, 着), and word order. Mark colloquial and internet usage and "
        "Taiwan or regional usage as such."
    ),
    levels=_guides(
        ("basic statements and questions", "是/有/在"),
        ("了 for completed actions", "measure words", "comparisons with 比"),
        ("complements of result and direction", "把 sentences"),
        ("被 passive", "four-character expressions"),
        ("all",),
        lengths=(10, 14, 20, 26, 34),
    ),
)

MORE = (
    PENINSULAR_SPANISH,
    FRENCH,
    ITALIAN,
    BRAZILIAN_PORTUGUESE,
    RUSSIAN,
    JAPANESE,
    KOREAN,
    MANDARIN,
)
