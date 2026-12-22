package com.talegloss.app.ui.translate

import android.content.ClipData
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talegloss.app.R
import com.talegloss.app.data.api.TranslateResponseDto
import com.talegloss.app.data.api.VocabItemDto
import com.talegloss.app.ui.components.BackHeader
import com.talegloss.app.ui.components.Button
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.ExampleRow
import com.talegloss.app.ui.components.FilledTonalButton
import com.talegloss.app.ui.components.GlossChip
import com.talegloss.app.ui.components.GlossMark
import com.talegloss.app.ui.components.GlossText
import com.talegloss.app.ui.components.ListRow
import com.talegloss.app.ui.components.SectionHeader
import com.talegloss.app.ui.components.SpeakButton
import com.talegloss.app.ui.components.Tile
import com.talegloss.app.ui.components.WordDetails
import com.talegloss.app.ui.components.WordSheet
import com.talegloss.app.ui.components.dismissKeyboardOnTap
import com.talegloss.app.ui.components.findSpan
import com.talegloss.app.ui.components.rememberFieldText
import com.talegloss.app.ui.learn.UndoBar
import com.talegloss.app.ui.theme.Languages
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.LocalLanguage
import com.talegloss.app.ui.theme.TaleType
import kotlinx.coroutines.launch

/**
 * Look up: a word or a sentence in, what it means out. Opened over any tab, and by text shared
 * from another app. [onPractice] opens pronunciation practice for the target-language side.
 */
@Composable
fun TranslateScreen(
    onBack: () -> Unit,
    vm: TranslateViewModel = hiltViewModel(),
    onPractice: ((text: String, language: String) -> Unit)? = null,
) {
    val s by vm.state.collectAsStateWithLifecycle()
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var openWord by remember { mutableStateOf<VocabItemDto?>(null) }
    val copied = stringResource(R.string.translate_copied)
    val r = s.response
    LaunchedEffect(s.message) {
        s.message?.let { snackbar.showSnackbar(it); vm.dismissMessage() }
    }
    // From an answer, Back returns to the question; when another app asked it, to that app.
    val toQuestion = r != null && !s.fromShare
    BackHandler(enabled = toQuestion) { vm.backToQuestion() }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().imePadding().dismissKeyboardOnTap()) {
            BackHeader(stringResource(R.string.lookup_title), { if (toQuestion) vm.backToQuestion() else onBack() }) {
                if (r != null) {
                    IconButton(onClick = {
                        scope.launch {
                            val text = r.result.naturalTranslation
                            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(text, text)))
                            // Android 13 and later confirm copies themselves.
                            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) snackbar.showSnackbar(copied)
                        }
                    }) { Icon(Icons.Outlined.ContentCopy, stringResource(R.string.lookup_copy)) }
                }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
                if (r != null) {
                    Answer(r, s.saved, vm, { openWord = it }, onPractice?.let { go -> { vm.practiceTarget()?.let { (text, lang) -> go(text, lang) } } })
                } else {
                    Ask(s, vm)
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
        UndoBar(
            s.removed.ifEmpty { null },
            stringResource(if (s.removed.size == 1) R.string.lookup_removed_one else R.string.lookup_removed_all),
            vm::undo,
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding(),
        )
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

@Composable
private fun Ask(s: TranslateState, vm: TranslateViewModel) {
    val look = LocalLanguage.current
    val candy = LocalCandy.current
    val clipboard = LocalClipboard.current
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (s.input.isEmpty()) runCatching { focus.requestFocus() } }
    val name = look.englishName.substringBefore(" (")
    val search = { if (s.input.isNotBlank() && !s.busy) { keyboard?.hide(); vm.translate() } }
    val (input, setInput) = rememberFieldText(s.input, vm::setInput)
    OutlinedTextField(
        value = input,
        onValueChange = setInput,
        placeholder = { Text(stringResource(R.string.lookup_placeholder, name), style = MaterialTheme.typography.bodyLarge) },
        trailingIcon = if (s.input.isNotEmpty()) {
            { IconButton(onClick = vm::clear) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.translate_clear)) } }
        } else null,
        shape = RoundedCornerShape(20.dp),
        textStyle = TaleType.study.copy(localeList = look.locale),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { search() }),
        modifier = Modifier.fillMaxWidth().heightIn(min = 132.dp).focusRequester(focus)
            // A real keyboard's Enter searches too; with Shift it starts a new line.
            .onPreviewKeyEvent { key ->
                val enter = (key.key == Key.Enter || key.key == Key.NumPadEnter) && !key.isShiftPressed
                if (enter && key.type == KeyEventType.KeyDown) search()
                enter
            },
    )
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        FilledTonalButton(onClick = {
            scope.launch {
                clipboard.getClipEntry()?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()?.let(vm::setInput)
            }
        }) {
            Icon(Icons.Outlined.ContentPaste, contentDescription = null, modifier = Modifier.size(20.dp))
            Text(stringResource(R.string.translate_paste), modifier = Modifier.padding(start = 8.dp))
        }
        Button(onClick = search, enabled = s.input.isNotBlank() && !s.busy) {
            if (s.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text(stringResource(R.string.translate_action))
        }
    }
    ErrorNote(s.error, Modifier.padding(top = 12.dp), onRetry = search.takeIf { s.input.isNotBlank() })
    if (s.history.isNotEmpty()) {
        SectionHeader(stringResource(R.string.translate_recent), action = stringResource(R.string.lookup_clear_recent), onAction = vm::clearHistory)
        s.history.forEach { item ->
            val lang = Languages.look(item.language)
            ListRow(
                item.inputText,
                sub = item.naturalTranslation,
                onClick = { vm.open(item) },
                titleStyle = TaleType.study.copy(localeList = lang.locale),
                end = {
                    IconButton(onClick = { vm.hide(item) }) {
                        Icon(Icons.Filled.Close, stringResource(R.string.translate_remove_history), tint = candy.accentText.copy(alpha = 0.7f), modifier = Modifier.size(20.dp))
                    }
                },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Answer(
    r: TranslateResponseDto,
    saved: Set<String>,
    vm: TranslateViewModel,
    onWord: (VocabItemDto) -> Unit,
    onPractice: (() -> Unit)?,
) {
    val look = Languages.look(r.language)
    val candy = LocalCandy.current
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    val result = r.result
    val target = vm.practiceTarget()?.first ?: r.inputText
    val english = if (target == r.inputText.trim()) result.naturalTranslation else r.inputText
    var more by rememberSaveable { mutableStateOf(false) }

    // Set phrases first; a sentence without any gets its two most useful words glossed instead.
    val marks = result.expressions.mapNotNull { e -> findSpan(target, e.text)?.let { GlossMark(it, e.meaning) } }
        .ifEmpty { result.vocabulary.mapNotNull { w -> findSpan(target, w.text)?.let { GlossMark(it, w.meaning) } }.take(2) }
        .sortedBy { it.range.first }
        .fold(emptyList<GlossMark>()) { kept, m -> if (kept.none { it.range.last >= m.range.first }) kept + m else kept }
        // The whole sentence needs no gloss: its meaning is the next line.
        .filter { it.range.last - it.range.first + 1 < target.trimEnd('.', '!', '?', ' ').length }
    GlossText(AnnotatedString(target), marks, style = TaleType.studyLarge.copy(fontSize = 25.sp, lineHeight = 36.sp, localeList = look.locale))
    Text(english, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 16.dp))
    if (result.literalTranslation.isNotBlank() && !result.literalTranslation.equals(result.naturalTranslation, ignoreCase = true)) {
        Text(stringResource(R.string.common_word_for_word, result.literalTranslation), style = MaterialTheme.typography.bodyMedium, color = soft, modifier = Modifier.padding(top = 6.dp))
    }
    Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        FilledTonalButton(onClick = vm::speakTarget, modifier = Modifier.weight(1f)) {
            Icon(Icons.AutoMirrored.Outlined.VolumeUp, contentDescription = null, modifier = Modifier.size(20.dp))
            Text(stringResource(R.string.learn_hear_it), modifier = Modifier.padding(start = 8.dp))
        }
        if (onPractice != null) {
            FilledTonalButton(onClick = onPractice, modifier = Modifier.weight(1f)) {
                Icon(Icons.Outlined.Mic, contentDescription = null, modifier = Modifier.size(20.dp))
                Text(stringResource(R.string.practice_title), modifier = Modifier.padding(start = 8.dp))
            }
        }
    }
    if (result.confidence == "low") {
        Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = candy.onWrongTint)
            Text(stringResource(R.string.translate_low_confidence), style = MaterialTheme.typography.bodyMedium, color = candy.onWrongTint)
        }
    }
    if (result.naturalness == "unnatural" || result.naturalness == "understandable") {
        Tile(onClick = null, modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) {
            Column(Modifier.padding(18.dp)) {
                Text(stringResource(if (result.naturalness == "unnatural") R.string.translate_unnatural else R.string.translate_understandable), style = MaterialTheme.typography.titleSmall)
                Text(result.naturalnessNote, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    result.expressions.forEach { e ->
        Tile(onClick = null, modifier = Modifier.fillMaxWidth().padding(top = 14.dp)) {
            Column(Modifier.padding(start = 18.dp, end = 10.dp, top = 8.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(e.text, style = TaleType.study.copy(localeList = look.locale), modifier = Modifier.weight(1f))
                    if (e.text in saved) Text(stringResource(R.string.translate_saved_word), style = MaterialTheme.typography.labelLarge, color = candy.onCorrectTint, modifier = Modifier.padding(12.dp))
                    else TextButton(onClick = { vm.save(VocabItemDto(e.text, e.text, "expression", e.meaning, e.usage)) }) { Text(stringResource(R.string.lookup_save), color = candy.accentText) }
                }
                Text(e.meaning, style = MaterialTheme.typography.titleSmall)
                val why = listOf(if (e.literal.isNotBlank()) stringResource(R.string.common_word_for_word, e.literal.trimEnd('.')) + "." else "", e.usage)
                Text(why.filter { it.isNotBlank() }.joinToString(" "), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(end = 8.dp))
                val where = listOf(e.formality, e.region).filter { it.isNotBlank() }.joinToString(". ") { it.trimEnd('.').replaceFirstChar { c -> c.uppercase() } }
                if (where.isNotBlank()) Text("$where.", style = MaterialTheme.typography.labelMedium, color = soft)
            }
        }
    }
    if (result.expressions.isEmpty() && result.explanation.isNotBlank()) {
        Text(result.explanation, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 16.dp))
    }
    if (result.alternatives.isNotEmpty()) {
        SectionHeader(stringResource(R.string.lookup_another_way))
        result.alternatives.forEachIndexed { i, a ->
            ListRow(
                a.text,
                sub = a.whenToUse,
                titleStyle = TaleType.study.copy(localeList = look.locale),
                divider = i < result.alternatives.lastIndex,
                end = { SpeakButton({ vm.speak(a.text) }) },
            )
        }
    }
    if (result.vocabulary.isNotEmpty() || result.examples.isNotEmpty() || result.regionalNotes.isNotEmpty() || result.expressions.isNotEmpty()) {
        TextButton(onClick = { more = !more }, modifier = Modifier.padding(top = 8.dp).offset(x = (-12).dp)) {
            Text(stringResource(if (more) R.string.lookup_less else R.string.lookup_more), color = candy.accentText)
        }
    }
    AnimatedVisibility(more) {
        Column {
            if (result.expressions.isNotEmpty() && result.explanation.isNotBlank()) Text(result.explanation, style = MaterialTheme.typography.bodyLarge)
            val manner = listOf(result.formality, result.tone).filter { it.isNotBlank() }
            if (manner.isNotEmpty()) Text(manner.joinToString(", ").replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.labelMedium, color = soft, modifier = Modifier.padding(top = 6.dp))
            if (result.vocabulary.isNotEmpty()) {
                SectionHeader(stringResource(R.string.lookup_words))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    result.vocabulary.forEach { w -> GlossChip(w.text, w.meaning, onClick = { onWord(w) }) }
                }
            }
            if (result.examples.isNotEmpty()) {
                SectionHeader(stringResource(R.string.translate_examples))
                result.examples.forEach { ExampleRow(it) { vm.speak(it.target) } }
            }
            if (result.regionalNotes.isNotEmpty()) {
                SectionHeader(stringResource(R.string.translate_regional_notes))
                result.regionalNotes.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 6.dp)) }
            }
        }
    }
}
