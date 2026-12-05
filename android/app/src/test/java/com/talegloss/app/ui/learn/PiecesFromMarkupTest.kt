package com.talegloss.app.ui.learn

import org.junit.Assert.assertEquals
import org.junit.Test

class PiecesFromMarkupTest {
    @Test
    fun linesTranslationsAndNotesComeBackInOrder() {
        val marked = """<speed value="slow"/><t>二人です。</t><en>It's two people.</en>
            Futari is the reading. <t pace="slow">いらっしゃいませ。</t><en>Welcome.</en>
            <exercise>Seating: staff asked how many</exercise>"""
        assertEquals(
            listOf(
                Piece("二人です。", PieceKind.Target),
                Piece("It's two people.", PieceKind.Translation),
                Piece("Futari is the reading.", PieceKind.Note),
                Piece("いらっしゃいませ。", PieceKind.Target),
                Piece("Welcome.", PieceKind.Translation),
            ),
            piecesFromMarkup(marked),
        )
    }

    @Test
    fun anOlderReplyWithoutTranslationsStillSplits() {
        assertEquals(
            listOf(Piece("Todo means everything.", PieceKind.Note), Piece("¿Con todo?", PieceKind.Target)),
            piecesFromMarkup("Todo means everything. <t>¿Con todo?</t>"),
        )
    }
}
