package com.talegloss.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.BookmarkAdded
import androidx.compose.material.icons.filled.SlowMotionVideo
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import com.talegloss.app.data.api.ExampleDto
import com.talegloss.app.data.api.ExpressionDto

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(top = 12.dp, bottom = 2.dp),
    )
}

@Composable
fun SpeakButton(onClick: () -> Unit, slow: Boolean = false) {
    IconButton(onClick = onClick) {
        Icon(
            if (slow) Icons.Filled.SlowMotionVideo else Icons.AutoMirrored.Filled.VolumeUp,
            contentDescription = if (slow) "Say slowly" else "Say",
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Tags(tags: List<String>) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        tags.filter { it.isNotBlank() }.forEach { AssistChip(onClick = {}, label = { Text(it) }) }
    }
}

@Composable
fun ExpressionCard(e: ExpressionDto, onSpeak: () -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(e.text, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                SpeakButton(onSpeak)
            }
            Text(e.meaning, style = MaterialTheme.typography.bodyLarge)
            if (e.literal.isNotBlank()) {
                Text(
                    "Literally: ${e.literal}",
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
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(e.target, style = MaterialTheme.typography.bodyLarge)
            Text(e.english, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SpeakButton(onSpeak)
    }
}

/** Details for one word: used by the translator and the reader. */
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
    content: @Composable () -> Unit = {},
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(word.term, style = MaterialTheme.typography.displaySmall)
                    val sub = listOf(word.lemma.takeIf { it != word.term }, word.partOfSpeech)
                        .filterNotNull().filter { it.isNotBlank() }.joinToString(" · ")
                    if (sub.isNotEmpty()) {
                        Text(sub, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                SpeakButton({ onSpeak(false) })
                SpeakButton({ onSpeak(true) }, slow = true)
            }
            Text(word.meaning, style = MaterialTheme.typography.headlineMedium)
            if (word.notes.isNotBlank()) Text(word.notes, style = MaterialTheme.typography.bodyMedium)
            word.extra.forEach { (label, value) ->
                if (value.isNotBlank()) {
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    SectionLabel(label)
                    Text(value, style = MaterialTheme.typography.bodyMedium)
                }
            }
            content()
            FilledTonalButton(onClick = onSave, enabled = !saved, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Icon(if (saved) Icons.Filled.BookmarkAdded else Icons.Filled.BookmarkAdd, contentDescription = null)
                Text(if (saved) "  Saved to your words" else "  Save to my words")
            }
        }
    }
}
