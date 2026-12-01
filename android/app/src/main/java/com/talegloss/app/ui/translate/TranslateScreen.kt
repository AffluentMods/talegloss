package com.talegloss.app.ui.translate

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talegloss.app.data.api.TranslationResultDto
import com.talegloss.app.data.api.VocabItemDto
import com.talegloss.app.ui.components.ExampleRow
import com.talegloss.app.ui.components.ExpressionCard
import com.talegloss.app.ui.components.SectionLabel
import com.talegloss.app.ui.components.SpeakButton
import com.talegloss.app.ui.components.Tags
import com.talegloss.app.ui.components.WordDetails
import com.talegloss.app.ui.components.WordSheet

private val LANGS = listOf("es-MX" to "Español (MX)", "de-DE" to "Deutsch")

@Composable
fun TranslateScreen(vm: TranslateViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val clipboard = LocalClipboard.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var openWord by remember { mutableStateOf<VocabItemDto?>(null) }

    LaunchedEffect(s.message) {
        s.message?.let { snackbar.showSnackbar(it); vm.dismissMessage() }
    }

    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Translate", style = MaterialTheme.typography.headlineMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                LANGS.forEach { (code, label) ->
                    FilterChip(selected = s.language == code, onClick = { vm.setLanguage(code) }, label = { Text(label) })
                }
                Text("⇄ English", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OutlinedTextField(
                value = s.input,
                onValueChange = vm::setInput,
                placeholder = { Text("Type or paste text in either language") },
                modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
                textStyle = MaterialTheme.typography.bodyLarge,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                trailingIcon = {
                    Column {
                        if (s.input.isNotEmpty()) {
                            IconButton(onClick = vm::clear) { Icon(Icons.Filled.Close, contentDescription = "Clear") }
                        }
                        IconButton(onClick = {
                            scope.launch {
                                clipboard.getClipEntry()?.clipData?.takeIf { it.itemCount > 0 }
                                    ?.getItemAt(0)?.text?.toString()?.let(vm::setInput)
                            }
                        }) {
                            Icon(Icons.Filled.ContentPaste, contentDescription = "Paste")
                        }
                    }
                },
            )
            Button(
                onClick = {
                    keyboard?.hide() // keep the result visible
                    vm.translate()
                },
                enabled = s.input.isNotBlank() && !s.busy,
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                if (s.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text("Translate")
            }
            s.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            val r = s.response
            if (r != null) {
                Result(
                    result = r.result,
                    saved = s.saved,
                    onSpeakTarget = vm::speakTarget,
                    onSpeak = { vm.speak(it) },
                    onWord = { openWord = it },
                )
            } else if (s.history.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionLabel("Recent", Modifier.weight(1f))
                    TextButton(onClick = vm::clearHistory) { Text("Clear") }
                }
                s.history.forEach { item ->
                    Row(
                        Modifier.fillMaxWidth().clickable { vm.open(item) }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(item.inputText, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(
                                item.naturalTranslation,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(onClick = { vm.hide(item) }) { Icon(Icons.Filled.Close, contentDescription = "Remove") }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
        SnackbarHost(snackbar)
    }

    openWord?.let { w ->
        WordSheet(
            word = WordDetails(w.text, w.lemma, w.partOfSpeech, w.meaning, w.notes),
            saved = w.text in s.saved,
            onDismiss = { openWord = null },
            onSpeak = { slow -> vm.speak(w.text, slow) },
            onSave = { vm.save(w) },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Result(
    result: TranslationResultDto,
    saved: Set<String>,
    onSpeakTarget: () -> Unit,
    onSpeak: (String) -> Unit,
    onWord: (VocabItemDto) -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Text(result.naturalTranslation, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                SpeakButton(onSpeakTarget)
            }
            if (result.literalTranslation.isNotBlank() && result.literalTranslation != result.naturalTranslation) {
                Text(
                    "Literally: ${result.literalTranslation}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontStyle = FontStyle.Italic,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    if (result.confidence == "low") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Filled.WarningAmber, contentDescription = null, tint = MaterialTheme.colorScheme.error)
            Text("The tutor isn't sure about this one.", color = MaterialTheme.colorScheme.error)
        }
    }
    Text(result.explanation, style = MaterialTheme.typography.bodyLarge)
    Tags(listOf(result.formality, result.tone))

    when (result.naturalness) {
        "understandable", "unnatural" -> {
            SectionLabel(if (result.naturalness == "unnatural") "Not how natives say it" else "Understandable, but…")
            Text(result.naturalnessNote, style = MaterialTheme.typography.bodyMedium)
        }
        "natural" -> if (result.naturalnessNote.isNotBlank()) {
            SectionLabel("Natural")
            Text(result.naturalnessNote, style = MaterialTheme.typography.bodyMedium)
        }
    }

    if (result.expressions.isNotEmpty()) {
        SectionLabel("Expressions")
        result.expressions.forEach { ExpressionCard(it) { onSpeak(it.text) } }
    }
    if (result.vocabulary.isNotEmpty()) {
        SectionLabel("Words · tap for details")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            result.vocabulary.forEach { w ->
                SuggestionChip(
                    onClick = { onWord(w) },
                    label = { Text(if (w.text in saved) "${w.text} ✓" else w.text) },
                )
            }
        }
    }
    if (result.alternatives.isNotEmpty()) {
        SectionLabel("Other ways to say it")
        result.alternatives.forEach { a ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(a.text, style = MaterialTheme.typography.bodyLarge)
                    Text(a.whenToUse, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                SpeakButton({ onSpeak(a.text) })
            }
        }
    }
    if (result.examples.isNotEmpty()) {
        SectionLabel("Examples")
        result.examples.forEach { ExampleRow(it) { onSpeak(it.target) } }
    }
    if (result.regionalNotes.isNotEmpty()) {
        SectionLabel("Regional notes")
        result.regionalNotes.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
    }
}
