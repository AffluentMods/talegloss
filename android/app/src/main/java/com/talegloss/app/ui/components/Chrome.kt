package com.talegloss.app.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.talegloss.app.R
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.LocalLanguage

/** App-wide actions and facts any screen header can use. Provided by the root. */
data class AppActions(
    val openLanguages: () -> Unit = {},
    val openProfile: () -> Unit = {},
    val currentLevel: String? = null,
    val initials: String = "",
    /** Opens the translator over whatever is showing. */
    val openLookUp: () -> Unit = {},
)

val LocalAppActions = staticCompositionLocalOf { AppActions() }

/**
 * Header for the tabs: the language on the left, Look up and the profile on the right, and the
 * title on its own line below. The same on every tab, so nothing moves when you switch.
 */
@Composable
fun ScreenHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    /** Beside the title, on the right: one quiet action such as Import or Search. */
    trailing: @Composable () -> Unit = {},
) {
    val actions = LocalAppActions.current
    Column(modifier.fillMaxWidth().padding(start = 20.dp, end = 14.dp, top = 6.dp, bottom = 4.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                // Until the learner has loaded (offline at launch), there is no language to show.
                if (LocalLanguage.current.code.isNotEmpty()) LanguageButton(actions.openLanguages, actions.currentLevel)
            }
            LookUpButton(actions.openLookUp)
            Spacer(Modifier.width(8.dp))
            ProfileButton(actions.initials, actions.openProfile)
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                style = MaterialTheme.typography.headlineLarge.copy(localeList = LocalLanguage.current.locale),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            trailing()
        }
        if (!subtitle.isNullOrBlank()) {
            Text(
                subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(end = 8.dp),
            )
        }
    }
}

/** The language being learned and its level. Tapping opens the language switcher. */
@Composable
fun LanguageButton(onClick: () -> Unit, level: String?, modifier: Modifier = Modifier) {
    val look = LocalLanguage.current
    val candy = LocalCandy.current
    val description = if (level != null) stringResource(R.string.common_language_chip_level, look.englishName, level)
    else stringResource(R.string.common_language_chip, look.englishName)
    Row(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .semantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(Modifier.size(12.dp).clip(CircleShape).background(candy.accent))
        Text(
            look.short,
            style = MaterialTheme.typography.labelLarge.copy(localeList = look.locale),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (level != null) Text(level, style = MaterialTheme.typography.labelLarge, color = candy.accentText, maxLines = 1)
        Icon(Icons.Filled.ExpandMore, contentDescription = null, modifier = Modifier.size(20.dp))
    }
}

/** This style with the phone's text size setting followed only up to [max], for labels in a fixed width. */
@Composable
fun TextStyle.upToScale(max: Float): TextStyle {
    val scale = LocalDensity.current.fontScale
    if (scale <= max) return this
    return copy(fontSize = fontSize * (max / scale), lineHeight = if (lineHeight.isSp) lineHeight * (max / scale) else lineHeight)
}

@Composable
private fun LookUpButton(onClick: () -> Unit) {
    // With large text the language name needs the room more than this label does.
    if (LocalDensity.current.fontScale > 1.2f) {
        Surface(onClick = onClick, shape = CircleShape, color = LocalCandy.current.fill, modifier = Modifier.size(42.dp).semantics { role = Role.Button }) {
            Box(contentAlignment = Alignment.Center) { Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.lookup_title), modifier = Modifier.size(22.dp)) }
        }
        return
    }
    Surface(onClick = onClick, shape = CircleShape, color = LocalCandy.current.fill, modifier = Modifier.semantics { role = Role.Button }) {
        Row(
            Modifier.heightIn(min = 42.dp).padding(start = 12.dp, end = 15.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(20.dp))
            Text(
                stringResource(R.string.lookup_title),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(start = 6.dp),
            )
        }
    }
}

@Composable
fun ProfileButton(initials: String, onClick: () -> Unit) {
    val candy = LocalCandy.current
    val description = stringResource(R.string.common_profile_settings)
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = candy.accentTint,
        contentColor = candy.accentText,
        modifier = Modifier.size(42.dp).semantics { contentDescription = description; role = Role.Button },
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (initials.isBlank()) Icon(Icons.Outlined.Person, contentDescription = null, modifier = Modifier.size(22.dp))
            else Text(initials, style = MaterialTheme.typography.titleSmall, maxLines = 1)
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
            modifier = Modifier.weight(1f).padding(start = 4.dp).then(if (title.isBlank()) Modifier else Modifier.semantics { heading() }),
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
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).semantics { heading() })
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
        Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = if (hasArt) TextAlign.Center else TextAlign.Start, modifier = Modifier.semantics { heading() })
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
        Surface(color = candy.wrongTint, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (rememberArt("mascot_sad") != null) Art("mascot_sad", Modifier.size(44.dp))
                else Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = candy.onWrongTint, modifier = Modifier.size(22.dp))
                Text(
                    message.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = candy.onWrongTint,
                    // Said by a screen reader as soon as it appears or changes.
                    modifier = Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                )
                if (onRetry != null) TextButton(onClick = onRetry) { Text(stringResource(R.string.common_try_again), color = candy.onWrongTint) }
            }
        }
    }
}

/** Said quietly while what is on screen comes from the phone. */
@Composable
fun OfflineNote(modifier: Modifier = Modifier) {
    Text(
        stringResource(R.string.offline_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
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
 * A card: a soft fill, no outline and no shadow. [tonal] tints it in the language's colour.
 * [selected] makes it an option in a list: picked options get an accent outline, and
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
    val face = if (tonal || picked) candy.accentTint else candy.card
    val border = if (picked) BorderStroke(2.dp, candy.accent) else null
    val shape = RoundedCornerShape(22.dp)
    val ink = MaterialTheme.colorScheme.onSurface
    if (onClick != null) {
        Surface(
            onClick = onClick,
            enabled = enabled,
            shape = shape,
            color = face,
            contentColor = ink,
            border = border,
            modifier = modifier.semantics {
                role = if (selected != null) Role.RadioButton else Role.Button
                if (selected != null) this.selected = picked
            },
        ) { content() }
    } else {
        Surface(shape = shape, color = face, contentColor = ink, border = border, modifier = modifier) { content() }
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

/** A selectable chip: a soft pill that fills with the language's colour when chosen. */
@Composable
fun ChoiceChip(selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit, modifier: Modifier = Modifier) {
    val candy = LocalCandy.current
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) candy.accent else candy.fill,
        contentColor = if (selected) candy.onAccent else MaterialTheme.colorScheme.onSurface,
        modifier = modifier.semantics { this.selected = selected; role = Role.Button },
    ) {
        ProvideTextStyle(MaterialTheme.typography.labelLarge) {
            Box(Modifier.heightIn(min = 42.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) { label() }
        }
    }
}

/** White status bar icons while a coloured panel sits under them, put back afterwards. */
@Composable
fun WhiteStatusBarIcons(white: Boolean) {
    val view = LocalView.current
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    DisposableEffect(white, dark) {
        val bars = view.context.findActivity()?.window?.let { WindowCompat.getInsetsController(it, view) }
        bars?.isAppearanceLightStatusBars = !white && !dark
        onDispose { bars?.isAppearanceLightStatusBars = !dark }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
