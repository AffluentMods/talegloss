package com.talegloss.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.LocalLanguage
import com.talegloss.app.ui.theme.mix
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.delay

/** The lip under raised things, and how far they sink when pressed. */
val Lip = 4.dp

/**
 * The base of every chunky control: a face sitting on a darker edge. Pressing pushes the face
 * down onto the edge with a quick spring, like a real key. Without [onClick] it is a static
 * sticker (cards).
 */
@Composable
fun Chunky(
    face: Color,
    edge: Color,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    border: Color? = null,
    radius: Dp = 16.dp,
    lip: Dp = Lip,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = LocalHapticFeedback.current
    val sink by animateDpAsState(
        if (pressed && onClick != null && enabled) lip else 0.dp,
        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessHigh),
        label = "sink",
    )
    Box(
        modifier
            .then(
                if (onClick != null) {
                    Modifier.clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button) {
                        haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                        onClick()
                    }
                } else Modifier,
            )
            .drawBehind {
                val r = CornerRadius(radius.toPx())
                val lipPx = lip.toPx()
                val faceSize = Size(size.width, size.height - lipPx)
                drawRoundRect(edge, topLeft = Offset(0f, lipPx), size = faceSize, cornerRadius = r)
                val top = sink.toPx()
                drawRoundRect(face, topLeft = Offset(0f, top), size = faceSize, cornerRadius = r)
                if (border != null) {
                    val w = 2.dp.toPx()
                    drawRoundRect(
                        border,
                        topLeft = Offset(w / 2, top + w / 2),
                        size = Size(faceSize.width - w, faceSize.height - w),
                        cornerRadius = CornerRadius(radius.toPx() - w / 2),
                        style = Stroke(w),
                    )
                }
            }
            .padding(bottom = lip)
            .offset(y = sink),
        contentAlignment = contentAlignment,
    ) { content() }
}

@Composable
private fun ChunkyButton(
    onClick: () -> Unit,
    face: Color,
    edge: Color,
    content: Color,
    modifier: Modifier,
    enabled: Boolean,
    border: Color? = null,
    contentPadding: PaddingValues,
    body: @Composable RowScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Chunky(
        face = if (enabled) face else scheme.surfaceContainerHigh,
        edge = if (enabled) edge else scheme.surfaceContainerHighest,
        border = if (enabled) border else null,
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.defaultMinSize(minWidth = 64.dp, minHeight = 48.dp + Lip),
    ) {
        CompositionLocalProvider(LocalContentColor provides if (enabled) content else scheme.onSurfaceVariant.copy(alpha = 0.7f)) {
            ProvideTextStyle(MaterialTheme.typography.labelLarge) {
                Row(
                    Modifier.padding(contentPadding),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                    content = body,
                )
            }
        }
    }
}

private val ButtonPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp)

/**
 * The main action: a vivid key in the language's colour. Drop-in for Material's Button, so
 * screens only change their import. [colors] overrides the face and label (the edge is derived).
 */
@Composable
fun Button(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors? = null,
    contentPadding: PaddingValues = ButtonPadding,
    content: @Composable RowScope.() -> Unit,
) {
    val candy = LocalCandy.current
    val face = colors?.containerColor ?: candy.accent
    val edge = if (colors != null) mix(face, Color.Black, 0.22f) else candy.accentEdge
    ChunkyButton(onClick, face, edge, colors?.contentColor ?: candy.onAccent, modifier, enabled, null, contentPadding, content)
}

/** A flat button: no lip, no shadow. Everything on a screen that isn't its main action. */
@Composable
private fun FlatButton(
    onClick: () -> Unit,
    face: Color,
    content: Color,
    modifier: Modifier,
    enabled: Boolean,
    border: Color? = null,
    contentPadding: PaddingValues,
    body: @Composable RowScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    Surface(
        onClick = { haptics.performHapticFeedback(HapticFeedbackType.ContextClick); onClick() },
        enabled = enabled,
        shape = RoundedCornerShape(16.dp),
        color = if (enabled) face else scheme.surfaceContainerHigh,
        contentColor = if (enabled) content else scheme.onSurfaceVariant.copy(alpha = 0.7f),
        border = border?.takeIf { enabled }?.let { BorderStroke(1.5.dp, it) },
        modifier = modifier.defaultMinSize(minWidth = 64.dp, minHeight = 48.dp).semantics { role = Role.Button },
    ) {
        ProvideTextStyle(MaterialTheme.typography.labelLarge) {
            Row(
                Modifier.padding(contentPadding),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                content = body,
            )
        }
    }
}

/** For a choice between equals that sits on a tinted card. */
@Composable
fun OutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = ButtonPadding,
    content: @Composable RowScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    FlatButton(onClick, scheme.background, scheme.onSurface, modifier, enabled, scheme.outline, contentPadding, content)
}

/** The second choice on a screen: a quiet fill beside the raised main button. */
@Composable
fun FilledTonalButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors? = null,
    contentPadding: PaddingValues = ButtonPadding,
    content: @Composable RowScope.() -> Unit,
) {
    val candy = LocalCandy.current
    FlatButton(
        onClick, colors?.containerColor ?: candy.fill, colors?.contentColor ?: MaterialTheme.colorScheme.onSurface,
        modifier, enabled, null, contentPadding, content,
    )
}

/** The buttons on a [Hero] panel: white for the main one, sunk into the panel for the other. */
@Composable
fun HeroButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    main: Boolean = true,
    enabled: Boolean = true,
    contentPadding: PaddingValues = ButtonPadding,
    content: @Composable RowScope.() -> Unit,
) {
    val candy = LocalCandy.current
    FlatButton(
        onClick,
        if (main) Color.White else candy.heroWell,
        if (main) LocalLanguage.current.lightEdge else candy.onHero,
        modifier, enabled, null, contentPadding, content,
    )
}

/** A progress bar whose changes spring into place. */
@Composable
fun ChunkyProgress(
    progress: Float,
    modifier: Modifier = Modifier,
    color: Color = LocalCandy.current.accent,
    height: Dp = 8.dp,
    track: Color = LocalCandy.current.fill,
) {
    val shown by animateFloatAsState(progress.coerceIn(0f, 1f), spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessLow), label = "progress")
    Canvas(modifier.fillMaxWidth().height(height)) {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(track, cornerRadius = r)
        if (shown > 0f) drawRoundRect(color, size = Size((size.width * shown).coerceAtLeast(size.height), size.height), cornerRadius = r)
    }
}

/** Pops its content in with a little overshoot the first time it appears. */
@Composable
fun PopIn(modifier: Modifier = Modifier, delayMillis: Int = 0, content: @Composable () -> Unit) {
    val scale = remember { Animatable(0.6f) }
    LaunchedEffect(Unit) {
        if (delayMillis > 0) kotlinx.coroutines.delay(delayMillis.toLong())
        scale.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMediumLow))
    }
    Box(modifier.scale(scale.value)) { content() }
}

/**
 * Artwork supplied for the app (the mascot's poses, reward icons, scenes). Each piece is a
 * drawable named `art_<name>`; until a piece has been added, the slot simply isn't there, so the
 * app never shows a stand-in drawing. See android/art/README.md for the list.
 */
@Composable
fun rememberArt(name: String): Int? {
    val context = LocalContext.current
    return remember(name) {
        @Suppress("DiscouragedApi")
        context.resources.getIdentifier("art_$name", "drawable", context.packageName).takeIf { it != 0 }
    }
}

private val Grey = androidx.compose.ui.graphics.ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(0f) })

/** Shows a piece of artwork if it exists. Returns whether it was shown, via [hasArt] for layout. */
@Composable
fun Art(name: String, modifier: Modifier = Modifier, contentDescription: String? = null, grey: Boolean = false) {
    val id = rememberArt(name) ?: return
    Image(painterResource(id), contentDescription = contentDescription, contentScale = ContentScale.Fit, modifier = modifier, colorFilter = if (grey) Grey else null)
}

/** A burst of confetti in candy colours, for finishing something. Plays once. */
@Composable
fun Confetti(modifier: Modifier = Modifier) {
    val candy = LocalCandy.current
    val colors = listOf(candy.accent, candy.sun, candy.correct, candy.gem, candy.violet, candy.flame)
    val pieces = remember {
        List(70) {
            val angle = Random.nextFloat() * 2f * PI.toFloat()
            ConfettiPiece(
                dx = cos(angle) * (0.25f + Random.nextFloat() * 0.75f),
                dy = sin(angle) * (0.25f + Random.nextFloat() * 0.75f) - 0.35f,
                size = 6f + Random.nextFloat() * 8f,
                spin = Random.nextFloat() * 720f - 360f,
                color = Random.nextInt(colors.size),
            )
        }
    }
    val t = remember { Animatable(0f) }
    LaunchedEffect(Unit) { t.animateTo(1f, tween(1800, easing = LinearEasing)) }
    if (t.value >= 1f) return
    Canvas(modifier.fillMaxSize()) {
        val p = t.value
        val reach = size.minDimension * 0.9f
        pieces.forEach { c ->
            // Fly out fast, then fall.
            val out = 1f - (1f - p) * (1f - p)
            val x = size.width / 2 + c.dx * reach * out
            val y = size.height * 0.4f + c.dy * reach * out + p * p * size.height * 0.5f
            val s = c.size.dp.toPx() / 2.2f
            rotate(c.spin * p, Offset(x, y)) {
                drawRect(colors[c.color].copy(alpha = (1f - p * p).coerceIn(0f, 1f)), Offset(x - s, y - s / 2), Size(s * 2, s))
            }
        }
    }
}

private data class ConfettiPiece(val dx: Float, val dy: Float, val size: Float, val spin: Float, val color: Int)
