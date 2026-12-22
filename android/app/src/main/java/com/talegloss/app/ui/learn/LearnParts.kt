package com.talegloss.app.ui.learn

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.talegloss.app.R
import com.talegloss.app.ui.components.Chunky
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.LocalDark

/** Text on the strong candy colours (correct, wrong, gem, violet): white by day, ink at night. */
@Composable
internal fun onCandy(): Color = if (LocalDark.current) LocalCandy.current.onAccent else Color.White

/**
 * A big round key with an icon: the record and play buttons. Defaults to the language's colour.
 * [size] is the face; the lip adds a little height underneath.
 */
@Composable
internal fun RoundKey(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 88.dp,
    face: Color = LocalCandy.current.accent,
    edge: Color = LocalCandy.current.accentEdge,
    tint: Color = LocalCandy.current.onAccent,
    enabled: Boolean = true,
) {
    val scheme = MaterialTheme.colorScheme
    Chunky(
        face = if (enabled) face else scheme.surfaceContainerHigh,
        edge = if (enabled) edge else scheme.surfaceContainerHighest,
        onClick = onClick,
        enabled = enabled,
        radius = size / 2,
        lip = 6.dp,
        modifier = modifier.size(width = size, height = size + 6.dp).semantics { this.contentDescription = contentDescription },
    ) {
        Icon(icon, contentDescription = null, tint = if (enabled) tint else scheme.onSurfaceVariant, modifier = Modifier.size(size * 0.42f))
    }
}

/** The round send key beside a message field. */
@Composable
internal fun SendKey(onClick: () -> Unit, enabled: Boolean, modifier: Modifier = Modifier) {
    RoundKey(
        icon = Icons.AutoMirrored.Filled.Send,
        contentDescription = stringResource(R.string.learn_send),
        onClick = onClick,
        enabled = enabled,
        size = 50.dp,
        modifier = modifier,
    )
}

/**
 * A word as a small tile, for building sentences and tapping new words. [ghost] keeps the
 * space of a tile that has been used, so the others don't jump around.
 */
@Composable
internal fun WordTile(
    text: String,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    ghost: Boolean = false,
    style: TextStyle = MaterialTheme.typography.titleMedium,
) {
    val candy = LocalCandy.current
    val shape = RoundedCornerShape(14.dp)
    val ink = if (ghost) Color.Transparent else MaterialTheme.colorScheme.onSurface
    val body: @Composable () -> Unit = {
        Box(Modifier.heightIn(min = 46.dp).padding(horizontal = 15.dp, vertical = 8.dp), contentAlignment = Alignment.Center) { Text(text, style = style) }
    }
    if (ghost || onClick == null) {
        Surface(shape = shape, color = if (ghost) candy.fill else candy.card, contentColor = ink, modifier = if (ghost) modifier.clearAndSetSemantics {} else modifier, content = body)
    } else {
        Surface(onClick = onClick, enabled = enabled, shape = shape, color = candy.card, contentColor = ink, border = BorderStroke(1.dp, candy.lineEdge), modifier = modifier, content = body)
    }
}
