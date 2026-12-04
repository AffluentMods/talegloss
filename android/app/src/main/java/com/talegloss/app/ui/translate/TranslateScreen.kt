package com.talegloss.app.ui.translate

import android.content.ClipData
import android.os.Build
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talegloss.app.R
import com.talegloss.app.data.api.TranslationResultDto
import com.talegloss.app.data.api.VocabItemDto
import com.talegloss.app.ui.components.Button
import com.talegloss.app.ui.components.ChoiceChip
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.ExampleRow
import com.talegloss.app.ui.components.ExpressionCard
import com.talegloss.app.ui.components.OutlinedButton
import com.talegloss.app.ui.components.Pill
import com.talegloss.app.ui.components.ScreenHeader
import com.talegloss.app.ui.components.SectionLabel
import com.talegloss.app.ui.components.SpeakButton
import com.talegloss.app.ui.components.Tile
import com.talegloss.app.ui.components.WordDetails
import com.talegloss.app.ui.components.WordSheet
import com.talegloss.app.ui.components.dismissKeyboardOnTap
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.LocalLanguage
import com.talegloss.app.ui.theme.TaleType
import kotlinx.coroutines.launch

/**
 * The translator. [onPractice] opens pronunciation practice for the target-language side of the
 * current translation (text, language tag); without it the Practice action is hidden.
 */
@Composable
fun TranslateScreen(
    vm: TranslateViewModel = hiltViewModel(),
    onPractice: ((text: String, language: String) -> Unit)? = null,
) {
    val s by vm.state.collectAsStateWithLifecycle()
    val clipboard = LocalClipboard.current
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var openWord by remember { mutableStateOf<VocabItemDto?>(null) }
    val look = LocalLanguage.current
    val candy = LocalCandy.current
    val copied = stringResource(R.string.translate_copied)

    LaunchedEffect(s.message) {
        s.message?.let { snackbar.showSnackbar(it); vm.dismissMessage() }
    }

    Column(Modifier.fillMaxSize().imePadding().dismissKeyboardOnTap()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            ScreenHeader(
                stringResource(R.string.tab_translate),
                subtitle = stringResource(R.string.translate_subtitle, look.englishName),
            )
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // The field sits in a chunky card like everything else you can touch.
                Tile(onClick = null, modifier = Modifier.fillMaxWidth()) {
                    Column {
                        TextField(
                            value = s.input,
                            onValueChange = vm::setInput,
                            placeholder = { Text(stringResource(R.string.translate_placeholder, look.englishName)) },
                            trailingIcon = if (s.input.isNotEmpty()) {
                                {
                                    IconButton(onClick = vm::clear) {
                                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.translate_clear))
                                    }
                                }
                            } else null,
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
                        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = {
                                scope.launch {
                                    clipboard.getClipEntry()?.clipData?.takeIf { it.itemCount > 0 }
                                        ?.getItemAt(0)?.text?.toString()?.let(vm::setInput)
                                }
                            }) {
                                Icon(Icons.Filled.ContentPaste, contentDescription = null, tint = candy.accentText, modifier = Modifier.size(18.dp))
                                Text(
                                    stringResource(R.string.translate_paste),
                                    color = candy.accentText,
                                    maxLines = 1,
                                    modifier = Modifier.padding(start = 6.dp),
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            Button(
                                onClick = {
                                    keyboard?.hide() // keep the result visible
                                    vm.translate()
                                },
                                enabled = s.input.isNotBlank() && !s.busy,
                                modifier = Modifier.heightIn(min = 44.dp),
                            ) {
                                if (s.busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = candy.accentText)
                                else Text(stringResource(R.string.translate_action), maxLines = 1)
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
                        onCopy = {
                            scope.launch {
                                val text = r.result.naturalTranslation
                                clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(text, text)))
                                // Android 13 and later confirm copies themselves.
                                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) snackbar.showSnackbar(copied)
                            }
                        },
                        onPractice = onPractice?.let { go -> { vm.practiceTarget()?.let { (text, lang) -> go(text, lang) } } },
                    )
                } else if (s.history.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                        Text(stringResource(R.string.translate_recent), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        TextButton(onClick = vm::clearHistory) {
                            Text(stringResource(R.string.translate_clear_history), color = candy.accentText)
                        }
                    }
                    s.history.forEach { item ->
                        Tile(onClick = { vm.open(item) }, modifier = Modifier.fillMaxWidth()) {
                            Row(
                                Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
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
                                IconButton(onClick = { vm.hide(item) }) {
                                    Icon(
                                        Icons.Filled.Close,
                                        contentDescription = stringResource(R.string.translate_remove_history),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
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
    onCopy: () -> Unit,
    onPractice: (() -> Unit)?,
) {
    val look = LocalLanguage.current
    val candy = LocalCandy.current
    Tile(onClick = null, tonal = true, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.translate_natural_meaning), style = MaterialTheme.typography.labelLarge, color = candy.accentText)
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    result.naturalTranslation,
                    style = TaleType.studyLarge.copy(fontSize = 24.sp, lineHeight = 32.sp, localeList = look.locale),
                    modifier = Modifier.weight(1f),
                )
                SpeakButton(onSpeakTarget)
            }
            if (result.literalTranslation.isNotBlank() && result.literalTranslation != result.naturalTranslation) {
                Text(
                    stringResource(R.string.common_word_for_word, result.literalTranslation),
                    style = MaterialTheme.typography.bodyMedium,
                    fontStyle = FontStyle.Italic,
                )
            }
            // Wraps onto two lines on a narrow phone or with large text rather than clipping.
            FlowRow(
                Modifier.padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (onPractice != null) {
                    Button(onClick = onPractice, modifier = Modifier.heightIn(min = 44.dp)) {
                        Icon(Icons.Filled.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(stringResource(R.string.translate_practice), maxLines = 1, modifier = Modifier.padding(start = 6.dp))
                    }
                }
                OutlinedButton(onClick = onCopy, modifier = Modifier.heightIn(min = 44.dp)) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.translate_copy), maxLines = 1, modifier = Modifier.padding(start = 6.dp))
                }
            }
        }
    }
    if (result.confidence == "low") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Filled.WarningAmber, contentDescription = null, tint = MaterialTheme.colorScheme.error)
            Text(stringResource(R.string.translate_low_confidence), color = MaterialTheme.colorScheme.error)
        }
    }
    Text(result.explanation, style = MaterialTheme.typography.bodyLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(result.formality, result.tone).filter { it.isNotBlank() }.forEach { Pill(it.replaceFirstChar { c -> c.uppercase() }) }
    }

    when (result.naturalness) {
        "understandable", "unnatural" -> {
            SectionLabel(
                stringResource(
                    if (result.naturalness == "unnatural") R.string.translate_unnatural else R.string.translate_understandable,
                ),
            )
            Text(result.naturalnessNote, style = MaterialTheme.typography.bodyMedium)
        }
        "natural" -> if (result.naturalnessNote.isNotBlank()) {
            SectionLabel(stringResource(R.string.translate_natural))
            Text(result.naturalnessNote, style = MaterialTheme.typography.bodyMedium)
        }
    }

    if (result.expressions.isNotEmpty()) {
        SectionLabel(stringResource(R.string.translate_expressions))
        result.expressions.forEach { ExpressionCard(it) { onSpeak(it.text) } }
    }
    if (result.vocabulary.isNotEmpty()) {
        SectionLabel(stringResource(R.string.translate_words))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            result.vocabulary.forEach { w ->
                val isSaved = w.text in saved
                // Saved words light up with a tick instead of a "(saved)" suffix.
                ChoiceChip(
                    selected = isSaved,
                    onClick = { onWord(w) },
                    label = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (isSaved) {
                                Icon(
                                    Icons.Filled.Check,
                                    contentDescription = stringResource(R.string.translate_saved_word),
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                            }
                            Text(w.text, style = MaterialTheme.typography.labelLarge.copy(localeList = look.locale))
                        }
                    },
                )
            }
        }
    }
    if (result.alternatives.isNotEmpty()) {
        SectionLabel(stringResource(R.string.translate_alternatives))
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
        SectionLabel(stringResource(R.string.translate_examples))
        result.examples.forEach { ExampleRow(it) { onSpeak(it.target) } }
    }
    if (result.regionalNotes.isNotEmpty()) {
        SectionLabel(stringResource(R.string.translate_regional_notes))
        result.regionalNotes.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
    }
}
