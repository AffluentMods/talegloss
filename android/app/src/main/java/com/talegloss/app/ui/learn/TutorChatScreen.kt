package com.talegloss.app.ui.learn

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talegloss.app.data.api.MessageDto
import com.talegloss.app.data.api.VocabItemDto
import com.talegloss.app.ui.components.SpeakButton
import com.talegloss.app.ui.components.WordDetails
import com.talegloss.app.ui.components.WordSheet

@Composable
fun TutorChatScreen(onBack: () -> Unit, vm: TutorChatViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    var openWord by remember { mutableStateOf<Pair<VocabItemDto, String>?>(null) }
    val dictation = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
    ) { r ->
        r.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { heard ->
            vm.setDraft((s.draft + " " + heard).trim())
        }
    }

    LaunchedEffect(s.messages.size) { if (s.messages.isNotEmpty()) list.animateScrollToItem(s.messages.lastIndex) }

    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Column {
                Text(s.title.ifBlank { "Conversation" }, style = MaterialTheme.typography.titleLarge)
                Text(
                    "${s.language} · corrections: ${CORRECTION_MODES.toMap()[s.correctionMode] ?: s.correctionMode}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        LazyColumn(
            state = list,
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (s.messages.isEmpty()) {
                item {
                    Text(
                        if (s.language.startsWith("de")) "Sag Hallo, um anzufangen. (Say hello to begin.)"
                        else "Saluda para empezar. (Say hello to begin.)",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
            items(s.messages, key = { it.id }) { m -> Bubble(m, onSpeak = vm::speak, onWord = { w -> openWord = w to m.content }) }
            if (s.sending) item { CircularProgressIndicator(Modifier.padding(12.dp).size(22.dp), strokeWidth = 2.dp) }
        }
        s.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp)) }
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = s.draft,
                onValueChange = vm::setDraft,
                placeholder = { Text("Write a message") },
                modifier = Modifier.weight(1f),
                maxLines = 5,
            )
            IconButton(onClick = {
                val intent = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, s.language)
                    .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Speak")
                runCatching { dictation.launch(intent) }
            }) { Icon(androidx.compose.material.icons.Icons.Filled.Mic, "Dictate") }
            IconButton(onClick = vm::send, enabled = s.draft.isNotBlank() && !s.sending) {
                Icon(Icons.AutoMirrored.Filled.Send, "Send")
            }
        }
    }

    openWord?.let { (w, context) ->
        WordSheet(
            word = WordDetails(w.text, w.lemma, w.partOfSpeech, w.meaning, w.notes),
            saved = w.text in s.saved,
            onDismiss = { openWord = null },
            onSpeak = { vm.speak(w.text) },
            onSave = { vm.save(w, context) },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Bubble(m: MessageDto, onSpeak: (String) -> Unit, onWord: (VocabItemDto) -> Unit) {
    val mine = m.role == "user"
    Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Card(
            modifier = Modifier.widthIn(max = 320.dp),
            colors = CardDefaults.cardColors(
                containerColor = if (mine) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                contentColor = if (mine) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
            ),
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.Top) {
                    Text(m.content, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f, fill = false))
                    if (!mine) SpeakButton({ onSpeak(m.content) })
                }
                m.corrections.forEach { c ->
                    Column {
                        Text("✎ ${c.original} → ${c.corrected}", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                        Text(c.explanation, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (m.newVocabulary.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        m.newVocabulary.forEach { w -> SuggestionChip(onClick = { onWord(w) }, label = { Text(w.text) }) }
                    }
                }
            }
        }
    }
}
