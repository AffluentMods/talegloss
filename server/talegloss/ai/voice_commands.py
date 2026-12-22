"""Spoken commands answered at once, without asking Claude.

"Más despacio", "otra vez", "word by word" and "hold on" need the same answer every time: the
last phrase again at a new pace, or silence. Handling them here makes them instant, free and
exact (the same phrase, really slower), which a model can't promise. Only an utterance that is
nothing but a command is handled here; anything more goes to the tutor, which has the same
controls through its markup. So does a word that may just as well be the learner's answer.
"""

from __future__ import annotations

import re
import unicodedata

from talegloss.ai.voice_markup import SPEEDS

_PHRASES: dict[str, set[str]] = {
    "slower": {
        # English
        "slower",
        "slower please",
        "speak slower",
        "talk slower",
        "speak more slowly",
        "more slowly",
        "slowly",
        "slow down",
        "slow it down",
        "say it slowly",
        "say it slower",
        "say that slower",
        "say that slowly",
        "can you say it slower",
        "can you speak slower",
        "too fast",
        # Spanish
        "mas despacio",
        "mas despacito",
        "despacio",
        "despacito",
        "habla mas despacio",
        "hablame mas despacio",
        "mas lento",
        "mas lentito",
        "lento",
        "dilo mas despacio",
        "dilo despacio",
        "puedes hablar mas despacio",
        "podrias hablar mas despacio",
        # German, French, Italian, Portuguese
        "langsamer",
        "bitte langsamer",
        "etwas langsamer",
        "noch langsamer",
        "plus lentement",
        "moins vite",
        "parlez plus lentement",
        "piu lentamente",
        "piu piano",
        "piu lento",
        "mais devagar",
        "devagar",
        "fala mais devagar",
        # Russian, Japanese, Korean, Chinese
        "медленнее",
        "помедленнее",
        "говорите медленнее",
        "ゆっくり",
        "もっとゆっくり",
        "ゆっくりお願いします",
        "천천히",
        "더 천천히",
        "천천히 말해 주세요",
        "慢一点",
        "慢点",
        "请说慢一点",
    },
    "faster": {
        "faster",
        "speed up",
        "a bit faster",
        "talk faster",
        "speak faster",
        "mas rapido",
        "mas rapidito",
        "habla mas rapido",
        "schneller",
        "plus vite",
        "piu veloce",
        "mais rapido",
        "быстрее",
        "もっと速く",
        "더 빨리",
        "快一点",
    },
    "normal": {
        "normal speed",
        "normal",
        "say it normally",
        "speak normally",
        "talk normally",
        "at normal speed",
        "velocidad normal",
        "normal por favor",
        "a velocidad normal",
        "dilo normal",
        "normales tempo",
        "vitesse normale",
        "velocita normale",
        "velocidade normal",
        "обычно",
        "普通の速さで",
        "보통 속도로",
        "正常速度",
    },
    "repeat": {
        "again",
        "repeat",
        "repeat that",
        "repeat it",
        "say it again",
        "say that again",
        "one more time",
        "once more",
        "can you repeat that",
        "what",
        "pardon",
        "sorry",
        "come again",
        "otra vez",
        "de nuevo",
        "repite",
        "repitelo",
        "repitalo",
        "repite por favor",
        "puedes repetir",
        "puedes repetirlo",
        "otra vez por favor",
        "como",
        "mande",
        "perdon",
        "noch einmal",
        "nochmal",
        "noch mal",
        "wie bitte",
        "encore",
        "encore une fois",
        "repetez",
        "ancora",
        "di nuovo",
        "ripeti",
        "come",
        "de novo",
        "repete",
        "outra vez",
        "еще раз",
        "ещё раз",
        "повторите",
        "もう一度",
        "もう一回",
        "다시",
        "다시 한번",
        "再说一遍",
        "再说一次",
    },
    "words": {
        "word by word",
        "one word at a time",
        "break it apart",
        "break it down",
        "break it up",
        "split it up",
        "palabra por palabra",
        "una palabra a la vez",
        "por partes",
        "separalo",
        "wort fur wort",
        "mot a mot",
        "mot par mot",
        "parola per parola",
        "palavra por palavra",
        "по словам",
        "一語ずつ",
        "한 단어씩",
        "一个词一个词",
    },
    "wait": {
        "hold on",
        "hold on please",
        "wait",
        "wait a second",
        "wait a moment",
        "one second",
        "one sec",
        "a second",
        "just a second",
        "give me a second",
        "give me a moment",
        "let me think",
        "im thinking",
        "i am thinking",
        "hmm let me think",
        "un momento",
        "un momentito",
        "momento",
        "espera",
        "esperame",
        "espera un momento",
        "dejame pensar",
        "dame un momento",
        "dame un segundo",
        "estoy pensando",
        "moment",
        "einen moment",
        "warte",
        "warte mal",
        "attends",
        "attendez",
        "un instant",
        "aspetta",
        "un attimo",
        "espera ai",
        "um momento",
        "подождите",
        "секунду",
        "ちょっと待って",
        "잠깐만요",
        "等一下",
    },
}

_FILLER = {"please", "por favor", "bitte", "sil vous plait", "per favore"}


def normalize(text: str) -> str:
    """Lower case, no accents, no punctuation, single spaces (keeps non-Latin letters)."""
    t = unicodedata.normalize("NFKD", text.lower())
    t = "".join(c for c in t if not unicodedata.combining(c))
    t = unicodedata.normalize("NFC", t)
    t = re.sub(r"['’`]", "", t)  # "I'm" -> "im"
    t = re.sub(r"[^\w\s]", " ", t)
    t = " ".join(t.split())
    for f in _FILLER:
        t = re.sub(rf"(^| ){re.escape(f)}($| )", " ", t).strip()
    return " ".join(t.split())


# Single words that are also ordinary answers ("¿Cómo estás?" "Normal."). They are commands only
# when nothing was asked.
_ALSO_ANSWERS = {
    normalize(p)
    for p in (
        "normal|slowly|pardon|sorry|como|mande|perdón|despacio|despacito|lento|espera|momento|"
        "moment|warte|encore|attends|ancora|come|aspetta|devagar|обычно|ゆっくり|천천히"
    ).split("|")
}
# Words that are a command in one language and something else in the others ("come", "como").
_ONLY_IN = {
    "come": {"it"},
    "como": {"es", "pt"},
    "mande": {"es"},
    "encore": {"fr"},
    "ancora": {"it"},
    "moment": {"de"},
    "momento": {"es", "it", "pt"},
}

_LOOKUP = {normalize(p): kind for kind, phrases in _PHRASES.items() for p in phrases}


def _single(t: str) -> str | None:
    if t in _LOOKUP:
        return _LOOKUP[t]
    # "slower slower", "otra vez otra vez": recognizers sometimes double a short phrase.
    words = t.split()
    half = len(words) // 2
    if half and len(words) % 2 == 0 and words[:half] == words[half:]:
        return _LOOKUP.get(" ".join(words[:half]))
    return None


def classify(text: str, language: str = "", last_line: str = "") -> str | None:
    """The command an utterance is, if it is nothing but a command; otherwise None.

    `last_line` is what the tutor just said in the language being learned. After a question, a
    word like "Perdón" is probably the answer, and a word from that line is probably the learner
    saying it back: both go to the tutor.

    Several phrases asking for the same thing count too ("I'm thinking, hold on").
    """
    if not text.strip() or len(text) > 80:
        return None
    whole = normalize(text)
    if not whole:
        return None
    if language and language.split("-")[0].lower() not in _ONLY_IN.get(
        whole, {language.split("-")[0].lower()}
    ):
        return None
    if whole in _ALSO_ANSWERS and re.search(r"[?？]", last_line):
        return None
    if f" {whole} " in f" {normalize(last_line)} ":
        return None
    kind = _single(whole)
    if kind:
        return kind
    parts = [normalize(p) for p in re.split(r"[,.;:!?¡¿]+| and | y | und | et | e ", f" {text} ")]
    kinds = {_single(p) for p in parts if p}
    return kinds.pop() if len(kinds) == 1 and None not in kinds else None


def step(speed: str, direction: int) -> str:
    """The next speed slower (+1) or faster (-1) than `speed`."""
    i = SPEEDS.index(speed) if speed in SPEEDS else 0
    return SPEEDS[max(0, min(len(SPEEDS) - 1, i + direction))]
