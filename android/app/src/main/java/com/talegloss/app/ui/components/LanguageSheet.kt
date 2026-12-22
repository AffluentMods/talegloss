package com.talegloss.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talegloss.app.R
import com.talegloss.app.data.AccountRepository
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.LanguageInfoDto
import com.talegloss.app.data.api.MeDto
import com.talegloss.app.data.api.language
import com.talegloss.app.ui.theme.Languages
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.LocalDark
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

val CEFR = listOf("A1", "A2", "B1", "B2", "C1")

/** What a CEFR level means, in a few words, from string resources. */
@Composable
fun levelHint(level: String): String = when (level) {
    "A1" -> stringResource(R.string.lang_level_a1)
    "A2" -> stringResource(R.string.lang_level_a2)
    "B1" -> stringResource(R.string.lang_level_b1)
    "B2" -> stringResource(R.string.lang_level_b2)
    "C1" -> stringResource(R.string.lang_level_c1)
    else -> ""
}

@HiltViewModel
class LanguagesViewModel @Inject constructor(private val account: AccountRepository) : ViewModel() {
    val me: StateFlow<MeDto?> = account.profile
    val catalog: StateFlow<List<LanguageInfoDto>> = account.catalog
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    fun load() = run { if (account.profile.value == null) account.me(); account.languages() }

    /** [onSuccess] runs only when the switch went through, e.g. to close the sheet. */
    fun switchTo(code: String, onSuccess: () -> Unit = {}) = run(onSuccess) { account.setCurrentLanguage(code) }

    fun add(code: String, level: String, onSuccess: () -> Unit = {}) = run(onSuccess) { account.addLanguage(code, level) }

    fun remove(code: String) = run { account.removeLanguage(code) }

    fun setLevel(code: String, level: String) = run { account.setLevel(code, level) }

    private fun run(onSuccess: () -> Unit = {}, block: suspend () -> Unit) {
        viewModelScope.launch {
            _busy.value = true
            _error.value = null
            try {
                block()
                onSuccess()
            } catch (e: UserFacingException) {
                _error.value = e.message
            } finally {
                _busy.value = false
            }
        }
    }
}

/**
 * The language switcher. Lists the languages being learned with their levels; switching recolours
 * the whole app. A second step adds a new language with a starting level.
 *
 * The sheet stays open while [busy] so a failure can show [error] in place; the caller closes it
 * once [onSwitch] or [onAdd] succeeds (see [LanguagesViewModel.switchTo]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanguageSheet(
    me: MeDto?,
    catalog: List<LanguageInfoDto>,
    busy: Boolean,
    error: String?,
    onSwitch: (String) -> Unit,
    onAdd: (String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var adding by rememberSaveable { mutableStateOf(false) }
    // The language a switch was asked for, to show the spinner on its row until it lands.
    var pending by remember { mutableStateOf<String?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state) {
        AnimatedContent(adding, label = "languages") { isAdding ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp)
                    .navigationBarsPadding(),
            ) {
                if (!isAdding) {
                    Mine(
                        me,
                        busy,
                        pending,
                        onSwitch = { code -> pending = code; onSwitch(code) },
                        onAddClick = { adding = true },
                    )
                } else {
                    AddLanguage(me, catalog, busy, onBack = { adding = false }, onAdd = onAdd)
                }
                ErrorNote(error, Modifier.padding(top = 12.dp))
            }
        }
    }
}

@Composable
private fun Mine(me: MeDto?, busy: Boolean, pending: String?, onSwitch: (String) -> Unit, onAddClick: () -> Unit) {
    Text(stringResource(R.string.lang_your_languages), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(bottom = 8.dp).semantics { heading() })
    val active = me?.languages.orEmpty().filter { it.active }
    active.forEachIndexed { i, p ->
        val look = Languages.look(p.language)
        val current = me?.language == p.language
        val books = pluralStringResource(R.plurals.lang_books, p.books, p.books)
        val due = pluralStringResource(R.plurals.lang_due, p.due, p.due)
        ListRow(
            look.nativeName,
            Modifier.semantics { selected = current },
            sub = when {
                p.books == 0 && p.due == 0 -> stringResource(R.string.lang_no_books)
                p.due == 0 -> books
                p.books == 0 -> due
                else -> "$books, $due"
            },
            onClick = { if (!current && !busy) onSwitch(p.language) },
            titleStyle = MaterialTheme.typography.titleMedium.copy(localeList = look.locale),
            divider = i < active.lastIndex,
            start = { LanguageSwatch(p.language, p.cefrLevel) },
            end = {
                when {
                    pending == p.language && busy -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    current -> Icon(Icons.Filled.Check, contentDescription = stringResource(R.string.lang_current), tint = LocalCandy.current.accentText)
                }
            },
        )
    }
    FilledTonalButton(onClick = onAddClick, enabled = !busy, modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) {
        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(20.dp))
        Text(stringResource(R.string.lang_add), modifier = Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun AddLanguage(
    me: MeDto?,
    catalog: List<LanguageInfoDto>,
    busy: Boolean,
    onBack: () -> Unit,
    onAdd: (String, String) -> Unit,
) {
    val learning = me?.languages.orEmpty().filter { it.active }.map { it.language }.toSet()
    val options = catalog.filter { it.code !in learning }
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    var level by rememberSaveable { mutableStateOf("A1") }

    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 6.dp)) {
        IconButton(onClick = onBack, modifier = Modifier.offset(x = (-8).dp)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.lang_back_to_yours))
        }
        Text(stringResource(R.string.lang_add), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f).semantics { heading() })
    }
    if (options.isEmpty()) {
        Text(stringResource(R.string.lang_all_added), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 16.dp))
        return
    }
    options.forEach { lang ->
        LanguageOption(
            lang,
            level = level.takeIf { picked == lang.code },
            onPick = { picked = lang.code },
            onLevel = { level = it },
            mark = { Icon(Icons.Filled.Add, contentDescription = null) },
        )
    }
    val chosen = picked
    if (chosen != null) {
        Button(onClick = { onAdd(chosen, level) }, enabled = !busy, modifier = Modifier.fillMaxWidth().padding(top = 16.dp).heightIn(min = 54.dp)) {
            if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else Text(stringResource(R.string.lang_start, Languages.look(chosen).englishName))
        }
    }
}

/**
 * One language to choose. Picked, it opens into a tinted card that asks for the level; [level] is
 * null while it isn't. Used when adding a language and when setting up the account.
 */
@Composable
fun LanguageOption(
    lang: LanguageInfoDto,
    level: String?,
    onPick: () -> Unit,
    onLevel: (String) -> Unit,
    mark: @Composable () -> Unit,
) {
    val look = Languages.look(lang.code)
    val dot = if (LocalDark.current) look.dark else look.light
    val english = look.englishName.ifBlank { lang.name }
    val names = buildAnnotatedString {
        append(look.nativeName.ifBlank { lang.nativeName })
        append("  ")
        withStyle(MaterialTheme.typography.bodySmall.toSpanStyle().copy(color = MaterialTheme.colorScheme.onSurfaceVariant)) { append(english) }
    }
    val picked = level != null
    val row: @Composable () -> Unit = {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .selectable(selected = picked, role = Role.Checkbox, onClick = onPick)
                .heightIn(min = 54.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LanguageDot(dot)
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                Text(names, style = MaterialTheme.typography.titleMedium.copy(localeList = look.locale))
                if (!lang.hasNarration) Text(stringResource(R.string.lang_no_narration_yet), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (picked) Icon(Icons.Filled.Check, contentDescription = null, tint = LocalCandy.current.accentText) else mark()
        }
    }
    if (level != null) {
        Tile(onClick = null, tonal = true, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 14.dp)) {
                row()
                Text(
                    stringResource(R.string.lang_how_much),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
                LevelRow(level, onLevel)
            }
        }
    } else {
        Column(Modifier.padding(horizontal = 14.dp)) {
            row()
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

/** A round swatch in the language's colour with [label] on it: the level, or its first letter. */
@Composable
fun LanguageSwatch(code: String, label: String? = null, size: Int = 44) {
    val look = Languages.look(code)
    val dark = LocalDark.current
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(if (dark) look.dark else look.light),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label ?: look.nativeName.take(1),
            style = MaterialTheme.typography.labelLarge.copy(localeList = look.locale),
            color = if (dark) Color(0xFF14161A) else Color.White,
        )
    }
}
