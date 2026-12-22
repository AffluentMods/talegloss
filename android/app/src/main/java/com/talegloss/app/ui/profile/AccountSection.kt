package com.talegloss.app.ui.profile

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talegloss.app.R
import com.talegloss.app.data.api.DeviceSessionDto
import com.talegloss.app.data.api.MemberDto
import com.talegloss.app.ui.auth.FieldShape
import com.talegloss.app.ui.auth.PasswordField
import com.talegloss.app.ui.components.Button
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.FilledTonalButton
import com.talegloss.app.ui.components.IconWell
import com.talegloss.app.ui.components.ListRow
import com.talegloss.app.ui.components.SectionHeader
import com.talegloss.app.ui.notebook.friendlyDate
import com.talegloss.app.ui.theme.LocalCandy
import java.math.BigDecimal
import java.math.RoundingMode

/** Rows for the password, the devices and the household. A server without them shows nothing here. */
@Composable
internal fun AccountSection(isOwner: Boolean, serverUrl: String?, vm: AccountViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val devices = s.devices
    val household = s.household
    if (devices != null || household != null) SectionHeader(stringResource(R.string.profile_account))
    if (devices != null) {
        ListRow(stringResource(R.string.profile_password), onClick = { vm.open(AccountPanel.Password) }, start = { IconWell(Icons.Outlined.Lock) })
        ListRow(
            stringResource(R.string.profile_devices),
            sub = stringResource(R.string.profile_devices_sub),
            onClick = { vm.open(AccountPanel.Devices) },
            divider = household != null && isOwner,
            start = { IconWell(Icons.Outlined.Devices) },
        )
    }
    if (household != null && isOwner) {
        ListRow(
            stringResource(R.string.profile_household),
            sub = stringResource(R.string.profile_household_sub),
            onClick = { vm.open(AccountPanel.Household) },
            divider = false,
            start = { IconWell(Icons.Outlined.Group) },
        )
    }
    when (s.open) {
        AccountPanel.Password -> Panel(stringResource(R.string.profile_password), vm::close) { ChangePassword(s, vm) }
        AccountPanel.Devices -> Panel(stringResource(R.string.profile_devices), vm::close) { Devices(s, vm) }
        AccountPanel.Household -> Panel(stringResource(R.string.profile_household), vm::close) { Household(s, vm, serverUrl) }
        null -> Unit
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Panel(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            content()
        }
    }
}

@Composable
private fun ChangePassword(s: AccountState, vm: AccountViewModel) {
    if (s.passwordChanged) {
        Text(stringResource(R.string.profile_password_done), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        Wide(stringResource(R.string.common_ok), true, vm::close)
        return
    }
    Soft(stringResource(R.string.profile_password_body))
    PasswordField(stringResource(R.string.profile_password_current), s.currentPassword, { v -> vm.edit { copy(currentPassword = v) } }, new = false)
    PasswordField(stringResource(R.string.profile_password_new), s.newPassword, { v -> vm.edit { copy(newPassword = v) } }, new = true, hint = stringResource(R.string.auth_password_hint))
    PasswordField(stringResource(R.string.auth_password_again), s.newPasswordAgain, { v -> vm.edit { copy(newPasswordAgain = v) } }, new = true, onDone = vm::changePassword)
    ErrorNote(s.error)
    Wide(stringResource(R.string.profile_password), !s.busy, vm::changePassword)
}

@Composable
private fun Devices(s: AccountState, vm: AccountViewModel) {
    var ending by remember { mutableStateOf<DeviceSessionDto?>(null) }
    var endingOthers by remember { mutableStateOf(false) }
    val devices = s.devices.orEmpty()
    ErrorNote(s.error)
    Column {
        devices.forEachIndexed { i, d ->
            val used = friendlyDate(d.lastUsedAt ?: d.createdAt, stringResource(R.string.notebook_today), stringResource(R.string.notebook_yesterday))
            ListRow(
                d.deviceName.ifBlank { stringResource(R.string.profile_device_unnamed) },
                sub = if (d.current) stringResource(R.string.profile_device_this) else stringResource(R.string.profile_device_used, used),
                divider = i < devices.lastIndex,
                end = { if (!d.current) TextButton(onClick = { ending = d }, enabled = !s.busy) { Text(stringResource(R.string.profile_sign_out), color = LocalCandy.current.accentText) } },
            )
        }
    }
    if (devices.count { !it.current } > 1) {
        FilledTonalButton(onClick = { endingOthers = true }, enabled = !s.busy, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)) { Text(stringResource(R.string.profile_devices_end_others)) }
    }
    ending?.let { d ->
        ConfirmSignOut(stringResource(R.string.profile_device_end_title, d.deviceName.ifBlank { stringResource(R.string.profile_device_unnamed) }), { ending = null }) { vm.signOut(d) }
    }
    if (endingOthers) ConfirmSignOut(stringResource(R.string.profile_devices_end_title), { endingOthers = false }, vm::signOutOthers)
}

@Composable
private fun ConfirmSignOut(title: String, onClose: () -> Unit, onYes: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text(title) },
    text = { Text(stringResource(R.string.profile_device_end_body)) },
    confirmButton = { TextButton(onClick = { onClose(); onYes() }) { Text(stringResource(R.string.profile_sign_out), color = LocalCandy.current.accentText) } },
    dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.profile_stay_signed_in), color = LocalCandy.current.accentText) } },
)

@Composable
private fun Household(s: AccountState, vm: AccountViewModel, serverUrl: String?) {
    val h = s.household ?: return
    var budget by remember { mutableStateOf<MemberDto?>(null) }
    val context = LocalContext.current
    Soft(stringResource(R.string.profile_household_body))
    ErrorNote(s.error)
    Column {
        h.members.forEachIndexed { i, m ->
            ListRow(
                m.displayName.ifBlank { m.username },
                sub = stringResource(R.string.profile_member_spent, dollars(m.monthCostUsd, 2), dollars(m.monthlyBudgetUsd, 0)),
                divider = i < h.members.lastIndex,
                end = { TextButton(onClick = { budget = m }, enabled = !s.busy) { Text(stringResource(R.string.profile_budget_change), color = LocalCandy.current.accentText) } },
            )
        }
    }
    val total = dollars(h.serverMonthCostUsd, 2)
    Soft(h.serverBudgetUsd?.let { stringResource(R.string.profile_server_spent_of, total, dollars(it, 0)) } ?: stringResource(R.string.profile_server_spent, total))

    val invite = s.invite
    if (invite == null) {
        Wide(stringResource(R.string.profile_invite), !s.busy, vm::invite)
    } else {
        val until = friendlyDate(invite.expiresAt, stringResource(R.string.notebook_today), stringResource(R.string.notebook_yesterday))
        SelectionContainer { Text(invite.code, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        Soft(stringResource(R.string.profile_invite_body, until))
        val message = stringResource(R.string.profile_invite_message, serverUrl.orEmpty().trimEnd('/'), invite.code)
        Wide(stringResource(R.string.profile_invite_share), true) {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, message)
            context.startActivity(Intent.createChooser(send, null))
        }
    }
    budget?.let { m ->
        BudgetDialog(stringResource(R.string.profile_budget_for, m.displayName.ifBlank { m.username }), m.monthlyBudgetUsd, { budget = null }) { vm.setMemberBudget(m, it) }
    }
}

/** Asks for a monthly amount in whole dollars. */
@Composable
internal fun BudgetDialog(title: String, now: String, onClose: () -> Unit, onSave: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf(dollars(now, 0)) }
    val amount = budgetAmount(text)
    val save = { if (amount != null) { onClose(); onSave(amount) } }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(stringResource(R.string.profile_budget_amount)) },
                    prefix = { Text("$") },
                    singleLine = true,
                    isError = amount == null,
                    supportingText = if (amount == null) ({ Text(stringResource(R.string.profile_budget_wrong)) }) else null,
                    shape = FieldShape,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { save() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(stringResource(R.string.profile_budget_note), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = save, enabled = amount != null) { Text(stringResource(R.string.profile_budget_save), color = LocalCandy.current.accentText) } },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.profile_budget_cancel), color = LocalCandy.current.accentText) } },
    )
}

/** What the server accepts: whole dollars from 0 to 10000. Null for anything else. */
internal fun budgetAmount(text: String): String? = text.trim().toIntOrNull()?.takeIf { it in 0..10_000 }?.toString()

internal fun dollars(usd: String, digits: Int): String = (usd.toBigDecimalOrNull() ?: BigDecimal.ZERO).setScale(digits, RoundingMode.HALF_UP).toPlainString()

@Composable
private fun Soft(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Wide(label: String, enabled: Boolean, onClick: () -> Unit) =
    Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)) { Text(label) }
