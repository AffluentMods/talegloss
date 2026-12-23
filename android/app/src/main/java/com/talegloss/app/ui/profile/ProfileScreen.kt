package com.talegloss.app.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talegloss.app.R
import com.talegloss.app.data.api.MeDto
import com.talegloss.app.data.api.ProfileDto
import com.talegloss.app.data.api.UsageDto
import com.talegloss.app.data.api.chooseClientCertificate
import com.talegloss.app.data.api.findActivity
import com.talegloss.app.data.api.language
import com.talegloss.app.offline.DownloadsSetting
import com.talegloss.app.reminder.ReminderSetting
import com.talegloss.app.ui.components.BackHeader
import com.talegloss.app.ui.components.CEFR
import com.talegloss.app.ui.components.ChunkyProgress
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.IconWell
import com.talegloss.app.ui.components.LanguageDot
import com.talegloss.app.ui.components.ListRow
import com.talegloss.app.ui.components.OverflowMenu
import com.talegloss.app.ui.components.PickOne
import com.talegloss.app.ui.components.SectionHeader
import com.talegloss.app.ui.components.levelHint
import com.talegloss.app.ui.theme.Languages
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.LocalDark
import java.math.BigDecimal
import java.math.RoundingMode

@Composable
fun ProfileScreen(onBack: () -> Unit, onLanguages: () -> Unit, onMemory: () -> Unit = {}, vm: ProfileViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    var changeBudget by rememberSaveable { mutableStateOf(false) }
    var confirmSignOut by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val resources = LocalContext.current.resources
    LaunchedEffect(s.removed) {
        val (code, _) = s.removed ?: return@LaunchedEffect
        val r = snackbar.showSnackbar(
            resources.getString(R.string.profile_removed_language, Languages.look(code).englishName),
            actionLabel = resources.getString(R.string.profile_undo),
            duration = SnackbarDuration.Long,
        )
        if (r == SnackbarResult.ActionPerformed) vm.undoRemove() else vm.clearRemoved()
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            BackHeader(stringResource(R.string.tab_profile), onBack)
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 24.dp)) {
                val me = s.me
                if (me != null) Person(me)
                ErrorNote(s.error, Modifier.padding(top = 12.dp), onRetry = vm::refresh)

                SectionHeader(stringResource(R.string.profile_languages))
                val active = me?.languages.orEmpty().filter { it.active }
                active.forEachIndexed { i, p ->
                    LanguageRow(
                        p,
                        current = me?.language == p.language,
                        canRemove = active.size > 1,
                        divider = i < active.lastIndex,
                        onLevel = { vm.setLevel(p.language, it) },
                        onMakeCurrent = { vm.setCurrent(p.language) },
                        onRemove = { vm.remove(p.language) },
                    )
                }
                val candy = LocalCandy.current
                TextButton(onClick = onLanguages, shape = RoundedCornerShape(6.dp), contentPadding = PaddingValues(horizontal = 0.dp), modifier = Modifier.heightIn(min = 52.dp)) {
                    Icon(Icons.Filled.Add, contentDescription = null, tint = candy.accentText, modifier = Modifier.size(20.dp))
                    Text(stringResource(R.string.profile_add_language), color = candy.accentText, modifier = Modifier.padding(start = 8.dp))
                }

                SectionHeader(stringResource(R.string.profile_your_tutor))
                ListRow(
                    stringResource(R.string.profile_memory_title),
                    sub = stringResource(if (me?.remember != false) R.string.profile_memory_on else R.string.profile_memory_off),
                    onClick = onMemory,
                    divider = false,
                    start = { IconWell(Icons.Outlined.Psychology) },
                )

                // Hidden on a server too old to change it.
                me?.dailyGoal?.let { goal ->
                    SectionHeader(stringResource(R.string.profile_daily_goal))
                    ListRow(
                        stringResource(R.string.profile_daily_goal_title),
                        sub = stringResource(R.string.profile_daily_goal_sub),
                        divider = false,
                        start = { IconWell(Icons.Outlined.Flag) },
                        end = {
                            PickOne(
                                goal.toString(),
                                (DAILY_GOALS + goal).distinct().sorted().map { it to stringResource(R.string.profile_daily_goal_points, it) },
                                vm::setDailyGoal,
                                description = stringResource(R.string.profile_daily_goal),
                            )
                        },
                    )
                }

                s.usage?.let { Budget(it, onChange = if (me?.canSetBudget == true) ({ changeBudget = true }) else null) }

                AccountSection(isOwner = me?.isOwner == true, serverUrl = s.serverUrl)

                SectionHeader(stringResource(R.string.profile_this_phone))
                ReminderSetting()
                DownloadsSetting()
                val context = LocalContext.current
                ListRow(
                    stringResource(R.string.cert_title),
                    sub = s.clientCertAlias ?: stringResource(R.string.cert_optional_none),
                    onClick = {
                        context.findActivity()?.let { activity -> chooseClientCertificate(activity, s.clientCertAlias, s.serverUrl, vm::setClientCertAlias) }
                    },
                    start = { IconWell(Icons.Outlined.Shield) },
                    end = {
                        if (s.clientCertAlias != null) {
                            TextButton(onClick = { vm.setClientCertAlias(null) }) { Text(stringResource(R.string.cert_clear), color = candy.accentText) }
                        } else {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                )
                ListRow(
                    stringResource(R.string.profile_sign_out),
                    sub = stringResource(R.string.profile_sign_out_sub),
                    onClick = { confirmSignOut = true },
                    divider = false,
                    start = { IconWell(Icons.AutoMirrored.Outlined.Logout) },
                    end = {},
                )
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
    }

    if (changeBudget) BudgetDialog(stringResource(R.string.profile_budget), s.usage?.budgetUsd.orEmpty(), { changeBudget = false }, vm::setBudget)
    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text(stringResource(R.string.profile_sign_out_title)) },
            text = { Text(stringResource(R.string.profile_sign_out_body)) },
            confirmButton = { TextButton(onClick = { confirmSignOut = false; vm.signOut() }) { Text(stringResource(R.string.profile_sign_out), color = LocalCandy.current.accentText) } },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text(stringResource(R.string.profile_stay_signed_in), color = LocalCandy.current.accentText) } },
        )
    }
}

@Composable
private fun Person(me: MeDto) {
    val candy = LocalCandy.current
    Row(Modifier.padding(top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(60.dp).clip(CircleShape).background(candy.accentTint), contentAlignment = Alignment.Center) {
            val initials = me.displayName.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() }
            Text(initials, style = MaterialTheme.typography.headlineSmall, color = candy.accentText)
        }
        Column(Modifier.weight(1f)) {
            Text(me.displayName, style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.profile_signed_in_as, me.username), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private val DAILY_GOALS = listOf(10, 20, 30, 50, 100)

@Composable
private fun Budget(u: UsageDto, onChange: (() -> Unit)?) {
    val cost = u.costUsd.toBigDecimalOrNull() ?: BigDecimal.ZERO
    val budget = u.budgetUsd.toBigDecimalOrNull() ?: BigDecimal.ZERO
    SectionHeader(stringResource(R.string.profile_budget), action = stringResource(R.string.profile_budget_change).takeIf { onChange != null }, onAction = onChange ?: {})
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (budget > BigDecimal.ZERO) ChunkyProgress(cost.divide(budget, 4, RoundingMode.HALF_UP).toFloat(), Modifier.weight(1f))
        Text(
            stringResource(R.string.profile_budget_of, cost.setScale(2, RoundingMode.HALF_UP).toPlainString(), budget.setScale(0, RoundingMode.HALF_UP).toPlainString()),
            style = MaterialTheme.typography.titleSmall,
        )
    }
    Text(stringResource(R.string.profile_budget_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
}

@Composable
private fun LanguageRow(
    p: ProfileDto,
    current: Boolean,
    canRemove: Boolean,
    divider: Boolean,
    onLevel: (String) -> Unit,
    onMakeCurrent: () -> Unit,
    onRemove: () -> Unit,
) {
    val look = Languages.look(p.language)
    val color = if (LocalDark.current) look.dark else look.light
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min = 58.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            LanguageDot(color)
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(look.nativeName, style = MaterialTheme.typography.titleMedium.copy(localeList = look.locale))
                Text(
                    if (current) stringResource(R.string.profile_current) else look.englishName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val level = stringResource(R.string.library_create_level)
            PickOne(
                p.cefrLevel,
                CEFR.map { it to "$it, ${levelHint(it).replaceFirstChar { c -> c.lowercase() }}" },
                onLevel,
                filled = true,
                description = "${look.englishName}, $level: ${p.cefrLevel}",
            )
            val use = stringResource(R.string.profile_switch_to)
            val stop = stringResource(R.string.profile_stop_learning, look.englishName)
            val options = buildList<Pair<String, () -> Unit>> {
                if (!current) add(use to onMakeCurrent)
                if (canRemove) add(stop to onRemove)
            }
            if (options.isNotEmpty()) OverflowMenu(options, name = look.englishName)
        }
        if (divider) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}
