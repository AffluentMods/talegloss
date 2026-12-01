package com.talegloss.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.intl.LocaleList

/**
 * What the app knows about each learning language without asking the server: its accent colour,
 * names, and how its text should be laid out. The server's /api/languages list decides which
 * languages are available; anything it adds that is not here still works with a neutral accent.
 */
data class LanguageLook(
    val code: String,
    val nativeName: String,
    val englishName: String,
    /** Short native label for tight places, e.g. the top bar: "Español MX". */
    val short: String,
    val light: Color,
    val dark: Color,
    val unspaced: Boolean = false,
    /** "Say hello to begin" in the language, for an empty tutor conversation. */
    val hello: String = "",
) {
    val locale: LocaleList get() = LocaleList(code)
}

object Languages {
    val all: List<LanguageLook> = listOf(
        LanguageLook("es-MX", "Español (México)", "Spanish (Mexico)", "Español MX", Color(0xFFC2185B), Color(0xFFFF8FB8), hello = "Saluda para empezar."),
        LanguageLook("es-ES", "Español (España)", "Spanish (Spain)", "Español ES", Color(0xFFC62828), Color(0xFFFF9A8F), hello = "Saluda para empezar."),
        LanguageLook("de-DE", "Deutsch", "German", "Deutsch", Color(0xFF955800), Color(0xFFF5B656), hello = "Sag Hallo, um anzufangen."),
        LanguageLook("fr-FR", "Français", "French", "Français", Color(0xFF4F46E5), Color(0xFFA9A5FF), hello = "Dis bonjour pour commencer."),
        LanguageLook("it-IT", "Italiano", "Italian", "Italiano", Color(0xFF1B7A47), Color(0xFF7FD9A3), hello = "Saluta per cominciare."),
        LanguageLook("pt-BR", "Português (Brasil)", "Portuguese (Brazil)", "Português", Color(0xFF00766C), Color(0xFF6FD6CB), hello = "Diga oi para começar."),
        LanguageLook("ru-RU", "Русский", "Russian", "Русский", Color(0xFF1E5BC6), Color(0xFF9DBBFF), hello = "Поздоро́вайся, что́бы нача́ть."),
        LanguageLook("ja-JP", "日本語", "Japanese", "日本語", Color(0xFF0A6C9F), Color(0xFF8ACFF5), unspaced = true, hello = "あいさつから始めましょう。"),
        LanguageLook("ko-KR", "한국어", "Korean", "한국어", Color(0xFF5A7A0A), Color(0xFFBEDB6B), hello = "인사로 시작해 보세요."),
        LanguageLook("zh-CN", "中文", "Mandarin Chinese", "中文", Color(0xFFA02C8A), Color(0xFFF49AE0), unspaced = true, hello = "打个招呼开始吧。"),
    )

    private val byCode = all.associateBy { it.code }

    // Before a language is known (signed out) the accent is ink, so nothing looks like a language.
    private val fallback = LanguageLook("", "", "", "", Color(0xFF1C1F26), Color(0xFFE3E5EA))

    fun look(code: String?): LanguageLook =
        code?.let { byCode[it] ?: byCode.values.firstOrNull { l -> l.code.substringBefore('-') == it.substringBefore('-') } }
            ?: fallback.copy(code = code.orEmpty(), nativeName = code.orEmpty(), englishName = code.orEmpty(), short = code.orEmpty())

    /** Native name with the English name when they differ: "Deutsch · German". */
    fun label(code: String?): String {
        val l = look(code)
        return if (l.nativeName == l.englishName) l.nativeName else "${l.nativeName} · ${l.englishName}"
    }
}
