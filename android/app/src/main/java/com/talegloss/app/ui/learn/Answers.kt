package com.talegloss.app.ui.learn

import java.text.Normalizer

/** How a typed or built answer compares with the expected ones. */
enum class Match { Exact, AccentsOnly, Wrong }

object Answers {
    private val punctuation = Regex("[¿¡?!.,;:\"“”«»„‚‘’()\\[\\]…\u2014\u2013-]")

    fun normalize(text: String): String =
        punctuation.replace(text.lowercase().replace('’', '\''), " ").split(Regex("\\s+")).filter { it.isNotBlank() }.joinToString(" ")

    fun stripAccents(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
            .replace("ß", "ss") // German learners often type ss

    fun check(answer: String, expected: List<String>): Match {
        val a = normalize(answer)
        if (a.isEmpty()) return Match.Wrong
        val options = expected.filter { it.isNotBlank() }.map(::normalize)
        if (options.any { it == a }) return Match.Exact
        val loose = stripAccents(a)
        if (options.any { stripAccents(it) == loose }) return Match.AccentsOnly
        return Match.Wrong
    }
}
