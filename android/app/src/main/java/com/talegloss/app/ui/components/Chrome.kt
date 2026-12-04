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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextAlign
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.mix
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Person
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
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.talegloss.app.R
import com.talegloss.app.ui.theme.LocalLanguage

/** App-wide actions and facts any screen header can use. Provided by the root. */
data class AppActions(
    val openLanguages: () -> Unit = {},
    val openProfile: () -> Unit = {},
    val currentLevel: String? = null,
    val initials: String = "",
    /** Days in a row with some learning; shown as a flame in the header. */
    val streak: Int = 0,
)

val LocalAppActions = staticCompositionLocalOf { AppActions() }

/**
 * Header for the top-level screens: a big title on the left; the streak, the language chip and
 * the profile button on the right. One plain sentence under the title says what needs attention.
 */
@Composable
fun ScreenHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    showLanguage: Boolean = true,
    /** Puts the title on its own line under the buttons, for long titles such as a greeting. */
    stacked: Boolean = false,
) {
    val actions = LocalAppActions.current
    Column(modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 4.dp)) {
        val buttons: @Composable () -> Unit = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (actions.streak > 0) {
                    StreakBadge(actions.streak)
                    Spacer(Modifier.width(8.dp))
                }
                // Until the learner has loaded (offline at launch), there is no language to show.
                if (showLanguage && LocalLanguage.current.code.isNotEmpty()) {
                    LanguageChip(onClick = actions.openLanguages, level = actions.currentLevel)
                }
                Spacer(Modifier.width(8.dp))
                ProfileButton(actions.initials, actions.openProfile)
            }
        }
        if (stacked) {
            Row { Spacer(Modifier.weight(1f)); buttons() }
        } else {
            // The title sits beside the buttons when it fits, and moves to its own line under them
            // when it doesn't (a long streak and language name leave little room), never cut off.
            val gap = with(LocalDensity.current) { 12.dp.roundToPx() }
            val below = with(LocalDensity.current) { 6.dp.roundToPx() }
            Layout(
                contents = listOf(
                    { Text(title, style = MaterialTheme.typography.headlineLarge, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    buttons,
                ),
            ) { (titlePart, buttonPart), c ->
                val b = buttonPart.first().measure(c.copy(minWidth = 0, minHeight = 0))
                val t = titlePart.first()
                val room = c.maxWidth - b.width - gap
                if (t.maxIntrinsicWidth(b.height) <= room) {
                    val tp = t.measure(Constraints(maxWidth = room.coerceAtLeast(0)))
                    val h = maxOf(b.height, tp.height)
                    layout(c.maxWidth, h) {
                        tp.place(0, (h - tp.height) / 2)
                        b.place(c.maxWidth - b.width, (h - b.height) / 2)
                    }
                } else {
                    val tp = t.measure(Constraints(maxWidth = c.maxWidth))
                    layout(c.maxWidth, b.height + below + tp.height) {
                        b.place(c.maxWidth - b.width, 0)
                        tp.place(0, b.height + below)
                    }
                }
            }
        }
        if (stacked) {
            Text(
                title,
                style = MaterialTheme.typography.displaySmall.copy(localeList = LocalLanguage.current.locale),
                modifier = Modifier.padding(top = 10.dp, end = 8.dp),
            )
        }
        if (!subtitle.isNullOrBlank()) {
            Text(
                subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, end = 8.dp),
            )
        }
    }
}

/** The streak: a flame and the number of days. */
@Composable
fun StreakBadge(days: Int, modifier: Modifier = Modifier) {
    val candy = LocalCandy.current
    val description = pluralStringResource(R.plurals.common_streak_days, days, days)
    Row(
        modifier.semantics(mergeDescendants = true) { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (rememberArt("flame") != null) Art("flame", Modifier.size(26.dp))
        else Icon(Icons.Filled.LocalFireDepartment, contentDescription = null, tint = candy.flame, modifier = Modifier.size(26.dp))
        Text("$days", style = MaterialTheme.typography.titleMedium, color = candy.flame, modifier = Modifier.padding(start = 2.dp))
    }
}

/** The current learning language and level, as a chunky key. Tapping opens the language switcher. */
@Composable
fun LanguageChip(onClick: () -> Unit, level: String?, modifier: Modifier = Modifier) {
    val look = LocalLanguage.current
    val candy = LocalCandy.current
    val description = if (level != null) stringResource(R.string.common_language_chip_level, look.englishName, level)
    else stringResource(R.string.common_language_chip, look.englishName)
    Chunky(
        face = candy.accentTint,
        edge = mix(candy.accentTint, candy.accentEdge, 0.3f),
        onClick = onClick,
        radius = 14.dp,
        lip = 3.dp,
        modifier = modifier.semantics { contentDescription = description },
    ) {
        Row(
            Modifier.padding(start = 12.dp, end = 6.dp).height(38.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val ink = MaterialTheme.colorScheme.onPrimaryContainer
            Text(look.short, style = MaterialTheme.typography.labelLarge.copy(localeList = look.locale), color = ink, maxLines = 1)
            if (level != null) {
                Box(Modifier.clip(RoundedCornerShape(8.dp)).background(candy.accent).padding(horizontal = 6.dp, vertical = 2.dp)) {
                    Text(level, style = MaterialTheme.typography.labelMedium, color = candy.onAccent)
                }
            }
            Icon(Icons.Filled.ExpandMore, contentDescription = null, tint = ink, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
fun ProfileButton(initials: String, onClick: () -> Unit) {
    val candy = LocalCandy.current
    val description = stringResource(R.string.common_profile_settings)
    Chunky(
        face = candy.card,
        edge = candy.lineEdge,
        border = candy.line,
        onClick = onClick,
        radius = 14.dp,
        lip = 3.dp,
        modifier = Modifier.size(width = 42.dp, height = 41.dp).semantics { contentDescription = description },
    ) {
        if (initials.isBlank()) {
            Icon(Icons.Outlined.Person, contentDescription = null, modifier = Modifier.size(22.dp))
        } else {
            Text(initials, style = MaterialTheme.typography.titleSmall)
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
        // A minimum, not a fixed height, so a large font scale grows the bar instead of clipping it.
        modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 4.dp, bottom = 4.dp).heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back)) }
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
        modifier.fillMaxWidth().padding(top = 22.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        if (action != null) {
            TextButton(onClick = onAction, contentPadding = PaddingValues(horizontal = 10.dp)) {
                Text(action, color = LocalCandy.current.accentText)
            }
        }
    }
}

/**
 * An empty state: what this place is for and the one thing to do next. Shows the mascot when its
 * artwork has been added ([art] names the pose).
 */
@Composable
fun EmptyState(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    action: String? = null,
    onAction: () -> Unit = {},
    art: String = "mascot_sleep",
) {
    val hasArt = rememberArt(art) != null
    Column(
        modifier.fillMaxWidth().padding(vertical = 28.dp, horizontal = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = if (hasArt) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        if (hasArt) Art(art, Modifier.size(160.dp))
        Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = if (hasArt) TextAlign.Center else TextAlign.Start)
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = if (hasArt) TextAlign.Center else TextAlign.Start,
        )
        if (action != null) {
            Button(onClick = onAction, modifier = Modifier.padding(top = 10.dp)) { Text(action) }
        }
    }
}

/** An error message with an optional retry, shown inline where the failed content would be. */
@Composable
fun ErrorNote(message: String?, modifier: Modifier = Modifier, onRetry: (() -> Unit)? = null) {
    val candy = LocalCandy.current
    AnimatedVisibility(message != null, modifier = modifier) {
        Chunky(face = candy.wrongTint, edge = mix(candy.wrongTint, candy.wrongEdge, 0.3f), modifier = Modifier.fillMaxWidth(), radius = 18.dp) {
            Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (rememberArt("mascot_sad") != null) Art("mascot_sad", Modifier.size(44.dp))
                else Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = candy.onWrongTint, modifier = Modifier.size(22.dp))
                Text(
                    message.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = candy.onWrongTint,
                    modifier = Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 8.dp),
                )
                if (onRetry != null) TextButton(onClick = onRetry) { Text(stringResource(R.string.common_try_again), color = candy.onWrongTint) }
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
            .clip(RoundedCornerShape(10.dp))
            .background(if (strong) colors.primary else colors.surfaceContainerHigh)
            .padding(horizontal = 9.dp, vertical = 4.dp),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = if (strong) colors.onPrimary else colors.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

/**
 * A card: a white sticker with an outline and a lip underneath. Tappable cards press down.
 * [tonal] tints it in the language's colour for the one thing on a screen that matters most.
 * [selected] makes it an option in a list: picked options light up with an accent outline, and
 * accessibility services hear the state. Leave it null for plain cards.
 */
@Composable
fun Tile(
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    tonal: Boolean = false,
    selected: Boolean? = null,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val candy = LocalCandy.current
    val picked = selected == true
    val tinted = tonal || picked
    Chunky(
        face = if (tinted) candy.accentTint else candy.card,
        edge = when {
            picked -> candy.accent
            tonal -> mix(candy.accentTint, candy.accentEdge, 0.28f)
            else -> candy.lineEdge
        },
        border = when {
            picked -> candy.accent
            tonal -> null
            else -> candy.line
        },
        onClick = onClick,
        enabled = enabled,
        radius = 20.dp,
        contentAlignment = Alignment.TopStart,
        modifier = if (selected != null) modifier.semantics { this.selected = picked } else modifier,
    ) {
        CompositionLocalProvider(
            LocalContentColor provides if (tinted) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
        ) { content() }
    }
}

/** A slim rounded progress track, for small places (under a book cover). */
@Composable
fun ProgressTrack(progress: Float, modifier: Modifier = Modifier, height: Int = 6) {
    val colors = MaterialTheme.colorScheme
    Box(modifier.fillMaxWidth().height(height.dp).clip(CircleShape).background(colors.surfaceContainerHigh)) {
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
            .size(24.dp)
            .clip(CircleShape)
            .then(if (selected) Modifier.background(c.primary) else Modifier.border(2.dp, c.outline, CircleShape)),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Icon(Icons.Filled.Check, contentDescription = null, tint = c.onPrimary, modifier = Modifier.size(16.dp))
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
    val candy = LocalCandy.current
    Chunky(
        face = if (selected) candy.accentTint else candy.card,
        edge = if (selected) candy.accent else candy.lineEdge,
        border = if (selected) candy.accent else MaterialTheme.colorScheme.outline,
        onClick = onClick,
        radius = 14.dp,
        lip = 3.dp,
        modifier = modifier.semantics { this.selected = selected },
    ) {
        CompositionLocalProvider(LocalContentColor provides if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface) {
            ProvideTextStyle(MaterialTheme.typography.labelLarge) {
                Box(Modifier.padding(horizontal = 14.dp, vertical = 9.dp)) { label() }
            }
        }
    }
}
