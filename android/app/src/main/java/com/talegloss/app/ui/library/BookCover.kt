package com.talegloss.app.ui.library

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil3.compose.SubcomposeAsyncImage
import java.io.ByteArrayOutputStream

/** Ground, shape, and accent of a cover, all dark enough or light enough for its own ink. */
private class CoverInk(val ground: Color, val shape: Color, val accent: Color, val ink: Color)

private val Night = Color(0xFF2B1A33)
private val COVERS = listOf(
    CoverInk(Color(0xFFFFCF45), Color(0xFF2F8F5B), Color(0xFFE1177F), Night),
    CoverInk(Color(0xFF4B3A8C), Color(0xFF33266B), Color(0xFFFFE08A), Color.White),
    CoverInk(Color(0xFFFF9D6B), Color(0xFF4B3A8C), Color(0xFFFFE3B8), Night),
    CoverInk(Color(0xFF0F7F79), Color(0xFF075C59), Color(0xFFFFC24B), Color.White),
    CoverInk(Color(0xFFBFE3F5), Color(0xFF1F6FB5), Color(0xFFFF7A59), Night),
    CoverInk(Color(0xFFB3124F), Color(0xFF7D0838), Color(0xFFFFB9A3), Color.White),
)

/** A cover image, or a drawn cover with the title when there is none. */
@Composable
fun BookCover(title: String, author: String, url: String?, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(10.dp)
    Box(modifier.aspectRatio(2f / 3f).clip(shape)) {
        if (url != null) {
            SubcomposeAsyncImage(
                model = url,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                error = { DrawnCover(title) },
                loading = { DrawnCover(title) },
            )
        } else {
            DrawnCover(title)
        }
    }
}

@Composable
private fun DrawnCover(title: String) {
    val c = inkOf(title)
    BoxWithConstraints(Modifier.fillMaxSize().background(c.ground)) {
        Canvas(Modifier.fillMaxSize()) { picture(title) }
        val pad = maxWidth * 0.08f
        val style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight(900), hyphens = Hyphens.None)
        val measurer = rememberTextMeasurer()
        val density = LocalDensity.current
        val size = remember(title, maxWidth, density) {
            with(density) {
                val wide = (maxWidth - pad * 2).toPx()
                val tall = (maxHeight * 0.42f).toPx()
                // The largest size at which no word has to break and the title stays above the drawing.
                val steps = generateSequence(maxWidth.toPx() * 0.135f) { it * 0.93f }.take(12)
                steps.firstOrNull { px ->
                    val s = style.copy(fontSize = px.toSp(), lineHeight = (px * 1.14f).toSp())
                    val word = title.split(Regex("\\s+")).maxOf { measurer.measure(it, s, softWrap = false).size.width }
                    word <= wide && measurer.measure(title, s, constraints = Constraints(maxWidth = wide.toInt())).size.height <= tall
                } ?: steps.last()
            }
        }
        Text(
            title,
            color = c.ink,
            style = with(density) { style.copy(fontSize = size.toSp(), lineHeight = (size * 1.14f).toSp()) },
            maxLines = 7,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = pad, vertical = pad * 0.9f),
        )
    }
}

private fun pickOf(title: String) = title.hashCode() and 0x7fffffff

private fun inkOf(title: String) = COVERS[pickOf(title) % COVERS.size]

private fun DrawScope.picture(title: String) {
    val c = inkOf(title)
    when ((pickOf(title) / COVERS.size) % 4) {
        0 -> hills(c)
        1 -> sea(c)
        2 -> town(c)
        else -> bookAndMoon(c)
    }
}

/** The drawn cover without its title, as a square PNG for the lock-screen player. */
internal fun coverArt(title: String, side: Int = 480): ByteArray {
    val image = ImageBitmap(side, side)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(image), Size(side.toFloat(), side.toFloat())) {
        drawRect(inkOf(title).ground)
        picture(title)
    }
    return ByteArrayOutputStream().also { image.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
}

private fun DrawScope.curve(color: Color, from: Float, vararg turns: Float) {
    val w = size.width
    val h = size.height
    val step = w / (turns.size / 2)
    drawPath(
        Path().apply {
            moveTo(0f, h * from)
            for (i in turns.indices step 2) {
                val x = step * (i / 2)
                quadraticTo(x + step / 2, h * turns[i], x + step, h * turns[i + 1])
            }
            lineTo(w, h)
            lineTo(0f, h)
            close()
        },
        color,
    )
}

private fun DrawScope.hills(c: CoverInk) {
    drawCircle(c.accent, size.width * 0.17f, Offset(size.width * 0.72f, size.height * 0.56f))
    curve(c.shape.copy(alpha = 0.7f), 0.72f, 0.5f, 0.74f, 0.62f, 0.68f)
    curve(c.shape, 0.86f, 0.7f, 0.84f, 0.92f, 0.78f)
}

private fun DrawScope.sea(c: CoverInk) {
    val w = size.width
    val h = size.height
    drawPath(Path().apply { moveTo(w * 0.5f, h * 0.46f); lineTo(w * 0.5f, h * 0.7f); lineTo(w * 0.26f, h * 0.7f); close() }, c.accent)
    drawPath(Path().apply { moveTo(w * 0.54f, h * 0.52f); lineTo(w * 0.54f, h * 0.7f); lineTo(w * 0.74f, h * 0.7f); close() }, c.accent.copy(alpha = 0.75f))
    drawPath(Path().apply { moveTo(w * 0.2f, h * 0.73f); lineTo(w * 0.8f, h * 0.73f); lineTo(w * 0.68f, h * 0.84f); lineTo(w * 0.32f, h * 0.84f); close() }, c.ink)
    curve(c.shape, 0.82f, 0.76f, 0.82f, 0.88f, 0.82f, 0.76f, 0.82f)
}

private fun DrawScope.town(c: CoverInk) {
    val w = size.width
    val h = size.height
    drawCircle(c.accent, w * 0.13f, Offset(w * 0.78f, h * 0.54f))
    listOf(0.04f to 0.7f, 0.24f to 0.58f, 0.46f to 0.74f, 0.66f to 0.66f).forEachIndexed { i, (x, top) ->
        val wide = if (i == 3) 0.3f else 0.2f
        drawRect(c.shape, Offset(w * x, h * top), Size(w * wide, h * (1 - top)))
        for (row in 0..1) for (col in 0..1) {
            drawRect(c.accent, Offset(w * (x + 0.045f + col * wide * 0.45f), h * (top + 0.05f + row * 0.09f)), Size(w * 0.04f, h * 0.035f))
        }
    }
}

private fun DrawScope.bookAndMoon(c: CoverInk) {
    val w = size.width
    val h = size.height
    drawCircle(c.accent, w * 0.15f, Offset(w * 0.5f, h * 0.57f))
    fun page(side: Float) = Path().apply {
        moveTo(w * 0.5f, h * 0.76f)
        quadraticTo(w * (0.5f + side * 0.2f), h * 0.68f, w * (0.5f + side * 0.38f), h * 0.73f)
        lineTo(w * (0.5f + side * 0.38f), h * 0.89f)
        quadraticTo(w * (0.5f + side * 0.2f), h * 0.84f, w * 0.5f, h * 0.92f)
        close()
    }
    drawPath(page(-1f), c.shape)
    drawPath(page(1f), c.shape.copy(alpha = 0.8f))
}
