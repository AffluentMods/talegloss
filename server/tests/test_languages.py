"""Every supported language is complete, and the language-dependent helpers handle all of them."""

import pytest

from talegloss.ai.prompts import explain_system, translate_system
from talegloss.books.generation_prompts import gloss_system, writer_system
from talegloss.books.ingest import _norm_language, detect_language
from talegloss.books.segment import is_unspaced, split_sentences, words
from talegloss.languages import CEFR_LEVELS, LANGUAGES, for_base
from talegloss.voices import LANGUAGE_NAMES, NARRATORS


@pytest.mark.parametrize("code", sorted(LANGUAGES))
def test_language_definition_is_complete(code):
    lang = LANGUAGES[code]
    assert set(lang.levels) == set(CEFR_LEVELS)
    assert lang.native_name and lang.tutor_guidance and lang.region
    assert lang.speech_name and lang.espeak and lang.whisper and lang.catalog
    assert code in NARRATORS and len(NARRATORS[code]) == 2
    assert LANGUAGE_NAMES[code] == lang.speech_name
    # Prompts build for every language and level.
    assert lang.name in translate_system(lang)
    for level in CEFR_LEVELS:
        assert level in writer_system(lang, level)


def test_at_least_ten_languages():
    assert len(LANGUAGES) >= 10
    assert {"it-IT", "ru-RU", "fr-FR", "ja-JP", "zh-CN", "ko-KR", "pt-BR"} <= set(LANGUAGES)


def test_reading_rules_reach_the_prompts():
    assert "furigana" in explain_system(LANGUAGES["ja-JP"])
    assert "pinyin" in gloss_system(LANGUAGES["zh-CN"])
    assert "without spaces" in gloss_system(LANGUAGES["zh-CN"])
    assert "without spaces" not in gloss_system(LANGUAGES["ko-KR"])
    assert "stress" in explain_system(LANGUAGES["ru-RU"])
    assert "furigana" not in explain_system(LANGUAGES["es-MX"])


def test_for_base_prefers_the_learners_variant():
    assert for_base("es").code == "es-MX"
    assert for_base("es", prefer="es-ES").code == "es-ES"
    assert for_base("es", prefer="de-DE").code == "es-MX"
    assert for_base("xx") is None


def test_unspaced_text_counts_characters_as_words():
    assert words("我喜欢吃苹果。") == ["我", "喜", "欢", "吃", "苹", "果"]
    assert words("Привет, как дела?") == ["Привет", "как", "дела"]
    assert words("안녕하세요 친구") == ["안녕하세요", "친구"]
    assert is_unspaced("日本語を勉強します") and not is_unspaced("Hola amigo")


@pytest.mark.parametrize(
    ("text", "code", "expected"),
    [
        ("我喜欢吃苹果。你呢？我很好！", "zh-CN", 3),
        ("名前はまだない。猫です。", "ja-JP", 2),
        ("M. Dupont est là. Il dort.", "fr-FR", 2),
        ("O Sr. Silva chegou. Ele está cansado.", "pt-BR", 2),
        ("Это г. Москва. Здесь холодно.", "ru-RU", 2),
        ("오늘은 날씨가 좋아요. 같이 갈래요?", "ko-KR", 2),
        ("Il sig. Rossi è qui. Mangia.", "it-IT", 2),
    ],
)
def test_sentence_splitting(text, code, expected):
    assert len(split_sentences(text, code)) == expected


@pytest.mark.parametrize(
    ("sample", "expected"),
    [
        ("El perro come en la casa y la niña juega con su hermano todos los días.", "es-MX"),
        ("Der Hund isst im Haus und das Mädchen spielt jeden Tag mit ihrem Bruder.", "de-DE"),
        ("Le chien mange dans la maison et la fille joue avec son frère tous les jours.", "fr-FR"),
        ("Il cane mangia nella casa e la bambina gioca con suo fratello ogni giorno.", "it-IT"),
        ("O cachorro come em casa e a menina brinca com o irmão dela todos os dias.", "pt-BR"),
        ("Собака ест дома, а девочка каждый день играет со своим братом.", "ru-RU"),
        ("犬は家で食べて、女の子は毎日弟と遊びます。", "ja-JP"),
        ("狗在家里吃东西，女孩每天和她的弟弟一起玩。", "zh-CN"),
        ("개는 집에서 먹고 여자아이는 매일 남동생과 놀아요.", "ko-KR"),
        ("The dog eats at home and the girl plays with her brother every day.", "en"),
    ],
)
def test_detect_language(sample, expected):
    assert detect_language(sample) == expected


def test_detect_language_keeps_the_preferred_variant():
    assert detect_language("El perro come en la casa todos los días.", prefer="es-ES") == "es-ES"


def test_norm_language_maps_book_metadata():
    assert _norm_language("es") == "es-MX"
    assert _norm_language("es", prefer="es-ES") == "es-ES"
    assert _norm_language("pt-BR") == "pt-BR"
    assert _norm_language("ja") == "ja-JP"
    assert _norm_language("en-GB") == "en"
    assert _norm_language("sv") is None
