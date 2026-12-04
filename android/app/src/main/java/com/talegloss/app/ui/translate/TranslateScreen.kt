package com.talegloss.app.ui.translate

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.WarningAmber
import com.talegloss.app.ui.components.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SuggestionChip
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talegloss.app.data.api.TranslationResultDto
import com.talegloss.app.data.api.VocabItemDto
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.dismissKeyboardOnTap
import com.talegloss.app.ui.components.ExampleRow
import com.talegloss.app.ui.components.ExpressionCard
import com.talegloss.app.ui.components.Pill
import com.talegloss.app.ui.components.ScreenHeader
import com.talegloss.app.ui.components.SectionLabel
import com.talegloss.app.ui.components.SpeakButton
import com.talegloss.app.ui.components.WordDetails
import com.talegloss.app.ui.components.WordSheet
import com.talegloss.app.ui.theme.LocalLanguage
import com.talegloss.app.ui.theme.TaleType
import kotlinx.coroutines.launch

@Composable
fun TranslateScreen(vm: TranslateViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val clipboard = LocalClipboard.current
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var openWord by remember { mutableStateOf<VocabItemDto?>(null) }
    val look = LocalLanguage.current

    LaunchedEffect(s.message) {
        s.message?.let { snackbar.showSnackbar(it); vm.dismissMessage() }
    }

    Column(Modifier.fillMaxSize().imePadding().dismissKeyboardOnTap()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            ScreenHeader("Translate", subtitle = "Between ${look.englishName} and English. The direction is detected for you.")
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline), // a field: outline at 3:1
                ) {
                    Column {
                        TextField(
                            value = s.input,
                            onValueChange = vm::setInput,
                            placeholder = { Text("Type or paste ${look.englishName} or English") },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 132.dp),
                            textStyle = TaleType.study.copy(localeList = look.locale),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                            ),
                        )
                        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = {
                                scope.launch {
                                    clipboard.getClipEntry()?.clipData?.takeIf { it.itemCount > 0 }
                                        ?.getItemAt(0)?.text?.toString()?.let(vm::setInput)
                                }
                            }) {
                                Icon(Icons.Filled.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                                Text("Paste", modifier = Modifier.padding(start = 6.dp))
                            }
                            if (s.input.isNotEmpty()) TextButton(onClick = vm::clear) { Text("Clear") }
                            Spacer(Modifier.weight(1f))
                            Button(
                                onClick = {
                                    keyboard?.hide() // keep the result visible
                                    vm.translate()
                                },
                                enabled = s.input.isNotBlank() && !s.busy,
                                modifier = Modifier.heightIn(min = 44.dp),
                            ) {
                                if (s.busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                                else Text("Translate")
                            }
                        }
                    }
                }
                ErrorNote(s.error)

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
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                        Text("Recent", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        TextButton(onClick = vm::clearHistory) { Text("Clear history") }
                    }
                    s.history.forEach { item ->
                        Surface(onClick = { vm.open(item) }, color = Color.Transparent) {
                            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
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
                                IconButton(onClick = { vm.hide(item) }) {
                                    Icon(Icons.Filled.Close, contentDescription = "Remove from history", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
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
    val look = LocalLanguage.current
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Natural meaning", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    result.naturalTranslation,
                    style = TaleType.studyLarge.copy(fontSize = 24.sp, lineHeight = 32.sp, localeList = look.locale),
                    modifier = Modifier.weight(1f),
                )
                SpeakButton(onSpeakTarget)
            }
            if (result.literalTranslation.isNotBlank() && result.literalTranslation != result.naturalTranslation) {
                Text("Word for word: ${result.literalTranslation}", style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic)
            }
        }
    }
    if (result.confidence == "low") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Filled.WarningAmber, contentDescription = null, tint = MaterialTheme.colorScheme.error)
            Text("The tutor isn't sure about this one. Double-check it.", color = MaterialTheme.colorScheme.error)
        }
    }
    Text(result.explanation, style = MaterialTheme.typography.bodyLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(result.formality, result.tone).filter { it.isNotBlank() }.forEach { Pill(it.replaceFirstChar { c -> c.uppercase() }) }
    }

    when (result.naturalness) {
        "understandable", "unnatural" -> {
            SectionLabel(if (result.naturalness == "unnatural") "Not how native speakers say it" else "Understandable, but not quite natural")
            Text(result.naturalnessNote, style = MaterialTheme.typography.bodyMedium)
        }
        "natural" -> if (result.naturalnessNote.isNotBlank()) {
            SectionLabel("Sounds natural")
            Text(result.naturalnessNote, style = MaterialTheme.typography.bodyMedium)
        }
    }

    if (result.expressions.isNotEmpty()) {
        SectionLabel("Expressions")
        result.expressions.forEach { ExpressionCard(it) { onSpeak(it.text) } }
    }
    if (result.vocabulary.isNotEmpty()) {
        SectionLabel("Words. Tap one for details")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            result.vocabulary.forEach { w ->
                SuggestionChip(
                    onClick = { onWord(w) },
                    label = { Text(if (w.text in saved) "${w.text} (saved)" else w.text, style = MaterialTheme.typography.labelLarge.copy(localeList = look.locale)) },
                )
            }
        }
    }
    if (result.alternatives.isNotEmpty()) {
        SectionLabel("Other ways to say it")
        result.alternatives.forEach { a ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(a.text, style = TaleType.study.copy(fontSize = 18.sp, localeList = look.locale))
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
        result.regionalNotes.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
    }
}
