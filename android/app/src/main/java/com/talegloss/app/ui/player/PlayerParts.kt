package com.talegloss.app.ui.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.talegloss.app.R
import com.talegloss.app.ui.theme.LocalCandy

internal val SPEEDS = listOf(0.75f, 0.9f, 1f, 1.1f, 1.25f)

internal fun nextSpeed(speed: Float): Float = SPEEDS[(SPEEDS.indexOf(speed).coerceAtLeast(0) + 1) % SPEEDS.size]

/** 1f reads "1", 0.75f reads "0.75": no trailing zeros. */
internal fun speedLabel(speed: Float): String = java.math.BigDecimal(speed.toString()).stripTrailingZeros().toPlainString()

internal fun playerTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** The round play and pause key. */
@Composable
internal fun PlayKey(playing: Boolean, loading: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val candy = LocalCandy.current
    Surface(onClick = onToggle, shape = CircleShape, color = candy.accent, contentColor = candy.onAccent, modifier = modifier.size(52.dp).semantics { role = Role.Button }) {
        Box(contentAlignment = Alignment.Center) {
            if (loading && !playing) CircularProgressIndicator(Modifier.size(46.dp), color = candy.onAccent, strokeWidth = 2.dp)
            Icon(
                if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                stringResource(if (playing) R.string.reader_pause else R.string.reader_play),
                Modifier.size(28.dp),
            )
        }
    }
}

/** Steps through the speeds. */
@Composable
internal fun SpeedKey(speed: Float, onSpeed: (Float) -> Unit) {
    val text = speedLabel(speed)
    val description = stringResource(R.string.reader_speed_description, text)
    Surface(
        onClick = { onSpeed(nextSpeed(speed)) },
        shape = CircleShape,
        color = LocalCandy.current.fill,
        modifier = Modifier.semantics { contentDescription = description; role = Role.Button },
    ) {
        Box(Modifier.heightIn(min = 42.dp).widthIn(min = 48.dp).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.reader_speed, text), style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false)
        }
    }
}

/** Where the narration is. It follows the finger while dragged and jumps when let go. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PositionSlider(positionMs: Long, durationMs: Long, onSeek: (Long) -> Unit, modifier: Modifier = Modifier) {
    val candy = LocalCandy.current
    var dragged by remember { mutableStateOf<Float?>(null) }
    val length = durationMs.coerceAtLeast(1).toFloat()
    val at = (dragged ?: positionMs.toFloat()).coerceIn(0f, length)
    val label = stringResource(R.string.player_position)
    val said = stringResource(R.string.reader_time, playerTime(at.toLong()), playerTime(durationMs))
    val colors = SliderDefaults.colors(thumbColor = candy.accent, activeTrackColor = candy.accent, inactiveTrackColor = candy.fill)
    val slider = remember(length) { SliderState(at, 0, 0f..length) }
    SideEffect { slider.value = at }
    Slider(
        state = slider,
        onValueChange = { dragged = it },
        onValueChangeFinished = { dragged?.let { onSeek(it.toLong()) }; dragged = null },
        enabled = durationMs > 0,
        colors = colors,
        thumb = { SliderDefaults.Thumb(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, colors = colors, thumbSize = DpSize(14.dp, 14.dp)) },
        track = { SliderDefaults.Track(it, Modifier.height(5.dp), colors = colors, drawStopIndicator = null, thumbTrackGapSize = 0.dp) },
        modifier = modifier.fillMaxWidth().height(40.dp).semantics {
            contentDescription = label
            stateDescription = said
        },
    )
}
