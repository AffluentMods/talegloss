package com.talegloss.app.reminder

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.talegloss.app.R
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.ListRow
import com.talegloss.app.ui.components.SettingSwitch
import com.talegloss.app.ui.theme.LocalCandy
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class ReminderViewModel @Inject constructor(private val reminder: Reminder) : ViewModel() {
    val prefs: StateFlow<ReminderPrefs> = reminder.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, ReminderPrefs())
    fun set(p: ReminderPrefs) = viewModelScope.launch { reminder.set(p) }
    fun allowed() = reminder.allowed()
}

/** The daily reminder in Profile. Android is asked for permission only when it is turned on. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReminderSetting(vm: ReminderViewModel = hiltViewModel()) {
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(vm.allowed()) }
    var refused by rememberSaveable { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        allowed = vm.allowed() // it may have been changed in Android's settings
        onPauseOrDispose {}
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        allowed = vm.allowed()
        refused = !granted
        if (granted) vm.set(prefs.copy(on = true))
    }
    val time = LocalTime.of(prefs.hour, prefs.minute)
        .format(DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a"))
    Column {
        SettingSwitch(
            stringResource(R.string.reminder_title),
            prefs.on && allowed,
            { on ->
                when {
                    !on -> vm.set(prefs.copy(on = false))
                    allowed -> vm.set(prefs.copy(on = true))
                    Build.VERSION.SDK_INT >= 33 -> ask.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else -> refused = true
                }
            },
            sub = stringResource(R.string.reminder_sub),
        )
        if (prefs.on && allowed) ListRow(stringResource(R.string.reminder_when), sub = time, onClick = { picking = true })
        if (!allowed && (refused || prefs.on)) {
            ErrorNote(stringResource(R.string.reminder_blocked))
            TextButton(onClick = {
                context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            }) { Text(stringResource(R.string.reminder_open_settings), color = LocalCandy.current.accentText) }
        }
    }
    if (picking) {
        val state = rememberTimePickerState(prefs.hour, prefs.minute, DateFormat.is24HourFormat(context))
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text(stringResource(R.string.reminder_when)) },
            text = { TimePicker(state, colors = TimePickerDefaults.colors(clockDialColor = MaterialTheme.colorScheme.background)) },
            confirmButton = {
                TextButton(onClick = { picking = false; vm.set(prefs.copy(hour = state.hour, minute = state.minute)) }) {
                    Text(stringResource(R.string.reminder_set), color = LocalCandy.current.accentText)
                }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(R.string.reminder_cancel), color = LocalCandy.current.accentText) } },
        )
    }
}
