package com.talegloss.app.ui.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.talegloss.app.ui.components.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.talegloss.app.R
import com.talegloss.app.data.api.ProfileDto
import com.talegloss.app.data.api.chooseClientCertificate
import com.talegloss.app.data.api.findActivity
import com.talegloss.app.data.api.language
import com.talegloss.app.ui.components.ChoiceChip
import com.talegloss.app.ui.components.BackHeader
import com.talegloss.app.ui.components.CEFR
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.LanguageSwatch
import com.talegloss.app.ui.components.ProgressTrack
import com.talegloss.app.ui.components.SectionHeader
import com.talegloss.app.ui.components.Tile
import com.talegloss.app.ui.theme.Languages
import com.talegloss.app.ui.theme.LocalCandy
import java.math.BigDecimal
import java.math.RoundingMode

@Composable
fun ProfileScreen(onBack: () -> Unit, onLanguages: () -> Unit, onMemory: () -> Unit = {}, vm: ProfileViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    var confirmSignOut by rememberSaveable { mutableStateOf(false) }
    val snackbar = androidx.compose.runtime.remember { androidx.compose.material3.SnackbarHostState() }
    val resources = LocalContext.current.resources
    androidx.compose.runtime.LaunchedEffect(s.removed) {
        val (code, _) = s.removed ?: return@LaunchedEffect
        val r = snackbar.showSnackbar(
            resources.getString(R.string.profile_removed_language, Languages.look(code).englishName),
            actionLabel = resources.getString(R.string.profile_undo),
            duration = androidx.compose.material3.SnackbarDuration.Long,
        )
        if (r == androidx.compose.material3.SnackbarResult.ActionPerformed) vm.undoRemove() else vm.clearRemoved()
    }

    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        BackHeader(stringResource(R.string.tab_profile), onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp),
        ) {
            val me = s.me
            if (me != null) {
                Text(me.displayName, style = MaterialTheme.typography.headlineMedium)
                Text(stringResource(R.string.profile_signed_in_as, me.username), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            ErrorNote(s.error, Modifier.padding(top = 12.dp), onRetry = vm::refresh)

            SectionHeader(stringResource(R.string.profile_learning_header))
            Text(
                stringResource(R.string.profile_learning_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 12.dp),
            )
            val active = me?.languages.orEmpty().filter { it.active }
            Tile(onClick = null, modifier = Modifier.fillMaxWidth()) {
                Column {
                    active.forEachIndexed { i, p ->
                        if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        LanguageRow(
                            p,
                            current = me?.language == p.language,
                            canRemove = active.size > 1,
                            onLevel = { vm.setLevel(p.language, it) },
                            onMakeCurrent = { vm.setCurrent(p.language) },
                            onRemove = { vm.remove(p.language) },
                        )
                    }
                }
            }
            OutlinedButton(onClick = onLanguages, modifier = Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 48.dp)) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(stringResource(R.string.profile_add_language), modifier = Modifier.padding(start = 8.dp))
            }

            SectionHeader(stringResource(R.string.profile_memory_header))
            Tile(onClick = onMemory, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.profile_memory_title), style = MaterialTheme.typography.titleMedium)
                        Text(
                            stringResource(if (me?.remember != false) R.string.profile_memory_on else R.string.profile_memory_off),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(androidx.compose.material.icons.Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                }
            }

            s.usage?.let { u ->
                SectionHeader(stringResource(R.string.profile_usage_header))
                val cost = u.costUsd.toBigDecimalOrNull() ?: BigDecimal.ZERO
                val budget = u.budgetUsd.toBigDecimalOrNull() ?: BigDecimal.ZERO
                Tile(onClick = null, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            stringResource(
                                R.string.profile_usage_budget,
                                cost.setScale(2, RoundingMode.HALF_UP).toPlainString(),
                                budget.setScale(0, RoundingMode.HALF_UP).toPlainString(),
                            ),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        if (budget > BigDecimal.ZERO) {
                            ProgressTrack(cost.divide(budget, 4, RoundingMode.HALF_UP).toFloat(), height = 6)
                        }
                        Text(
                            pluralStringResource(R.plurals.profile_usage_requests, u.requests, u.requests),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            SectionHeader(stringResource(R.string.profile_account))
            val context = LocalContext.current
            Tile(
                onClick = {
                    context.findActivity()?.let { activity ->
                        chooseClientCertificate(activity, s.clientCertAlias, s.serverUrl, vm::setClientCertAlias)
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            ) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.cert_title), style = MaterialTheme.typography.titleMedium)
                        Text(
                            s.clientCertAlias ?: stringResource(R.string.cert_optional_none),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (s.clientCertAlias != null) {
                        TextButton(onClick = { vm.setClientCertAlias(null) }) {
                            Text(stringResource(R.string.cert_clear), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else {
                        Text(
                            stringResource(R.string.cert_choose),
                            style = MaterialTheme.typography.labelLarge,
                            color = LocalCandy.current.accentText,
                        )
                    }
                }
            }
            OutlinedButton(onClick = { confirmSignOut = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(R.string.profile_sign_out_phone))
            }
        }
    }

    androidx.compose.material3.SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
    }

    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text(stringResource(R.string.profile_sign_out_title)) },
            text = { Text(stringResource(R.string.profile_sign_out_body)) },
            confirmButton = { TextButton(onClick = { confirmSignOut = false; vm.signOut() }) { Text(stringResource(R.string.profile_sign_out)) } },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text(stringResource(R.string.profile_stay_signed_in)) } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LanguageRow(
    p: ProfileDto,
    current: Boolean,
    canRemove: Boolean,
    onLevel: (String) -> Unit,
    onMakeCurrent: () -> Unit,
    onRemove: () -> Unit,
) {
    val look = Languages.look(p.language)
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LanguageSwatch(p.language)
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(look.nativeName, style = MaterialTheme.typography.titleMedium.copy(localeList = look.locale))
                Text(
                    if (current) stringResource(R.string.profile_language_current, look.englishName) else look.englishName,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (current) LocalCandy.current.accentText else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!current) TextButton(onClick = onMakeCurrent) { Text(stringResource(R.string.profile_switch_to), color = LocalCandy.current.accentText) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CEFR.forEach { level ->
                ChoiceChip(selected = p.cefrLevel == level, onClick = { onLevel(level) }, label = { Text(level) })
            }
        }
        if (canRemove) {
            TextButton(onClick = onRemove, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 0.dp)) {
                Text(stringResource(R.string.profile_stop_learning, look.englishName), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
