package com.talegloss.app.ui.learn

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talegloss.app.data.api.MessageDto
import com.talegloss.app.data.api.VocabItemDto
import com.talegloss.app.ui.components.BackHeader
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.WordDetails
import com.talegloss.app.ui.components.WordSheet
import com.talegloss.app.ui.theme.Languages

@Composable
fun TutorChatScreen(onBack: () -> Unit, onTalk: (String) -> Unit = {}, vm: TutorChatViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    val look = Languages.look(s.language)
    var openWord by remember { mutableStateOf<Pair<VocabItemDto, String>?>(null) }
    val dictation = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { heard ->
            vm.setDraft((s.draft + " " + heard).trim())
        }
    }

    LaunchedEffect(s.messages.size, s.sending) {
        // The list holds the greeting only while empty, then the messages and the typing dots.
        val count = s.messages.size + if (s.sending) 1 else 0
        if (count > 0) list.animateScrollToItem(count - 1)
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        BackHeader(s.title.ifBlank { "Conversation" }, onBack) {
            vm.conversationId?.let { id ->
                TextButton(onClick = { onTalk(id) }) {
                    Icon(Icons.Outlined.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text("Talk out loud", modifier = Modifier.padding(start = 6.dp))
                }
            }
        }
        Text(
            "${look.englishName} · corrections: ${CORRECTION_MODES.toMap()[s.correctionMode]?.lowercase() ?: s.correctionMode}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 60.dp, bottom = 8.dp),
        )
        LazyColumn(
            state = list,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (s.messages.isEmpty()) item(key = "greeting") {
                    Column(Modifier.fillMaxWidth().padding(vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        com.talegloss.app.ui.components.Art("mascot_wave", Modifier.size(132.dp).padding(bottom = 12.dp))
                        Text(look.hello.ifBlank { "Say hello to begin." }, style = MaterialTheme.typography.headlineSmall.copy(localeList = look.locale))
                        Text("Say hello to begin. Write or speak in ${look.englishName}, or ask in English.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(top = 4.dp, start = 12.dp, end = 12.dp))
                    }
            }
            items(s.messages, key = { it.id }) { m -> Bubble(m, look.locale, onSpeak = { vm.speak(it) }, onWord = { w -> openWord = w to m.content }) }
            if (s.sending) {
                item {
                    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                        CircularProgressIndicator(Modifier.padding(14.dp).size(18.dp), strokeWidth = 2.dp)
                    }
                }
            }
        }
        ErrorNote(s.error, Modifier.padding(horizontal = 16.dp))
        Row(
            Modifier.navigationBarsPadding().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextField(
                value = s.draft,
                onValueChange = vm::setDraft,
                placeholder = { Text("Message", maxLines = 1) },
                shape = RoundedCornerShape(26.dp),
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ),
                textStyle = MaterialTheme.typography.bodyLarge.copy(localeList = look.locale),
                trailingIcon = {
                    IconButton(onClick = {
                        val intent = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, s.language)
                            .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Speak ${look.englishName}")
                        runCatching { dictation.launch(intent) }
                    }) { Icon(Icons.Outlined.Mic, "Speak instead of typing") }
                },
                modifier = Modifier.weight(1f),
                maxLines = 5,
            )
            FilledIconButton(
                onClick = vm::send,
                enabled = s.draft.isNotBlank() && !s.sending,
                modifier = Modifier.padding(start = 8.dp).size(52.dp),
            ) { Icon(Icons.AutoMirrored.Filled.Send, "Send") }
        }
    }

    openWord?.let { (w, context) ->
        WordSheet(
            word = WordDetails(w.text, w.lemma, w.partOfSpeech, w.meaning, w.notes),
            saved = w.text in s.saved,
            onDismiss = { openWord = null },
            onSpeak = { slow -> vm.speak(w.text, slow) },
            onSave = { vm.save(w, context) },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Bubble(m: MessageDto, locale: androidx.compose.ui.text.intl.LocaleList, onSpeak: (String) -> Unit, onWord: (VocabItemDto) -> Unit) {
    val mine = m.role == "user"
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(Modifier.widthIn(max = 340.dp), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
            Surface(
                shape = RoundedCornerShape(
                    topStart = 22.dp, topEnd = 22.dp,
                    bottomStart = if (mine) 22.dp else 6.dp,
                    bottomEnd = if (mine) 6.dp else 22.dp,
                ),
                color = if (mine) colors.primary else colors.surfaceContainerHigh,
                contentColor = if (mine) colors.onPrimary else colors.onSurface,
            ) {
                Row(Modifier.padding(start = 16.dp, end = if (mine) 16.dp else 4.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.Top) {
                    Text(m.content, style = MaterialTheme.typography.bodyLarge.copy(localeList = locale), modifier = Modifier.weight(1f, fill = false))
                    if (!mine) {
                        IconButton(onClick = { onSpeak(m.content) }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.AutoMirrored.Filled.VolumeUp, "Say it", modifier = Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                        }
                    }
                }
            }
            m.corrections.forEach { c ->
                Column(
                    Modifier.padding(top = 6.dp).clip(RoundedCornerShape(16.dp)).background(colors.tertiaryContainer).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text("Correction", style = MaterialTheme.typography.labelMedium, color = colors.onTertiaryContainer)
                    Text(
                        buildAnnotatedString {
                            withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough, color = colors.onSurfaceVariant)) { append(c.original) }
                            append("  ")
                            withStyle(SpanStyle(color = colors.onTertiaryContainer)) { append(c.corrected) }
                        },
                        style = MaterialTheme.typography.bodyLarge.copy(localeList = locale),
                    )
                    Text(c.explanation, style = MaterialTheme.typography.bodySmall, color = colors.onSurface)
                }
            }
            if (m.cardsAdded.isNotEmpty()) {
                Text(
                    "Added to your flashcards: ${m.cardsAdded.joinToString(", ")}",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            if (m.newVocabulary.isNotEmpty()) {
                FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    m.newVocabulary.forEach { w ->
                        Surface(onClick = { onWord(w) }, shape = CircleShape, color = colors.surfaceContainerLow, border = androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant)) {
                            Text(w.text, style = MaterialTheme.typography.labelLarge.copy(localeList = locale), modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                        }
                    }
                }
            }
        }
    }
}
