package com.talegloss.app.ui.library

import android.graphics.BitmapFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** The picture the lock-screen player shows for a book without a cover image. */
class CoverArtTest {
    @Test
    fun drawsASquarePictureForEveryKindOfCover() {
        for (title in listOf("La maleta equivocada", "Número equivocado", "El último camión", "Michi y la llave", "")) {
            val png = coverArt(title, side = 120)
            val image = BitmapFactory.decodeByteArray(png, 0, png.size)
            assertEquals(title, 120, image.width)
            assertEquals(title, 120, image.height)
            // Something is drawn on the ground color.
            val ground = image.getPixel(1, 1)
            val colors = (0 until 120 step 4).map { image.getPixel(it, 100) }
            assertNotEquals(title, setOf(ground), colors.toSet())
        }
    }
}
