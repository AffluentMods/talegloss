from dataclasses import dataclass, field

CEFR_LEVELS = ("A1", "A2", "B1", "B2", "C1")


@dataclass(frozen=True)
class LevelGuide:
    """What text at one CEFR level should look like. Used by story generation and difficulty checks.

    For scripts written without spaces (Chinese, Japanese) sentence length is in characters.
    """

    max_avg_sentence_words: int
    tenses: tuple[str, ...]
    new_words_per_1000: int
    illustration_every_paragraphs: int | None  # None: cover and chapter openers only
    notes: str


@dataclass(frozen=True)
class Language:
    code: str  # BCP 47, e.g. es-MX
    name: str  # in English
    native_name: str
    region: str
    # Short guidance prepended to tutoring and writing prompts for this language.
    tutor_guidance: str
    tts_locale: str
    levels: dict[str, LevelGuide] = field(default_factory=dict)
    script: str = "latin"  # latin, cyrillic, cjk, hangul
    speech_name: str = ""  # language name for the TTS model ("Spanish")
    espeak: str = ""  # espeak-ng voice for expected pronunciations
    whisper: str = ""  # Whisper language code
    # What a word's "reading" means for learners of this language; empty when not useful.
    reading: str = ""
    # Gutenberg catalog language code.
    catalog: str = ""

    @property
    def base(self) -> str:
        return self.code.split("-")[0]

    @property
    def unspaced(self) -> bool:
        """Written without spaces between words (word counts are approximated by characters)."""
        return self.script == "cjk"
