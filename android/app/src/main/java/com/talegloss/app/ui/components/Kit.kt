package com.talegloss.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.talegloss.app.R
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.LocalDark


/** The panel for the one thing that matters most on a screen, in the language's full colour. */
@Composable
fun Hero(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val candy = LocalCandy.current
    val shape = RoundedCornerShape(28.dp)
    val body: @Composable () -> Unit = { Column(Modifier.padding(20.dp), content = content) }
    if (onClick != null) {
        Surface(onClick = onClick, shape = shape, color = candy.hero, contentColor = candy.onHero, modifier = modifier.fillMaxWidth().semantics { role = Role.Button }, content = body)
    } else {
        Surface(shape = shape, color = candy.hero, contentColor = candy.onHero, modifier = modifier.fillMaxWidth(), content = body)
    }
}

/** A small tinted square that holds an icon at the start of a row. */
@Composable
fun IconWell(icon: ImageVector, modifier: Modifier = Modifier) {
    val candy = LocalCandy.current
    Box(modifier.size(46.dp).clip(RoundedCornerShape(15.dp)).background(candy.accentTint), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = candy.accentText, modifier = Modifier.size(24.dp))
    }
}

/** One line in a list: something at the start, a title and a note, something at the end. */
@Composable
fun ListRow(
    title: String,
    modifier: Modifier = Modifier,
    sub: String? = null,
    onClick: (() -> Unit)? = null,
    titleStyle: TextStyle = MaterialTheme.typography.titleMedium,
    divider: Boolean = true,
    start: (@Composable () -> Unit)? = null,
    end: @Composable RowScope.() -> Unit = {
        if (onClick != null) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    },
) {
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .then(
                    if (onClick != null) Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick)
                    else Modifier,
                )
                .heightIn(min = 64.dp)
                .padding(vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            start?.invoke()
            Column(Modifier.weight(1f)) {
                Text(title, style = titleStyle, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (!sub.isNullOrBlank()) {
                    Text(
                        sub,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            end()
        }
        if (divider) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

/** Two or three views of one place, side by side. */
@Composable
fun Segments(
    labels: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    styles: List<TextStyle>? = null,
) {
    val candy = LocalCandy.current
    val scheme = MaterialTheme.colorScheme
    val raised = if (LocalDark.current) candy.line else scheme.background
    Row(
        modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(RoundedCornerShape(18.dp)).background(candy.fill).padding(4.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        labels.forEachIndexed { i, label ->
            val on = i == selected
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (on) raised else Color.Transparent)
                    .selectable(selected = on, role = Role.Tab, onClick = { onSelect(i) })
                    .heightIn(min = 44.dp)
                    .padding(horizontal = 6.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = styles?.getOrNull(i) ?: MaterialTheme.typography.labelLarge,
                    color = if (on) scheme.onSurface else scheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** The five levels in one row. The chosen one says in words what it means. */
@Composable
fun LevelRow(level: String, onPick: (String) -> Unit, modifier: Modifier = Modifier, onTint: Boolean = true) {
    val candy = LocalCandy.current
    val scheme = MaterialTheme.colorScheme
    Column(modifier) {
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CEFR.forEach { l ->
                val on = l == level
                val hint = levelHint(l)
                Box(
                    Modifier
                        .weight(1f)
                        .clip(CircleShape)
                        .background(if (on) candy.accent else if (onTint) scheme.background else candy.fill)
                        .selectable(selected = on, role = Role.RadioButton, onClick = { onPick(l) })
                        .semantics { contentDescription = "$l, $hint" }
                        .heightIn(min = 44.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(l, style = MaterialTheme.typography.labelLarge, color = if (on) candy.onAccent else scheme.onSurface, maxLines = 1)
                }
            }
        }
        Text(
            "$level: ${levelHint(level).replaceFirstChar { it.lowercase() }}",
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

/** A setting with a switch; the whole row toggles it. */
@Composable
fun SettingSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, sub: String? = null) {
    Row(
        modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 56.dp)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** A coloured dot for a language. */
@Composable
fun LanguageDot(color: Color, modifier: Modifier = Modifier) = Box(modifier.size(14.dp).clip(CircleShape).background(color))

/** The bottom of a screen, where its main button always sits. */
@Composable
fun Dock(modifier: Modifier = Modifier, line: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
        if (line) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 14.dp), content = content)
    }
}

/** A quiet choice that opens a short list: the current value with an arrow. */
@Composable
fun <T> PickOne(
    value: String,
    options: List<Pair<T, String>>,
    onPick: (T) -> Unit,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
    description: String? = null,
) {
    val candy = LocalCandy.current
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(
            Modifier
                .clip(CircleShape)
                .background(if (filled) candy.fill else Color.Transparent)
                .clickable(role = Role.DropdownList) { open = true }
                .semantics { if (description != null) contentDescription = description }
                .heightIn(min = 44.dp)
                .padding(start = if (filled) 16.dp else 8.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(value, style = MaterialTheme.typography.labelLarge, color = if (filled) MaterialTheme.colorScheme.onSurface else candy.accentText)
            Icon(
                Icons.Filled.ExpandMore,
                contentDescription = null,
                tint = if (filled) MaterialTheme.colorScheme.onSurface else candy.accentText,
                modifier = Modifier.size(20.dp),
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = MaterialTheme.colorScheme.surfaceContainerLow, shape = RoundedCornerShape(16.dp)) {
            options.forEach { (key, label) ->
                DropdownMenuItem(
                    text = { Text(label, style = MaterialTheme.typography.titleSmall) },
                    onClick = { open = false; onPick(key) },
                )
            }
        }
    }
}

/**
 * The three-dot menu, where things like deleting live. In a list, [name] is the row it belongs to,
 * so a screen reader doesn't read out the same "More options" for all of them.
 */
@Composable
fun OverflowMenu(options: List<Pair<String, () -> Unit>>, modifier: Modifier = Modifier, name: String? = null) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        IconButton(onClick = { open = true }) { Icon(Icons.Filled.MoreVert, contentDescription = if (name.isNullOrBlank()) stringResource(R.string.common_more) else stringResource(R.string.common_more_for, name)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = MaterialTheme.colorScheme.surfaceContainerLow, shape = RoundedCornerShape(16.dp)) {
            options.forEach { (label, run) ->
                DropdownMenuItem(text = { Text(label, style = MaterialTheme.typography.titleSmall) }, onClick = { open = false; run() })
            }
        }
    }
}

/** On a tablet no page or bar grows wider than this. */
private val WIDEST = 840.dp

/** As wide as the screen, up to a readable width. The parent centers it. */
fun Modifier.pageWidth(): Modifier = widthIn(max = WIDEST).fillMaxWidth()

/** The top of a lesson or a review: a way out, and how far along it is. */
@Composable
fun CloseHeader(onClose: () -> Unit, description: String, content: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onClose, modifier = Modifier.padding(end = 6.dp)) { Icon(Icons.Filled.Close, contentDescription = description) }
        content()
    }
}
