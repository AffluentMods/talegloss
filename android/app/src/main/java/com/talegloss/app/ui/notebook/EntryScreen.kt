package com.talegloss.app.ui.notebook

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.edit
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talegloss.app.R
import com.talegloss.app.data.api.EntryDto
import com.talegloss.app.data.api.QuizQuestionDto
import com.talegloss.app.data.api.SheetSectionDto
import com.talegloss.app.data.api.StudySheetDto
import com.talegloss.app.ink.InkCanvas
import com.talegloss.app.ui.components.Art
import com.talegloss.app.ui.components.BackHeader
import com.talegloss.app.ui.components.Button
import com.talegloss.app.ui.components.Dock
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.FilledTonalButton
import com.talegloss.app.ui.components.Fix
import com.talegloss.app.ui.components.GlossMark
import com.talegloss.app.ui.components.GlossText
import com.talegloss.app.ui.components.OverflowMenu
import com.talegloss.app.ui.components.SectionHeader
import com.talegloss.app.ui.components.Tile
import com.talegloss.app.ui.components.dismissKeyboardOnTap
import com.talegloss.app.ui.components.locate
import com.talegloss.app.ui.components.rememberFieldText
import com.talegloss.app.ui.components.studyKeyboard
import com.talegloss.app.ui.learn.CardsAdded
import com.talegloss.app.ui.learn.UndoBar
import com.talegloss.app.ui.theme.Languages
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.LocalLanguage
import com.talegloss.app.ui.theme.TaleType
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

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
            scope.launch { withTimeoutOrNull(1200) { saving.join() }; onBack() }
        }
    }
    BackHandler(onBack = leave)
    // Going to another app may be the last this screen is seen.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.keepDraft() }
    LaunchedEffect(s.deleted) { if (s.deleted) onBack() }
    LaunchedEffect(s.openId) { s.openId?.let { vm.opened(); onOpen(it) } }

    val byHand = vm.handwritingSupported()
    val reading = s.kind == "study" || (s.entry?.check != null && !s.editing)
    CompositionLocalProvider(LocalLanguage provides Languages.look(s.language)) {
        Column(Modifier.fillMaxSize().imePadding()) {
            BackHeader(stringResource(kindLabel(s.kind)), leave) {
                if (s.busy == Busy.Saving) Text(stringResource(R.string.notebook_saving), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!reading && byHand && !s.locked && !s.loadFailed) InputSwitch(s.handwriting) { vm.setHandwriting(!s.handwriting) }
                val again = stringResource(R.string.notebook_check_again)
                val page = stringResource(R.string.notebook_see_page)
                val delete = stringResource(R.string.notebook_delete_confirm)
                val options = buildList<Pair<String, () -> Unit>> {
                    if (reading && s.kind != "study") add(again to { vm.check() })
                    if (reading && !vm.ink.isEmpty) add(page to { vm.edit(); vm.setHandwriting(true) })
                    if ((s.id != null || s.dirty) && s.busy == Busy.None) add(delete to { confirmDelete = true })
                }
                if (options.isNotEmpty()) OverflowMenu(options)
            }
            val retry: (() -> Unit)? = if (s.loadFailed) vm::open else if (s.saveFailed && s.dirty) ({ vm.save() }) else null
            ErrorNote(s.error, Modifier.padding(horizontal = 20.dp, vertical = 4.dp), onRetry = retry)
            if (s.saveFailed && s.dirty) Kept(R.string.notebook_kept_on_phone) else if (s.recovered) Kept(R.string.notebook_recovered)
            val entry = s.entry
            when {
                s.busy == Busy.Loading -> Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                // Nothing to show and nothing to write over: only the note above and its retry.
                s.loadFailed -> Unit
                s.kind == "study" -> entry?.sheet?.let { StudySheetView(it, entry, vm::speak) }
                reading && entry != null -> MarkedEntry(entry, s.busy, vm)
                s.handwriting -> HandPage(s, vm)
                else -> Typed(s, vm)
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.notebook_delete_title)) },
            text = { Text(stringResource(R.string.notebook_delete_body)) },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; vm.delete() }) { Text(stringResource(R.string.notebook_delete_confirm), color = LocalCandy.current.onWrongTint) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.notebook_delete_keep), color = LocalCandy.current.accentText) }
            },
        )
    }
}

/** Where writing that isn't on the server yet is. */
@Composable
private fun Kept(text: Int) = Text(
    stringResource(text),
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
)

@Composable
private fun InputSwitch(handwriting: Boolean, onSwitch: () -> Unit) {
    val candy = LocalCandy.current
    TextButton(onClick = onSwitch) {
        Icon(if (handwriting) Icons.Outlined.Keyboard else Icons.Outlined.Edit, contentDescription = null, tint = candy.accentText, modifier = Modifier.size(20.dp))
        Text(stringResource(if (handwriting) R.string.notebook_type_instead else R.string.notebook_by_hand), color = candy.accentText, modifier = Modifier.padding(start = 6.dp))
    }
}

/** A lined page to write on with a stylus or a finger. */
@Composable
private fun ColumnScope.HandPage(s: EntryState, vm: EntryViewModel) {
    val ink = vm.ink
    var stylusOnly by rememberSaveable { mutableStateOf(false) }
    val candy = LocalCandy.current
    val scheme = MaterialTheme.colorScheme
    Box(Modifier.weight(1f).fillMaxWidth().heightIn(min = 200.dp).padding(horizontal = 20.dp).clipToBounds()) {
        InkCanvas(state = ink, ink = scheme.onSurface, rule = scheme.outlineVariant, paper = scheme.background, stylusOnly = stylusOnly, enabled = !s.locked)
        if (ink.isEmpty) Text(stringResource(R.string.notebook_ink_hint), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, modifier = Modifier.padding(top = 14.dp))
        UndoBar(ink.clearings.takeIf { it > 0 }, stringResource(R.string.notebook_page_cleared), ink::undoClear, Modifier.align(Alignment.BottomCenter))
    }
    Dock(Modifier.navigationBarsPadding(), line = true) {
        if (s.busy == Busy.Downloading) {
            Text(
                stringResource(R.string.notebook_downloading_handwriting, LocalLanguage.current.englishName),
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }
        Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = ink::undo, enabled = !s.locked && (!ink.isEmpty || ink.clearings > 0)) { Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = stringResource(R.string.notebook_undo_stroke)) }
            TextButton(onClick = ink::clear, enabled = !ink.isEmpty && !s.locked) {
                Text(stringResource(R.string.notebook_clear_page), color = if (ink.isEmpty || s.locked) scheme.onSurfaceVariant else candy.accentText)
            }
            Row(
                Modifier.weight(1f).toggleable(value = stylusOnly, role = Role.Switch) { stylusOnly = it },
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.notebook_stylus_only), style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f, fill = false))
                Switch(checked = stylusOnly, onCheckedChange = null)
            }
        }
        MainAction(stringResource(R.string.notebook_turn_into_text), s.busy == Busy.Converting || s.busy == Busy.Downloading, !ink.isEmpty && s.busy == Busy.None, vm::convert)
    }
}

@Composable
private fun MainAction(label: String, working: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)) {
        if (working) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = LocalCandy.current.accentText) else Text(label)
    }
}

@Composable
private fun ColumnScope.Typed(s: EntryState, vm: EntryViewModel) {
    val look = LocalLanguage.current
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    val note = s.kind == "note"
    val (title, setTitle) = rememberFieldText(s.title, vm::setTitle)
    val (body, setBody) = rememberFieldText(s.body, vm::setBody)
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).dismissKeyboardOnTap()) {
        TextField(
            value = title,
            onValueChange = setTitle,
            readOnly = s.locked,
            placeholder = { Text(stringResource(R.string.notebook_title_placeholder), style = MaterialTheme.typography.headlineSmall) },
            textStyle = MaterialTheme.typography.headlineSmall,
            maxLines = 3,
            colors = clearField(),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        )
        TextField(
            value = body,
            onValueChange = setBody,
            readOnly = s.locked,
            placeholder = { Text(stringResource(if (note) R.string.notebook_body_placeholder_notes else R.string.notebook_body_placeholder_journal, look.englishName), style = MaterialTheme.typography.bodyLarge) },
            textStyle = TaleType.study.copy(fontSize = 20.sp, lineHeight = 31.sp, localeList = look.locale),
            keyboardOptions = studyKeyboard(),
            colors = clearField(),
            modifier = Modifier.fillMaxWidth().heightIn(min = 220.dp).padding(horizontal = 4.dp),
        )
        if (!vm.ink.isEmpty) Text(stringResource(R.string.notebook_converted_note), style = MaterialTheme.typography.bodySmall, color = soft, modifier = Modifier.padding(horizontal = 20.dp))
    }
    Dock(Modifier.navigationBarsPadding(), line = true) {
        Text(
            stringResource(if (note) R.string.notebook_study_explainer else R.string.notebook_check_explainer),
            style = MaterialTheme.typography.bodySmall,
            color = soft,
            modifier = Modifier.padding(bottom = 10.dp),
        )
        val ready = s.body.isNotBlank() && s.busy == Busy.None
        val check = stringResource(R.string.notebook_check)
        val sheet = stringResource(R.string.notebook_make_study_sheet)
        if (note) MainAction(sheet, s.busy == Busy.Studying, ready, vm::makeStudySheet) else MainAction(check, s.busy == Busy.Checking, ready, vm::check)
        TextButton(onClick = { if (note) vm.check() else vm.makeStudySheet() }, enabled = ready, modifier = Modifier.align(Alignment.CenterHorizontally).heightIn(min = 48.dp)) {
            if (s.busy == (if (note) Busy.Checking else Busy.Studying)) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            else Text(if (note) check else sheet, color = if (ready) LocalCandy.current.accentText else soft)
        }
    }
}

@Composable
private fun clearField() = TextFieldDefaults.colors(
    focusedContainerColor = Color.Transparent,
    unfocusedContainerColor = Color.Transparent,
    focusedIndicatorColor = Color.Transparent,
    unfocusedIndicatorColor = Color.Transparent,
)

/** The entry as it comes back from the teacher: marked in place, then explained. */
@Composable
private fun ColumnScope.MarkedEntry(e: EntryDto, busy: Busy, vm: EntryViewModel) {
    val c = e.check ?: return
    val look = LocalLanguage.current
    val candy = LocalCandy.current
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    val placed = remember(e.body, c) { locate(e.body, c.corrections.map { Fix(it.original, it.corrected) }) }
    val text = remember(e.body, placed, candy) {
        buildAnnotatedString {
            append(e.body)
            placed.forEach { (r, _) -> addStyle(SpanStyle(color = candy.onWrongTint, textDecoration = TextDecoration.LineThrough), r.first, r.last + 1) }
        }
    }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = 4.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column {
            Text(e.title.ifBlank { stringResource(R.string.notebook_untitled) }, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
            val date = friendlyDate(e.updatedAt, stringResource(R.string.when_today), stringResource(R.string.when_yesterday))
            val filed = if (e.tags.isEmpty()) date else stringResource(R.string.notebook_filed, date, e.tags.take(3).joinToString(", "))
            Text(filed, style = MaterialTheme.typography.bodySmall, color = soft)
        }
        GlossText(
            text,
            placed.map { (r, f) -> GlossMark(r, f.right, wash = candy.wrongTint, ink = candy.onCorrectTint) },
            style = TaleType.study.copy(fontSize = 21.sp, lineHeight = 33.sp, localeList = look.locale),
        )
        if (c.corrections.isNotEmpty()) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(candy.correctTint).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                c.corrections.forEach { x ->
                    Column {
                        Text(x.corrected, style = TaleType.study.copy(fontWeight = FontWeight.Bold, localeList = look.locale), color = candy.onCorrectTint)
                        Text(x.explanation, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        } else {
            Text(stringResource(R.string.notebook_no_mistakes), style = MaterialTheme.typography.titleMedium, color = candy.onCorrectTint)
        }
        if (c.praise.isNotBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Art(if (c.corrections.isEmpty()) "mascot_cheer" else "mascot_read", Modifier.size(62.dp))
                Text(c.praise, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            }
        }
        if (c.naturalVersion.isNotBlank()) {
            Tile(onClick = null, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(start = 18.dp, end = 10.dp, top = 8.dp, bottom = 18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.notebook_native), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        IconButton(onClick = { vm.speak(c.naturalVersion) }) { Icon(Icons.AutoMirrored.Outlined.VolumeUp, stringResource(R.string.common_listen), tint = candy.accentText) }
                    }
                    Text(c.naturalVersion, style = TaleType.study.copy(localeList = look.locale), modifier = Modifier.padding(end = 8.dp))
                }
            }
        }
        if (e.cardsAdded.isNotEmpty()) CardsAdded(e.cardsAdded)
    }
    Dock(Modifier.navigationBarsPadding()) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilledTonalButton(onClick = vm::edit, enabled = busy == Busy.None, modifier = Modifier.heightIn(min = 50.dp)) {
                Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(20.dp))
                Text(stringResource(R.string.notebook_edit), modifier = Modifier.padding(start = 8.dp))
            }
            FilledTonalButton(onClick = vm::makeStudySheet, enabled = busy == Busy.None, modifier = Modifier.weight(1f).heightIn(min = 50.dp)) {
                if (busy == Busy.Studying || busy == Busy.Checking) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Text(stringResource(R.string.notebook_make_study_sheet), textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun StudySheetView(sheet: StudySheetDto, e: EntryDto, speak: (String) -> Unit) {
    val look = LocalLanguage.current
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().padding(top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(sheet.title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
        if (sheet.summary.isNotBlank()) Text(sheet.summary, style = MaterialTheme.typography.bodyLarge)
        if (comparable(sheet.sections)) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                sheet.sections.forEach { SectionCard(it, serif = true, Modifier.weight(1f).fillMaxHeight()) }
            }
        } else {
            sheet.sections.forEach { SectionCard(it, serif = false, Modifier.fillMaxWidth()) }
        }
        if (sheet.vocabulary.isNotEmpty()) {
            SectionHeader(stringResource(R.string.notebook_key_words))
            Column {
                sheet.vocabulary.forEach { v ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                buildAnnotatedString {
                                    withStyle(TaleType.study.toSpanStyle()) { append(v.term) }
                                    append("  ")
                                    withStyle(MaterialTheme.typography.bodySmall.toSpanStyle().copy(color = soft)) { append(v.meaning) }
                                },
                                style = MaterialTheme.typography.bodyLarge.copy(localeList = look.locale),
                            )
                            if (v.example.isNotBlank()) Text(v.example, style = TaleType.study.copy(fontSize = 16.sp, lineHeight = 23.sp, localeList = look.locale), color = soft)
                        }
                        IconButton(onClick = { speak(v.term) }) { Icon(Icons.AutoMirrored.Outlined.VolumeUp, stringResource(R.string.common_say_word, v.term)) }
                    }
                }
                if (e.cardsAdded.isNotEmpty()) Text(pluralStringResource(R.plurals.notebook_cards_added, e.cardsAdded.size, e.cardsAdded.size), style = MaterialTheme.typography.bodySmall, color = soft)
            }
        }
        if (sheet.questions.isNotEmpty()) {
            SectionHeader(stringResource(R.string.notebook_test_yourself))
            sheet.questions.forEach { q -> QuizCard(q) }
        }
    }
}

/** Two short headings with short points read best side by side, such as ser and estar. */
internal fun comparable(sections: List<SheetSectionDto>): Boolean =
    sections.size == 2 && sections.all { it.heading.length <= 14 && it.points.size <= 5 && it.points.all { p -> p.length <= 60 } }

@Composable
private fun SectionCard(section: SheetSectionDto, serif: Boolean, modifier: Modifier) {
    val look = LocalLanguage.current
    val candy = LocalCandy.current
    Tile(onClick = null, modifier = modifier) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(section.heading, style = if (serif) TaleType.study.copy(fontSize = 21.sp, localeList = look.locale) else MaterialTheme.typography.titleMedium)
            section.points.forEach { p ->
                // "Identity: Soy Quinn." is a use and its example.
                val label = p.substringBefore(": ", "").takeIf { it.isNotBlank() && it.length <= 28 }
                val rest = if (label == null) p else p.substringAfter(": ")
                Column {
                    if (label != null) Text(label, style = MaterialTheme.typography.labelMedium, color = candy.accentText)
                    Text(rest, style = if (label != null) TaleType.study.copy(fontSize = 17.sp, lineHeight = 24.sp, localeList = look.locale) else MaterialTheme.typography.bodyLarge.copy(localeList = look.locale))
                }
            }
        }
    }
}

/** A question to try. With choices it is answered by tapping one; without, the answer is revealed. */
@Composable
private fun QuizCard(q: QuizQuestionDto) {
    val look = LocalLanguage.current
    val candy = LocalCandy.current
    val style = TaleType.study.copy(localeList = look.locale)
    var picked by rememberSaveable(q.question) { mutableStateOf<String?>(null) }
    Tile(onClick = null, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(q.question, style = style)
            if (q.choices.size >= 2) {
                q.choices.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        pair.forEach { choice -> Choice(choice, right = choice == q.answer, answered = picked != null, picked = picked == choice, Modifier.weight(1f).fillMaxHeight()) { picked = choice } }
                    }
                }
                if (picked != null && picked != q.answer) Quiet(stringResource(R.string.notebook_try_again)) { picked = null }
            } else {
                AnimatedVisibility(picked != null) { Text(q.answer, style = style, color = candy.onCorrectTint) }
                Quiet(stringResource(if (picked != null) R.string.notebook_hide_answer else R.string.notebook_show_answer)) { picked = if (picked == null) q.answer else null }
            }
        }
    }
}

@Composable
private fun Quiet(label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, shape = RoundedCornerShape(6.dp), contentPadding = PaddingValues(horizontal = 0.dp)) { Text(label, color = LocalCandy.current.accentText) }
}

@Composable
private fun Choice(text: String, right: Boolean, answered: Boolean, picked: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val candy = LocalCandy.current
    val scheme = MaterialTheme.colorScheme
    val (fill, line, ink) = when {
        answered && right -> Triple(candy.correctTint, candy.correct, candy.onCorrectTint)
        picked -> Triple(candy.wrongTint, candy.wrong, candy.onWrongTint)
        else -> Triple(scheme.background, scheme.outline, scheme.onSurface)
    }
    Surface(onClick = onClick, enabled = !answered, shape = RoundedCornerShape(16.dp), color = fill, border = BorderStroke(if (answered && (right || picked)) 2.dp else 1.dp, line), modifier = modifier.semantics { role = Role.RadioButton; selected = picked }) {
        Row(Modifier.heightIn(min = 50.dp).padding(horizontal = 12.dp, vertical = 10.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Text(text, style = TaleType.study.copy(fontSize = 17.sp, lineHeight = 23.sp, localeList = LocalLanguage.current.locale), color = ink, textAlign = TextAlign.Center)
            // Not by colour alone.
            if (answered && right) Icon(Icons.Filled.Check, stringResource(R.string.notebook_right), tint = ink, modifier = Modifier.padding(start = 6.dp).size(18.dp))
            else if (picked) Icon(Icons.Filled.Close, stringResource(R.string.notebook_wrong), tint = ink, modifier = Modifier.padding(start = 6.dp).size(18.dp))
        }
    }
}
