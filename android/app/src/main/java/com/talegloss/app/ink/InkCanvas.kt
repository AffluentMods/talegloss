package com.talegloss.app.ink

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke as DrawStroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp

/** Where the page lies in the space it is shown in: page coordinates times [scale], moved by [x] and [y]. */
data class InkFit(val scale: Float = 1f, val x: Float = 0f, val y: Float = 0f) {
    fun toPage(p: Offset) = Offset((p.x - x) / scale, (p.y - y) / scale)
}

/** Fits a page so that everything written on it can be seen. Never larger than it was written. */
internal fun fitPage(page: InkPage, width: Float, height: Float): InkFit {
    val points = page.strokes.flatten()
    if (points.isEmpty() || width <= 0f || height <= 0f) return InkFit()
    val left = minOf(0f, points.minOf { it.x })
    val right = maxOf(page.width, points.maxOf { it.x })
    val top = minOf(0f, points.minOf { it.y })
    val bottom = points.maxOf { it.y }
    val scale = minOf(1f, width / (right - left).coerceAtLeast(1f), height / (bottom - top).coerceAtLeast(1f))
    return InkFit(scale, (width - (right - left) * scale) / 2 - left * scale, 0f - top * scale)
}

/** A finished stroke with its shape, worked out once. */
internal class DrawnStroke(val points: Stroke) {
    val path: Path by lazy { Path().also { p -> points.forEachIndexed { i, _ -> p.extend(points, i) } } }
}

/** Adds point [i] of [points] to a line smoothed through the midpoints. */
private fun Path.extend(points: List<StrokePoint>, i: Int) {
    val b = points[i]
    if (i == 0) {
        moveTo(b.x, b.y)
        return
    }
    val a = points[i - 1]
    quadraticTo(a.x, a.y, (a.x + b.x) / 2, (a.y + b.y) / 2)
}

/**
 * The page being written, so the editor can undo, clear and save it. Strokes are kept in page
 * coordinates; turning the phone only changes how the page is shown.
 */
class InkState {
    internal val strokes = mutableStateListOf<DrawnStroke>()
    private var width = 0f
    private var height = 0f
    private var viewWidth = 0f
    private var viewHeight = 0f
    internal var fit by mutableStateOf(InkFit())
        private set

    private val drawing = ArrayList<StrokePoint>()
    private var drawingPath: Path? = null
    /** Counts the points of the stroke under the pen; only its own layer reads it. */
    internal var drawn by mutableIntStateOf(0)
        private set

    private var cleared: InkPage? = null

    /** Counts clearings that can still be undone; 0 when there is nothing to bring back. */
    var clearings by mutableIntStateOf(0)
        private set
    private var clearedSoFar = 0

    /** Runs after the learner changed the page. */
    var onChanged: () -> Unit = {}

    val isEmpty get() = strokes.isEmpty()

    fun page() = InkPage(strokes.map { it.points }, width, height)

    fun show(page: InkPage) {
        drop()
        strokes.clear()
        strokes.addAll(page.strokes.map(::DrawnStroke))
        width = page.width
        height = page.height
        cleared = null
        clearings = 0
        refit()
    }

    /** Takes back the last stroke, or the last clearing. */
    fun undo() {
        if (strokes.isNotEmpty()) strokes.removeAt(strokes.lastIndex) else return undoClear()
        onChanged()
    }

    fun clear() {
        if (strokes.isEmpty()) return
        cleared = page()
        strokes.clear()
        drop()
        clearings = ++clearedSoFar
        onChanged()
    }

    /** Brings the cleared page back, under anything written since. */
    fun undoClear() {
        val before = cleared ?: return
        val since = strokes.toList()
        show(before)
        strokes.addAll(since)
        onChanged()
    }

    internal fun resize(w: Float, h: Float) {
        viewWidth = w
        viewHeight = h
        refit()
    }

    private fun refit() {
        fit = fitPage(page(), viewWidth, viewHeight)
    }

    /** The stroke under the pen, for drawing: its shape so far. */
    internal fun drawingShape(): Path? = drawingPath?.takeIf { drawing.isNotEmpty() }
    internal fun drawingPoints(): List<StrokePoint> = drawing

    internal fun begin(at: Offset, time: Long) {
        if (strokes.isEmpty()) {
            // An empty page takes the size of the space it is written in.
            width = viewWidth
            height = viewHeight
            refit()
        }
        drawing.clear()
        drawingPath = Path()
        extend(at, time)
    }

    internal fun extend(at: Offset, time: Long) {
        val p = fit.toPage(at)
        drawing += StrokePoint(p.x, p.y, time)
        drawingPath?.extend(drawing, drawing.lastIndex)
        drawn++
    }

    internal fun end() {
        if (drawing.isEmpty()) return
        val done = drawing.toList()
        drop()
        add(done)
    }

    internal fun add(stroke: Stroke) {
        strokes += DrawnStroke(stroke)
        onChanged()
    }

    /** Forgets the stroke under the pen, such as a palm that touched first. */
    internal fun drop() {
        drawing.clear()
        drawingPath = null
        drawn++
    }
}

private val PointerInputChange.isPen get() = type == PointerType.Stylus || type == PointerType.Eraser

/**
 * A ruled page to write on. With [stylusOnly], fingers and palms are ignored, so a hand resting on
 * the screen doesn't leave marks. A pen always wins over a finger that touched first.
 */
@Composable
fun InkCanvas(
    state: InkState,
    ink: Color,
    rule: Color,
    paper: Color,
    stylusOnly: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Box(
        modifier
            .fillMaxSize()
            .background(paper)
            .onSizeChanged { state.resize(it.width.toFloat(), it.height.toFloat()) }
            .pointerInput(state, stylusOnly, enabled) {
                state.drop()
                if (!enabled) return@pointerInput
                awaitPointerEventScope {
                    var writing: PointerId? = null
                    var withPen = false
                    while (true) {
                        val changes = awaitPointerEvent().changes
                        val now = changes.firstOrNull { it.id == writing }
                        val pen = changes.firstOrNull { it.isPen && it.changedToDown() }
                        val touch = pen ?: changes.firstOrNull { !stylusOnly && it.changedToDown() }
                        when {
                            touch != null && (now == null || (pen != null && !withPen)) -> {
                                writing = touch.id
                                withPen = touch.isPen
                                state.begin(touch.position, touch.uptimeMillis)
                                touch.consume()
                            }
                            now == null -> if (writing != null) {
                                state.drop()
                                writing = null
                            }
                            !now.pressed -> {
                                // Already consumed: the touch was taken away, not lifted.
                                if (now.isConsumed) state.drop() else state.end()
                                now.consume()
                                writing = null
                            }
                            else -> {
                                // Include the in-between samples for smooth, accurate strokes.
                                now.historical.forEach { state.extend(it.position, it.uptimeMillis) }
                                state.extend(now.position, now.uptimeMillis)
                                now.consume()
                            }
                        }
                    }
                }
            },
    ) {
        // Three layers, so a moving pen redraws only its own stroke.
        Canvas(Modifier.fillMaxSize().graphicsLayer()) {
            // Notebook rules, so writing stays in lines (it also helps recognition split the lines).
            val fit = state.fit
            val gap = 56.dp.toPx() * fit.scale
            var y = fit.y + gap
            while (y < size.height) {
                if (y > 0) drawLine(rule, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
                y += gap
            }
        }
        Canvas(Modifier.fillMaxSize().graphicsLayer()) {
            onPage(state.fit) { state.strokes.forEach { stroke(it.points, it.path, ink) } }
        }
        Canvas(Modifier.fillMaxSize().graphicsLayer()) {
            state.drawn // read here, so this layer follows the pen
            state.drawingShape()?.let { path -> onPage(state.fit) { stroke(state.drawingPoints(), path, ink) } }
        }
    }
}

private fun DrawScope.onPage(fit: InkFit, draw: DrawScope.() -> Unit) = withTransform({
    translate(fit.x, fit.y)
    scale(fit.scale, fit.scale, Offset.Zero)
}, draw)

private fun DrawScope.stroke(points: List<StrokePoint>, path: Path, ink: Color) {
    val last = points.lastOrNull() ?: return
    if (points.size == 1) {
        drawCircle(ink, radius = 1.4.dp.toPx(), center = Offset(last.x, last.y))
        return
    }
    drawPath(path, ink, style = DrawStroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    // The smoothed line stops halfway to the last point.
    val before = points[points.size - 2]
    drawLine(ink, Offset((before.x + last.x) / 2, (before.y + last.y) / 2), Offset(last.x, last.y), strokeWidth = 2.6.dp.toPx(), cap = StrokeCap.Round)
}
