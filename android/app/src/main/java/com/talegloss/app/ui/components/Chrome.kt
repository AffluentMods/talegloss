package com.talegloss.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.animation.core.animateFloat
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.talegloss.app.ui.theme.LocalLanguage

/** App-wide actions any screen header can trigger. Provided by the root. */
data class AppActions(
    val openLanguages: () -> Unit = {},
    val openProfile: () -> Unit = {},
    val currentLevel: String? = null,
    val initials: String = "",
)

val LocalAppActions = staticCompositionLocalOf { AppActions() }

/**
 * Header for the top-level screens: a large title on the left, the language chip and profile
 * button on the right. One plain sentence under the title says what needs attention.
 */
@Composable
fun ScreenHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    showLanguage: Boolean = true,
) {
    val actions = LocalAppActions.current
    Column(modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                style = MaterialTheme.typography.headlineLarge,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // Until the learner has loaded (offline at launch), there is no language to show.
            if (showLanguage && LocalLanguage.current.code.isNotEmpty()) {
                LanguageChip(onClick = actions.openLanguages, level = actions.currentLevel)
            }
            Spacer(Modifier.width(6.dp))
            ProfileButton(actions.initials, actions.openProfile)
        }
        if (!subtitle.isNullOrBlank()) {
            Text(
                subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp, end = 8.dp),
            )
        }
    }
}

/** The current learning language and level. Tapping opens the language switcher. */
@Composable
fun LanguageChip(onClick: () -> Unit, level: String?, modifier: Modifier = Modifier) {
    val look = LocalLanguage.current
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = modifier.semantics { contentDescription = "Learning ${look.englishName}${level?.let { ", level $it" } ?: ""}. Switch language" },
    ) {
        Row(
            Modifier.padding(start = 12.dp, end = 6.dp).height(36.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
            Text(look.short, style = MaterialTheme.typography.labelLarge.copy(localeList = look.locale), maxLines = 1)
            if (level != null) {
                Text(level, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
            Icon(Icons.Filled.ExpandMore, contentDescription = null, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
fun ProfileButton(initials: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.size(40.dp).semantics { contentDescription = "Profile and settings" },
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (initials.isBlank()) {
                Icon(Icons.Outlined.Person, contentDescription = null, modifier = Modifier.size(22.dp))
            } else {
                Text(initials, style = MaterialTheme.typography.titleSmall)
            }
        }
    }
}

/** Header for screens pushed on top of a tab: back arrow, title, optional trailing actions. */
@Composable
fun BackHeader(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable () -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 4.dp, bottom = 4.dp).height(56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.weight(1f).padding(start = 4.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        actions()
    }
}

/** A sentence-case section heading with an optional action on the right. */
@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    action: String? = null,
    onAction: () -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth().padding(top = 20.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        if (action != null) {
            TextButton(onClick = onAction, contentPadding = PaddingValues(horizontal = 10.dp)) { Text(action) }
        }
    }
}

/** A calm empty state: what this place is for and the one thing to do next. */
@Composable
fun EmptyState(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    action: String? = null,
    onAction: () -> Unit = {},
) {
    Column(
        modifier.fillMaxWidth().padding(vertical = 28.dp, horizontal = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (action != null) {
            Button(onClick = onAction, modifier = Modifier.padding(top = 8.dp)) { Text(action) }
        }
    }
}

/** An error message with an optional retry, shown inline where the failed content would be. */
@Composable
fun ErrorNote(message: String?, modifier: Modifier = Modifier, onRetry: (() -> Unit)? = null) {
    AnimatedVisibility(message != null, modifier = modifier) {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.ErrorOutline, contentDescription = null, modifier = Modifier.size(20.dp))
                Text(
                    message.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 8.dp),
                )
                if (onRetry != null) TextButton(onClick = onRetry) { Text("Try again") }
            }
        }
    }
}

/** A small rounded label, e.g. a CEFR level or a book's state. */
@Composable
fun Pill(
    text: String,
    modifier: Modifier = Modifier,
    strong: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier
            .clip(RoundedCornerShape(50))
            .background(if (strong) colors.primary else colors.surfaceContainerHigh)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = if (strong) colors.onPrimary else colors.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

/** A tappable card surface with the app's shape and quiet outline. */
@Composable
fun Tile(
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    tonal: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val color = if (tonal) colors.primaryContainer else colors.surfaceContainerLowest
    val border = if (tonal) null else BorderStroke(1.dp, colors.outlineVariant)
    if (onClick != null) {
        Surface(onClick = onClick, shape = MaterialTheme.shapes.large, color = color, border = border, modifier = modifier) { content() }
    } else {
        Surface(shape = MaterialTheme.shapes.large, color = color, border = border, modifier = modifier) { content() }
    }
}

/** A thin rounded progress track. */
@Composable
fun ProgressTrack(progress: Float, modifier: Modifier = Modifier, height: Int = 4) {
    val colors = MaterialTheme.colorScheme
    Box(modifier.fillMaxWidth().height(height.dp).clip(CircleShape).background(colors.surfaceContainerHighest)) {
        Box(
            Modifier
                .fillMaxWidth(progress.coerceIn(0f, 1f))
                .height(height.dp)
                .clip(CircleShape)
                .background(colors.primary),
        )
    }
}

@Composable
fun OutlinedDot(selected: Boolean, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    Box(
        modifier
            .size(22.dp)
            .clip(CircleShape)
            .then(if (selected) Modifier.background(c.primary) else Modifier.border(2.dp, c.outline, CircleShape)),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Box(Modifier.size(8.dp).clip(CircleShape).background(c.onPrimary))
    }
}

/** A placeholder block that pulses gently while content loads. Use instead of a spinner for content. */
@Composable
fun Skeleton(modifier: Modifier = Modifier, shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(10.dp)) {
    val pulse = androidx.compose.animation.core.rememberInfiniteTransition(label = "skeleton")
    val alpha by pulse.animateFloat(
        initialValue = 0.55f,
        targetValue = 1f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            androidx.compose.animation.core.tween(900),
            androidx.compose.animation.core.RepeatMode.Reverse,
        ),
        label = "alpha",
    )
    Box(
        modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = alpha)),
    )
}

/** Lines of placeholder text: the last one shorter, like a real paragraph. */
@Composable
fun SkeletonLines(lines: Int, modifier: Modifier = Modifier, lineHeight: Int = 14) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        repeat(lines) { i ->
            Skeleton(Modifier.fillMaxWidth(if (i == lines - 1) 0.6f else 1f).height(lineHeight.dp))
        }
    }
}

/** Tapping anywhere outside a text field closes the keyboard. */
@Composable
fun Modifier.dismissKeyboardOnTap(): Modifier {
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    return this.then(
        Modifier.pointerInput(Unit) {
            detectTapGestures(onTap = { focus.clearFocus() })
        },
    )
}

/**
 * A selectable chip whose outline is the control outline (3:1), not the faint divider colour
 * Material uses by default.
 */
@Composable
fun ChoiceChip(selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit, modifier: Modifier = Modifier) {
    androidx.compose.material3.FilterChip(
        selected = selected,
        onClick = onClick,
        label = label,
        modifier = modifier,
        border = androidx.compose.material3.FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = MaterialTheme.colorScheme.outline,
        ),
        colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
    )
}
