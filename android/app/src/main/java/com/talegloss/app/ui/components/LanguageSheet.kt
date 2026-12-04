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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.unit.dp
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

/** What each level means, in a few words, for people choosing one. */
val LEVEL_HINTS = mapOf(
    "A1" to "Just starting",
    "A2" to "Simple everyday things",
    "B1" to "Most everyday situations",
    "B2" to "Comfortable, natural talk",
    "C1" to "Nearly anything",
)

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
                    Mine(me, busy, onSwitch = onSwitch, onAddClick = { adding = true })
                } else {
                    AddLanguage(
                        me,
                        catalog,
                        busy,
                        onBack = { adding = false },
                        onAdd = onAdd,
                    )
                }
                ErrorNote(error, Modifier.padding(top = 12.dp))
            }
        }
    }
}

@Composable
private fun Mine(me: MeDto?, busy: Boolean, onSwitch: (String) -> Unit, onAddClick: () -> Unit) {
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    Text("Your languages", style = MaterialTheme.typography.headlineSmall)
    Text(
        "The app follows the language you pick: books, words, lessons and the tutor.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp, bottom = 16.dp),
    )
    val active = me?.languages.orEmpty().filter { it.active }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        active.forEach { p ->
            val look = Languages.look(p.language)
            val current = me?.language == p.language
            Surface(
                onClick = {
                    if (!busy) {
                        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.ToggleOn)
                        onSwitch(p.language)
                    }
                },
                shape = MaterialTheme.shapes.large,
                color = if (current) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    LanguageSwatch(p.language)
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                        Text(look.nativeName, style = MaterialTheme.typography.titleMedium.copy(localeList = look.locale))
                        Text(
                            "${look.englishName} · level ${p.cefrLevel}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (current) Icon(Icons.Filled.Check, contentDescription = "Current language", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
    OutlinedButton(onClick = onAddClick, modifier = Modifier.fillMaxWidth().padding(top = 16.dp).heightIn(min = 48.dp)) {
        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
        Text("Add a language", modifier = Modifier.padding(start = 8.dp))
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

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Add a language", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
        TextButton(onClick = onBack) { Text("Back to your languages") }
    }
    if (options.isEmpty()) {
        Text(
            "You're already learning every language TaleGloss supports.",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(vertical = 16.dp),
        )
        return
    }
    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { lang ->
            val look = Languages.look(lang.code)
            val selected = picked == lang.code
            Surface(
                onClick = { picked = lang.code },
                shape = MaterialTheme.shapes.medium,
                color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    LanguageSwatch(lang.code)
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                        Text(look.nativeName.ifBlank { lang.nativeName }, style = MaterialTheme.typography.titleMedium.copy(localeList = look.locale))
                        Text(
                            look.englishName.ifBlank { lang.name } + if (!lang.hasNarration) " · no audiobook narration yet" else "",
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
        Text("Your level", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 20.dp, bottom = 8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            CEFR.forEach { l ->
                ChoiceChip(selected = level == l, onClick = { level = l }, label = { Text("$l · ${LEVEL_HINTS[l]}") })
            }
        }
        Button(
            onClick = { picked?.let { onAdd(it, level) } },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().padding(top = 20.dp).heightIn(min = 52.dp),
        ) {
            Text("Start learning ${Languages.look(picked).englishName}")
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
