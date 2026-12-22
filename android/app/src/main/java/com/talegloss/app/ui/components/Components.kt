package com.talegloss.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.SlowMotionVideo
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.talegloss.app.R
import com.talegloss.app.data.api.ExampleDto
import com.talegloss.app.data.api.ExpressionDto
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.LocalLanguage
import com.talegloss.app.ui.theme.TaleType
import kotlinx.coroutines.flow.filterNotNull

/** A small sentence-case heading inside a screen section. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(top = 12.dp, bottom = 2.dp).semantics { heading() },
    )
}

@Composable
fun SpeakButton(onClick: () -> Unit, slow: Boolean = false) {
    IconButton(onClick = onClick) {
        Icon(
            if (slow) Icons.Outlined.SlowMotionVideo else Icons.AutoMirrored.Outlined.VolumeUp,
            contentDescription = stringResource(if (slow) R.string.common_say_slowly else R.string.common_say_it),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Tags(tags: List<String>) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        tags.filter { it.isNotBlank() }.forEach { Pill(it.replaceFirstChar { c -> c.uppercase() }) }
    }
}

@Composable
fun ExpressionCard(e: ExpressionDto, onSpeak: () -> Unit) {
    val look = LocalLanguage.current
    Tile(onClick = null, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(e.text, style = TaleType.study.copy(localeList = look.locale), modifier = Modifier.weight(1f))
                SpeakButton(onSpeak)
            }
            Text(e.meaning, style = MaterialTheme.typography.titleMedium)
            if (e.literal.isNotBlank()) {
                Text(
                    stringResource(R.string.common_word_for_word, e.literal),
                    style = MaterialTheme.typography.bodyMedium,
                    fontStyle = FontStyle.Italic,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (e.usage.isNotBlank()) Text(e.usage, style = MaterialTheme.typography.bodyMedium)
            Tags(listOf(e.formality, e.region))
        }
    }
}

@Composable
fun ExampleRow(e: ExampleDto, onSpeak: () -> Unit) {
    val look = LocalLanguage.current
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
        Column(Modifier.weight(1f)) {
            Text(e.target, style = TaleType.study.copy(fontSize = androidx.compose.ui.unit.TextUnit(18f, androidx.compose.ui.unit.TextUnitType.Sp), localeList = look.locale))
            Text(e.english, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SpeakButton(onSpeak)
    }
}

/** Details for one word: used by the translator and the tutor. */
data class WordDetails(
    val term: String,
    val lemma: String,
    val partOfSpeech: String,
    val meaning: String,
    val notes: String = "",
    val extra: List<Pair<String, String>> = emptyList(),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WordSheet(
    word: WordDetails,
    saved: Boolean,
    onDismiss: () -> Unit,
    onSpeak: (slow: Boolean) -> Unit,
    onSave: () -> Unit,
    /** For a word already saved: takes it off the list again. */
    onRemove: (() -> Unit)? = null,
    content: @Composable () -> Unit = {},
) {
    val look = LocalLanguage.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            // A long explanation scrolls, so the save button below it can always be reached.
            Modifier.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState())
                .padding(horizontal = 24.dp).padding(bottom = 24.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(word.term, style = TaleType.studyLarge.copy(localeList = look.locale))
                    val from = word.lemma.takeIf { it != word.term }?.let { stringResource(R.string.common_from_lemma, it) }
                    val sub = listOf(from, word.partOfSpeech)
                        .filterNotNull().filter { it.isNotBlank() }.joinToString(", ")
                    if (sub.isNotEmpty()) {
                        Text(sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                SpeakButton({ onSpeak(false) })
                SpeakButton({ onSpeak(true) }, slow = true)
            }
            Text(word.meaning, style = MaterialTheme.typography.headlineSmall)
            if (word.notes.isNotBlank()) Text(word.notes, style = MaterialTheme.typography.bodyMedium)
            word.extra.forEach { (label, value) ->
                if (value.isNotBlank()) {
                    HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    SectionLabel(label)
                    Text(value, style = MaterialTheme.typography.bodyMedium)
                }
            }
            content()
            when {
                // Saved without a meaning, a word would be a card with no answer.
                !saved -> Button(onClick = onSave, enabled = word.meaning.isNotBlank(), modifier = Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 52.dp)) {
                    Text(stringResource(R.string.common_save_to_words))
                }
                onRemove != null -> TextButton(onClick = onRemove, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp)) {
                    Text(stringResource(R.string.common_remove_word), color = LocalCandy.current.onWrongTint)
                }
                else -> Row(Modifier.padding(top = 12.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Check, contentDescription = null, tint = LocalCandy.current.onCorrectTint)
                    Text(
                        stringResource(R.string.common_saved_to_words),
                        style = MaterialTheme.typography.titleSmall,
                        color = LocalCandy.current.onCorrectTint,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
        }
    }
}
