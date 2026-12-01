package com.talegloss.app.ui.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talegloss.app.R

@Composable
fun AuthScreen(vm: AuthViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 28.dp, vertical = 48.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.displaySmall)
        Text(
            stringResource(R.string.tagline),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(16.dp))

        when (s.step) {
            AuthStep.Server -> {
                Text(stringResource(R.string.auth_server_intro), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = s.serverUrl,
                    onValueChange = { v -> vm.edit { copy(serverUrl = v) } },
                    label = { Text(stringResource(R.string.auth_server_label)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { vm.connect() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            AuthStep.Setup, AuthStep.Login -> {
                val setup = s.step == AuthStep.Setup
                Text(
                    stringResource(if (setup) R.string.auth_setup_intro else R.string.auth_login_intro),
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = s.username,
                    onValueChange = { v -> vm.edit { copy(username = v) } },
                    label = { Text(stringResource(R.string.auth_username)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (setup) {
                    OutlinedTextField(
                        value = s.displayName,
                        onValueChange = { v -> vm.edit { copy(displayName = v) } },
                        label = { Text(stringResource(R.string.auth_display_name)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                val password = rememberTextFieldState()
                LaunchedEffect(password) {
                    snapshotFlow { password.text.toString() }.collect { v -> vm.edit { copy(password = v) } }
                }
                OutlinedSecureTextField(
                    state = password,
                    label = { Text(stringResource(R.string.auth_password)) },
                    supportingText = if (setup) ({ Text(stringResource(R.string.auth_password_hint)) }) else null,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    onKeyboardAction = { vm.submit() },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        s.error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }

        Button(
            onClick = { if (s.step == AuthStep.Server) vm.connect() else vm.submit() },
            enabled = !s.busy,
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) {
            if (s.busy) {
                CircularProgressIndicator(modifier = Modifier.height(20.dp), strokeWidth = 2.dp)
            } else {
                Text(
                    stringResource(
                        when (s.step) {
                            AuthStep.Server -> R.string.auth_connect
                            AuthStep.Setup -> R.string.auth_create
                            AuthStep.Login -> R.string.auth_sign_in
                        },
                    ),
                )
            }
        }
        if (s.step != AuthStep.Server) {
            TextButton(onClick = vm::back, enabled = !s.busy) { Text(stringResource(R.string.auth_change_server)) }
        }
    }
}
