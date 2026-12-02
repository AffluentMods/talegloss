package com.talegloss.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.intl.LocaleList

/**
 * What the app knows about each learning language without asking the server: its colours, names,
 * and a few words in it. The server's /api/languages list decides which languages are available;
 * anything it adds that is not here still works with a neutral accent.
 *
 * Colours are measured, not guessed (see build/scratch/candy.py): `light` is the most vivid shade
 * whose white label passes 4.5:1, `lightEdge` the darker lip under buttons (also used for accent
 * text on tints), `lightTint` the pale background. The dark set is brighter and takes dark labels.
 */
data class LanguageLook(
    val code: String,
    val nativeName: String,
    val englishName: String,
    /** Short native label for tight places, e.g. the top bar: "Español MX". */
    val short: String,
    val light: Color,
    val lightEdge: Color,
    val lightTint: Color,
    val dark: Color,
    val darkEdge: Color,
    val darkTint: Color,
    val unspaced: Boolean = false,
    /** "Say hello to begin" in the language, for an empty tutor conversation. */
    val hello: String = "",
    /** A greeting, used with the learner's name: "¡Hola". */
    val greeting: String = "",
) {
    val locale: LocaleList get() = LocaleList(code)
}

object Languages {
    private fun c(hex: Long) = Color(0xFF000000 or hex)

    val all: List<LanguageLook> = listOf(
        LanguageLook("es-MX", "Español (México)", "Spanish (Mexico)", "Español MX", c(0xE1177F), c(0xB30062), c(0xFFEAF0), c(0xF99EBD), c(0xCA7392), c(0x3A1B26), hello = "Saluda para empezar.", greeting = "¡Hola"),
        LanguageLook("es-ES", "Español (España)", "Spanish (Spain)", "Español ES", c(0xEA1922), c(0xBA0012), c(0xFFEBE8), c(0xF9A49A), c(0xCA7970), c(0x3B1C19), hello = "Saluda para empezar.", greeting = "¡Hola"),
        LanguageLook("de-DE", "Deutsch", "German", "Deutsch", c(0xAD650F), c(0x874C00), c(0xFFECDD), c(0xF9AA60), c(0xCA7E31), c(0x382009), hello = "Sag Hallo, um anzufangen.", greeting = "Hallo"),
        LanguageLook("fr-FR", "Français", "French", "Français", c(0x8753FA), c(0x6C2DD7), c(0xF0EEFF), c(0xBFB2F9), c(0x9387CA), c(0x27223D), hello = "Dis bonjour pour commencer.", greeting = "Bonjour"),
        LanguageLook("it-IT", "Italiano", "Italian", "Italiano", c(0x128938), c(0x006826), c(0xE1F7E3), c(0x65DB7C), c(0x30AD51), c(0x142D18), hello = "Saluta per cominciare.", greeting = "Ciao"),
        LanguageLook("pt-BR", "Português (Brasil)", "Portuguese (Brazil)", "Português", c(0x12847F), c(0x006561), c(0xD7F8F5), c(0x3ED7CF), c(0x00A8A2), c(0x002E2C), hello = "Diga oi para começar.", greeting = "Olá"),
        LanguageLook("ru-RU", "Русский", "Russian", "Русский", c(0x0F72EE), c(0x0056BC), c(0xE7F1FF), c(0x99C0F9), c(0x6F94CA), c(0x16273F), hello = "Поздоро́вайся, что́бы нача́ть.", greeting = "Привет"),
        LanguageLook("ja-JP", "日本語", "Japanese", "日本語", c(0x117EB0), c(0x006089), c(0xE1F3FF), c(0x76C8F9), c(0x499CCA), c(0x082A3B), unspaced = true, hello = "あいさつから始めましょう。", greeting = "こんにちは"),
        LanguageLook("ko-KR", "한국어", "Korean", "한국어", c(0x5B820F), c(0x446300), c(0xE9F5DC), c(0x9ED24D), c(0x73A40A), c(0x1F2B0F), hello = "인사로 시작해 보세요.", greeting = "안녕하세요"),
        LanguageLook("zh-CN", "中文", "Mandarin Chinese", "中文", c(0xCE19CF), c(0xA400A5), c(0xFEE8FC), c(0xF793F5), c(0xC867C6), c(0x331D33), unspaced = true, hello = "打个招呼开始吧。", greeting = "你好"),
    )

    private val byCode = all.associateBy { it.code }

    // Before a language is known (signed out, or offline at launch) the accent is a friendly blue.
    private val fallback = LanguageLook("", "", "", "", c(0x0F72EE), c(0x0056BC), c(0xE7F1FF), c(0x99C0F9), c(0x6F94CA), c(0x16273F), greeting = "Hello")

    fun look(code: String?): LanguageLook =
        code?.let { byCode[it] ?: byCode.values.firstOrNull { l -> l.code.substringBefore('-') == it.substringBefore('-') } }
            ?: fallback.copy(code = code.orEmpty(), nativeName = code.orEmpty(), englishName = code.orEmpty(), short = code.orEmpty())

    /** Native name with the English name when they differ: "Deutsch · German". */
    fun label(code: String?): String {
        val l = look(code)
        return if (l.nativeName == l.englishName) l.nativeName else "${l.nativeName} · ${l.englishName}"
    }
}
