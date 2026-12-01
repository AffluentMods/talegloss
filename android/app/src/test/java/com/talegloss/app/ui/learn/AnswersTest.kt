package com.talegloss.app.ui.learn

import org.junit.Assert.assertEquals
import org.junit.Test

class AnswersTest {
    @Test fun ignoresCasePunctuationAndSpacing() {
        assertEquals(Match.Exact, Answers.check("me da dos tacos por favor", listOf("Me da dos tacos, por favor.")))
        assertEquals(Match.Exact, Answers.check("  ¿Qué   onda? ", listOf("¿Qué onda?")))
    }

    @Test fun missingAccentsAreFlaggedNotFailed() {
        assertEquals(Match.AccentsOnly, Answers.check("Que onda", listOf("¿Qué onda?")))
        assertEquals(Match.AccentsOnly, Answers.check("Ich weiss es", listOf("Ich weiß es.")))
        assertEquals(Match.AccentsOnly, Answers.check("Ich weiss es", listOf("Ich weiß es.")))
    }

    @Test fun acceptsAlternatives() {
        assertEquals(Match.Exact, Answers.check("Dame dos tacos", listOf("Me da dos tacos.", "Dame dos tacos.")))
    }

    @Test fun wrongWordsFail() {
        assertEquals(Match.Wrong, Answers.check("Me da tres tacos", listOf("Me da dos tacos.")))
        assertEquals(Match.Wrong, Answers.check("", listOf("Hola")))
    }
}
