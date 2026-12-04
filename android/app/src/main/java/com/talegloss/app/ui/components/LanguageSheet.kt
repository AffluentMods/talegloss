package com.talegloss.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.talegloss.app.R
import com.talegloss.app.ui.theme.LocalCandy
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talegloss.app.data.AccountRepository
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.LanguageInfoDto
import com.talegloss.app.data.api.MeDto
import com.talegloss.app.data.api.language
import com.talegloss.app.ui.theme.Languages
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

val CEFR = listOf("A1", "A2", "B1", "B2", "C1")

/**
 * What each level means, in a few words, for people choosing one. English only; screens should
 * prefer [levelHint], which reads the same text from resources.
 */
val LEVEL_HINTS = mapOf(
    "A1" to "Just starting",
    "A2" to "Simple everyday things",
    "B1" to "Most everyday situations",
    "B2" to "Comfortable, natural talk",
    "C1" to "Nearly anything",
)

/** What a CEFR level means, in a few words, from string resources. */
@Composable
fun levelHint(level: String): String = when (level) {
    "A1" -> stringResource(R.string.lang_level_a1)
    "A2" -> stringResource(R.string.lang_level_a2)
    "B1" -> stringResource(R.string.lang_level_b1)
    "B2" -> stringResource(R.string.lang_level_b2)
    "C1" -> stringResource(R.string.lang_level_c1)
    else -> LEVEL_HINTS[level].orEmpty()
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
    Text(stringResource(R.string.lang_your_languages), style = MaterialTheme.typography.headlineSmall)
    Text(
        stringResource(R.string.lang_your_languages_body),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp, bottom = 16.dp),
    )
    val active = me?.languages.orEmpty().filter { it.active }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        active.forEach { p ->
            val look = Languages.look(p.language)
            val current = me?.language == p.language
            Tile(
                onClick = { if (!current) onSwitch(p.language) },
                selected = current,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    LanguageSwatch(p.language)
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                        Text(look.nativeName, style = MaterialTheme.typography.titleMedium.copy(localeList = look.locale))
                        Text(
                            stringResource(R.string.lang_name_level, look.englishName, p.cefrLevel),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    when {
                        pending == p.language && busy -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        current -> Icon(
                            Icons.Filled.Check,
                            contentDescription = stringResource(R.string.lang_current),
                            tint = LocalCandy.current.accentText,
                        )
                    }
                }
            }
        }
    }
    OutlinedButton(onClick = onAddClick, enabled = !busy, modifier = Modifier.fillMaxWidth().padding(top = 16.dp).heightIn(min = 48.dp)) {
        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
        Text(stringResource(R.string.lang_add), modifier = Modifier.padding(start = 8.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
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

    // A back arrow, not a long text button, so the title keeps its room on a narrow phone.
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack, modifier = Modifier.padding(end = 4.dp)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.lang_back_to_yours))
        }
        Text(stringResource(R.string.lang_add), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
    }
    if (options.isEmpty()) {
        Text(
            stringResource(R.string.lang_all_added),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(vertical = 16.dp),
        )
        return
    }
    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { lang ->
            val look = Languages.look(lang.code)
            val selected = picked == lang.code
            Tile(onClick = { picked = lang.code }, selected = selected, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    LanguageSwatch(lang.code)
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                        Text(look.nativeName.ifBlank { lang.nativeName }, style = MaterialTheme.typography.titleMedium.copy(localeList = look.locale))
                        val english = look.englishName.ifBlank { lang.name }
                        Text(
                            if (lang.hasNarration) english else stringResource(R.string.lang_no_narration, english),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedDot(selected)
                }
            }
        }
    }
    if (picked != null) {
        Text(stringResource(R.string.lang_your_level), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 20.dp, bottom = 8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            CEFR.forEach { l ->
                ChoiceChip(selected = level == l, onClick = { level = l }, label = { Text(stringResource(R.string.lang_level_chip, l, levelHint(l))) })
            }
        }
        Button(
            onClick = { picked?.let { onAdd(it, level) } },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().padding(top = 20.dp).heightIn(min = 52.dp),
        ) {
            if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else Text(stringResource(R.string.lang_start_learning, Languages.look(picked).englishName))
        }
    }
}

/** A round swatch in the language's accent colour with its first letter in its own script. */
@Composable
fun LanguageSwatch(code: String, size: Int = 40) {
    val look = Languages.look(code)
    val dark = com.talegloss.app.ui.theme.LocalDark.current
    val color = if (dark) look.dark else look.light
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(color),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            look.nativeName.take(1),
            style = MaterialTheme.typography.titleMedium.copy(localeList = look.locale),
            color = if (dark) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceContainerLowest,
        )
    }
}

@Composable
fun rememberLanguageSheetState() = remember { mutableStateOf(false) }
