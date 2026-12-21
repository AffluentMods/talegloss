package com.talegloss.app.ink

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke as DrawStroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp

/** Holds the strokes being written, so the editor can undo, clear and save them. */
class InkState(initial: InkPage = InkPage()) {
    val strokes = mutableStateListOf<Stroke>().apply { addAll(initial.strokes) }
    var current by mutableStateOf<List<StrokePoint>>(emptyList())
        internal set
    var width by mutableStateOf(initial.width)
        internal set
    var height by mutableStateOf(initial.height)
        internal set

    val isEmpty get() = strokes.isEmpty()

    fun undo() {
        if (strokes.isNotEmpty()) strokes.removeAt(strokes.lastIndex)
    }

    fun clear() {
        strokes.clear()
        current = emptyList()
    }

    fun page() = InkPage(strokes.toList(), width, height)
}

@Composable
fun rememberInkState(initial: InkPage = InkPage()) = remember { InkState(initial) }

/**
 * A ruled page to write on. With [stylusOnly], fingers and palms are ignored, so a hand resting on
 * the screen doesn't leave marks.
 */
@Composable
fun InkCanvas(
    state: InkState,
    ink: Color,
    rule: Color,
    paper: Color,
    stylusOnly: Boolean,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier
            .fillMaxSize()
            .background(paper)
            .onSizeChanged {
                state.width = it.width.toFloat()
                state.height = it.height.toFloat()
            }
            .pointerInput(stylusOnly) {
                awaitPointerEventScope {
                    var activePointer: PointerId? = null
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = activePointer?.let { id -> event.changes.firstOrNull { it.id == id } }
                            ?: event.changes.firstOrNull()
                            ?: continue
                        val accepted = !stylusOnly || change.type == PointerType.Stylus || change.type == PointerType.Eraser
                        if (!accepted) continue
                        when (event.type) {
                            PointerEventType.Press -> if (activePointer == null) {
                                activePointer = change.id
                                state.current = listOf(StrokePoint(change.position.x, change.position.y, change.uptimeMillis))
                                change.consume()
                            }
                            PointerEventType.Move -> if (activePointer == change.id && state.current.isNotEmpty()) {
                                // Include the in-between samples for smooth, accurate strokes.
                                val points = change.historical.map { StrokePoint(it.position.x, it.position.y, it.uptimeMillis) } +
                                    StrokePoint(change.position.x, change.position.y, change.uptimeMillis)
                                state.current = state.current + points
                                change.consume()
                            }
                            PointerEventType.Release -> if (activePointer == change.id) {
                                if (state.current.isNotEmpty()) state.strokes.add(state.current)
                                state.current = emptyList()
                                activePointer = null
                                change.consume()
                            }
                            else -> if (activePointer == change.id && !change.pressed) {
                                state.current = emptyList()
                                activePointer = null
                            }
                        }
                    }
                }
            },
    ) {
        // Notebook rules, so writing stays in lines (it also helps recognition split the lines).
        val gap = 56.dp.toPx()
        var y = gap
        while (y < size.height) {
            drawLine(rule, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
            y += gap
        }
        val pen = DrawStroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        (state.strokes + listOf(state.current)).forEach { s ->
            if (s.isEmpty()) return@forEach
            if (s.size == 1) {
                drawCircle(ink, radius = 1.4.dp.toPx(), center = Offset(s[0].x, s[0].y))
                return@forEach
            }
            val path = Path().apply {
                moveTo(s[0].x, s[0].y)
                for (i in 1 until s.size) {
                    // Midpoint smoothing.
                    val a = s[i - 1]
                    val b = s[i]
                    quadraticTo(a.x, a.y, (a.x + b.x) / 2, (a.y + b.y) / 2)
                }
                lineTo(s.last().x, s.last().y)
            }
            drawPath(path, ink, style = pen)
        }
    }
}
