package com.talegloss.app.ui.notebook

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import com.talegloss.app.ui.components.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.talegloss.app.ui.components.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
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
import com.talegloss.app.data.api.EntryDto
import com.talegloss.app.data.api.StudySheetDto
import com.talegloss.app.data.api.WritingCheckDto
import com.talegloss.app.ink.InkCanvas
import com.talegloss.app.ink.rememberInkState
import com.talegloss.app.ui.components.BackHeader
import com.talegloss.app.ui.components.ChoiceChip
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.Pill
import com.talegloss.app.ui.components.SectionHeader
import com.talegloss.app.ui.components.Tile
import com.talegloss.app.ui.components.dismissKeyboardOnTap
import com.talegloss.app.R
import com.talegloss.app.ui.theme.Languages
import com.talegloss.app.ui.theme.LocalCandy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.style.TextOverflow
import com.talegloss.app.ui.components.Chunky
import com.talegloss.app.ui.theme.mix
import com.talegloss.app.ui.theme.TaleType
import kotlinx.coroutines.launch

@Composable
fun EntryScreen(onBack: () -> Unit, onOpen: (String) -> Unit, vm: EntryViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var confirmDelete by remember { mutableStateOf(false) }
    // Leaving saves, but waits only a moment for it: on a slow connection the save carries on
    // in the background and the screen closes anyway.
    var leaving by remember { mutableStateOf(false) }
    val leave: () -> Unit = {
        if (!leaving) {
            leaving = true
            val saving = vm.saveForLeaving()
            scope.launch { kotlinx.coroutines.withTimeoutOrNull(1200) { saving.join() }; onBack() }
        }
    }
    BackHandler(onBack = leave)
    LaunchedEffect(s.deleted) { if (s.deleted) onBack() }
    LaunchedEffect(s.openId) { s.openId?.let { vm.opened(); onOpen(it) } }

    val heading = stringResource(kindLabel(s.kind))
    Column(Modifier.fillMaxSize().imePadding()) {
        BackHeader(heading, leave) {
            if (s.busy == Busy.Saving) {
                Text(stringResource(R.string.notebook_saving), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (s.id != null) {
                IconButton(onClick = { confirmDelete = true }) {
                    Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.notebook_delete_entry))
                }
            }
        }
        ErrorNote(s.error, Modifier.padding(horizontal = 20.dp, vertical = 4.dp), onRetry = null)
        if (s.busy == Busy.Loading) {
            Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Column
        }
        if (s.kind == "study") {
            s.entry?.sheet?.let { StudySheetView(it, s.entry!!, vm) }
            return@Column
        }
        Editor(s, vm)
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.notebook_delete_title)) },
            text = { Text(stringResource(R.string.notebook_delete_body)) },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; vm.delete() }) {
                    Text(stringResource(R.string.notebook_delete_confirm), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text(stringResource(R.string.notebook_delete_keep), color = LocalCandy.current.accentText)
                }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Editor(s: EntryState, vm: EntryViewModel) {
    val look = Languages.look(s.language)
    val ink = rememberInkState(s.ink)
    var stylusOnly by rememberSaveable { mutableStateOf(false) }
    val savedStrokeCount = androidx.compose.runtime.rememberUpdatedState(s.ink.strokes.size)
    // Handing the page to the view model is a side effect, not part of composing the screen.
    SideEffect { vm.currentInk = { ink.page() } }
    LaunchedEffect(ink) {
        snapshotFlow { ink.strokes.size }.collect { count ->
            if (count != savedStrokeCount.value) vm.inkChanged(ink.page())
        }
    }
    val working = s.busy != Busy.None

    // The page fills the screen while handwriting; typing scrolls.
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxSize().then(if (s.handwriting) Modifier else Modifier.verticalScroll(scroll).dismissKeyboardOnTap())) {
        TextField(
            value = s.title,
            onValueChange = vm::setTitle,
            placeholder = { Text(stringResource(R.string.notebook_title_placeholder)) },
            textStyle = TaleType.bookTitle,
            maxLines = 3,
            colors = clearField(),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        )
        if (vm.handwritingSupported()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChoiceChip(
                    selected = !s.handwriting,
                    onClick = { vm.setHandwriting(false) },
                    label = { Text(stringResource(R.string.notebook_keyboard), maxLines = 1) },
                )
                ChoiceChip(
                    selected = s.handwriting,
                    onClick = { vm.setHandwriting(true) },
                    label = { Text(stringResource(R.string.notebook_handwriting), maxLines = 1) },
                )
            }
        }

        if (s.handwriting) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = ink::undo, enabled = !ink.isEmpty) {
                    Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = stringResource(R.string.notebook_undo_stroke))
                }
                TextButton(onClick = ink::clear, enabled = !ink.isEmpty, modifier = Modifier.weight(1f, fill = false)) {
                    Text(stringResource(R.string.notebook_clear_page), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box(Modifier.weight(1f))
                ChoiceChip(
                    selected = stylusOnly,
                    onClick = { stylusOnly = !stylusOnly },
                    label = { Text(stringResource(R.string.notebook_stylus_only), maxLines = 1) },
                )
            }
            if (s.busy == Busy.Downloading) {
                Text(
                    stringResource(R.string.notebook_downloading_handwriting, look.englishName),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
            }
            Box(
                Modifier
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .fillMaxWidth()
                    .weight(1f, fill = true)
                    .heightIn(min = 240.dp)
                    .clip(RoundedCornerShape(18.dp)),
            ) {
                InkCanvas(
                    state = ink,
                    ink = MaterialTheme.colorScheme.onSurface,
                    rule = MaterialTheme.colorScheme.outlineVariant,
                    paper = MaterialTheme.colorScheme.surfaceContainerLowest,
                    stylusOnly = stylusOnly,
                )
                if (ink.isEmpty) {
                    Text(
                        stringResource(R.string.notebook_ink_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.TopStart).padding(16.dp),
                    )
                }
            }
            // The main action gets the full width under the page, where a thumb reaches it.
            Button(
                onClick = vm::convert,
                enabled = !ink.isEmpty && !working,
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 12.dp).heightIn(min = 52.dp),
            ) {
                if (s.busy == Busy.Converting || s.busy == Busy.Downloading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = LocalCandy.current.accentText)
                else Text(stringResource(R.string.notebook_turn_into_text))
            }
            return@Column
        }

        TextField(
            value = s.body,
            onValueChange = vm::setBody,
            placeholder = {
                Text(
                    stringResource(
                        if (s.kind == "note") R.string.notebook_body_placeholder_notes else R.string.notebook_body_placeholder_journal,
                        look.englishName,
                    ),
                )
            },
            textStyle = TaleType.study.copy(localeList = look.locale),
            colors = clearField(),
            modifier = Modifier.fillMaxWidth().heightIn(min = 240.dp).padding(horizontal = 8.dp),
        )
        if (!s.ink.isEmpty) {
            Text(
                stringResource(R.string.notebook_converted_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
        }

        Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val canAct = s.body.isNotBlank() && !working
            val checkButton: @Composable (Boolean) -> Unit = { primary ->
                val content: @Composable () -> Unit = {
                    if (s.busy == Busy.Checking) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Text(stringResource(if (s.entry?.check != null) R.string.notebook_check_again else R.string.notebook_check))
                }
                if (primary) Button(onClick = vm::check, enabled = canAct, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { content() }
                else OutlinedButton(onClick = vm::check, enabled = canAct, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { content() }
            }
            val studyButton: @Composable (Boolean) -> Unit = { primary ->
                val content: @Composable () -> Unit = {
                    if (s.busy == Busy.Studying) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Text(stringResource(R.string.notebook_make_study_sheet))
                }
                if (primary) Button(onClick = vm::makeStudySheet, enabled = canAct, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { content() }
                else OutlinedButton(onClick = vm::makeStudySheet, enabled = canAct, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { content() }
            }
            if (s.kind == "note") { studyButton(true); checkButton(false) } else { checkButton(true); studyButton(false) }
            Text(
                stringResource(if (s.kind == "note") R.string.notebook_study_explainer else R.string.notebook_check_explainer),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        s.entry?.check?.let { CheckView(it, s.entry!!, vm) }
        Box(Modifier.height(32.dp))
    }
}

@Composable
private fun clearField() = TextFieldDefaults.colors(
    focusedContainerColor = Color.Transparent,
    unfocusedContainerColor = Color.Transparent,
    focusedIndicatorColor = Color.Transparent,
    unfocusedIndicatorColor = Color.Transparent,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CheckView(c: WritingCheckDto, e: EntryDto, vm: EntryViewModel) {
    val look = Languages.look(e.language)
    Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionHeader(stringResource(R.string.notebook_marking))
        if (c.praise.isNotBlank()) Text(c.praise, style = MaterialTheme.typography.bodyLarge)
        if (c.corrections.isEmpty()) {
            Text(stringResource(R.string.notebook_no_mistakes), style = MaterialTheme.typography.titleSmall, color = LocalCandy.current.onCorrectTint)
        }
        val candy = LocalCandy.current
        c.corrections.forEach { x ->
            // Each correction is a little green sticker, like the right-answer cards in lessons.
            Chunky(
                face = candy.correctTint,
                edge = mix(candy.correctTint, candy.correctEdge, 0.3f),
                radius = 16.dp,
                lip = 3.dp,
                contentAlignment = Alignment.TopStart,
                modifier = Modifier.fillMaxWidth(),
            ) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough, color = MaterialTheme.colorScheme.onSurfaceVariant)) { append(x.original) }
                        append("  ")
                        withStyle(SpanStyle(color = MaterialTheme.colorScheme.onTertiaryContainer)) { append(x.corrected) }
                    },
                    style = MaterialTheme.typography.bodyLarge.copy(localeList = look.locale),
                )
                Text(x.explanation, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
            }
            }
        }
        if (c.naturalVersion.isNotBlank()) {
            Tile(onClick = null, tonal = true, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.notebook_native_version),
                            style = MaterialTheme.typography.labelLarge,
                            color = LocalCandy.current.accentText,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { vm.speak(c.naturalVersion) }) {
                            Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = stringResource(R.string.common_listen))
                        }
                    }
                    Text(c.naturalVersion, style = TaleType.study.copy(localeList = look.locale))
                }
            }
        }
        if (e.cardsAdded.isNotEmpty()) {
            Text(stringResource(R.string.notebook_added_to_cards), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                e.cardsAdded.forEach { Pill(it) }
            }
        }
        if (e.tags.isNotEmpty()) {
            Text(stringResource(R.string.notebook_filed_under), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { e.tags.forEach { Pill(it) } }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StudySheetView(sheet: StudySheetDto, e: EntryDto, vm: EntryViewModel) {
    val look = Languages.look(e.language)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(sheet.title, style = MaterialTheme.typography.headlineMedium)
        if (e.tags.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { e.tags.forEach { Pill(it) } }
        Text(sheet.summary, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        sheet.sections.forEach { sec ->
            SectionHeader(sec.heading)
            sec.points.forEach { p ->
                Row {
                    Box(Modifier.padding(top = 10.dp, end = 10.dp).size(6.dp).clip(RoundedCornerShape(3.dp)).background(LocalCandy.current.accent))
                    Text(p, style = MaterialTheme.typography.bodyLarge.copy(localeList = look.locale))
                }
            }
        }
        if (sheet.vocabulary.isNotEmpty()) {
            SectionHeader(stringResource(R.string.notebook_key_words))
            Tile(onClick = null, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(vertical = 6.dp)) {
                    sheet.vocabulary.forEach { v ->
                        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(v.term, style = TaleType.bookTitleSmall.copy(localeList = look.locale))
                                Text(v.meaning, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (v.example.isNotBlank()) Text(v.example, style = MaterialTheme.typography.bodySmall.copy(localeList = look.locale))
                            }
                            IconButton(onClick = { vm.speak(v.term) }) {
                                Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = stringResource(R.string.common_say_word, v.term))
                            }
                        }
                    }
                }
            }
            if (e.cardsAdded.isNotEmpty()) {
                Text(pluralStringResource(R.plurals.notebook_cards_added, e.cardsAdded.size, e.cardsAdded.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (sheet.questions.isNotEmpty()) {
            SectionHeader(stringResource(R.string.notebook_test_yourself))
            sheet.questions.forEachIndexed { i, q ->
                var shown by rememberSaveable(q.question) { mutableStateOf(false) }
                // Each question is a card; the answer can be hidden again to test yourself twice.
                Tile(onClick = { shown = !shown }, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp).animateContentSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.notebook_question, i + 1, q.question), style = MaterialTheme.typography.bodyLarge.copy(localeList = look.locale))
                        if (shown) {
                            Text(
                                q.answer,
                                style = MaterialTheme.typography.bodyMedium.copy(localeList = look.locale),
                                color = LocalCandy.current.accentText,
                            )
                        }
                        Text(
                            stringResource(if (shown) R.string.notebook_hide_answer else R.string.notebook_show_answer),
                            style = MaterialTheme.typography.labelLarge,
                            color = LocalCandy.current.accentText,
                        )
                    }
                }
            }
        }
    }
}
