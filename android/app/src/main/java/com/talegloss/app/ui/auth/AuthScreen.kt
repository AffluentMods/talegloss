package com.talegloss.app.ui.auth

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talegloss.app.R
import com.talegloss.app.data.api.chooseClientCertificate
import com.talegloss.app.data.api.findActivity
import com.talegloss.app.ui.components.Art
import com.talegloss.app.ui.components.Button
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.LanguageSwatch
import com.talegloss.app.ui.components.OutlinedDot
import com.talegloss.app.ui.components.PopIn
import com.talegloss.app.ui.components.Tile
import com.talegloss.app.ui.components.dismissKeyboardOnTap
import com.talegloss.app.ui.theme.Languages
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.LocalDark
import com.talegloss.app.ui.theme.TaleType

@Composable
fun AuthScreen(vm: AuthViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val candy = LocalCandy.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .dismissKeyboardOnTap()
            .safeDrawingPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 32.dp),
    ) {
        Wordmark()
        Spacer(Modifier.height(28.dp))
        AnimatedContent(s.step, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "auth") { step ->
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                when (step) {
                    AuthStep.Server -> ServerStep(s, vm)
                    AuthStep.Setup, AuthStep.Login -> AccountStep(s, vm, setup = step == AuthStep.Setup)
                    AuthStep.Languages -> LanguagesStep(s, vm)
                }
                ErrorNote(s.error)
                Button(
                    onClick = { if (step == AuthStep.Server) vm.connect() else vm.submit() },
                    enabled = !s.busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
                ) {
                    if (s.busy) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = candy.accentText)
                    } else {
                        Text(
                            stringResource(
                                when (step) {
                                    AuthStep.Server -> R.string.auth_connect_to_server
                                    AuthStep.Setup -> R.string.auth_continue
                                    AuthStep.Languages -> R.string.auth_create_my_account
                                    AuthStep.Login -> R.string.auth_sign_in
                                },
                            ),
                        )
                    }
                }
                if (step != AuthStep.Server) {
                    TextButton(onClick = vm::back, enabled = !s.busy, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                        Text(
                            stringResource(if (step == AuthStep.Languages) R.string.auth_back_to_account else R.string.auth_change_server),
                            color = candy.accentText,
                        )
                    }
                }
            }
        }
    }
}

/** The brand moment: the name, a promise, and the languages it speaks in their own scripts and colours. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Wordmark() {
    val dark = LocalDark.current
    PopIn { Art("mascot_wave", Modifier.size(168.dp)) }
    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.displayMedium, color = LocalCandy.current.accentText)
    Text(
        stringResource(R.string.auth_promise),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 8.dp),
    )
    FlowRow(
        Modifier.padding(top = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Languages.all.distinctBy { it.short.substringBefore(' ') }.forEach { l ->
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(color = if (dark) l.dark else l.light)) { append(l.nativeName.substringBefore(" (")) }
                },
                style = TaleType.bookTitleSmall.copy(localeList = l.locale),
            )
        }
    }
}

@Composable
private fun ServerStep(s: AuthState, vm: AuthViewModel) {
    Text(stringResource(R.string.auth_server_title), style = MaterialTheme.typography.headlineSmall)
    Text(
        stringResource(R.string.auth_server_body),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    OutlinedTextField(
        value = s.serverUrl,
        onValueChange = { v -> vm.edit { copy(serverUrl = v) } },
        label = { Text(stringResource(R.string.auth_server_label)) },
        placeholder = { Text(stringResource(R.string.auth_server_placeholder)) },
        singleLine = true,
        shape = MaterialTheme.shapes.medium,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { vm.connect() }),
        modifier = Modifier.fillMaxWidth(),
    )
    val context = LocalContext.current
    val candy = LocalCandy.current
    Tile(
        onClick = {
            context.findActivity()?.let { activity ->
                chooseClientCertificate(activity, s.clientCertAlias, s.serverUrl, vm::setClientCertAlias)
            }
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.cert_title), style = MaterialTheme.typography.titleSmall)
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
                    color = candy.accentText,
                )
            }
        }
    }
}

@Composable
private fun AccountStep(s: AuthState, vm: AuthViewModel, setup: Boolean) {
    Text(
        stringResource(if (setup) R.string.auth_setup_title else R.string.auth_login_title),
        style = MaterialTheme.typography.headlineSmall,
    )
    Text(
        stringResource(if (setup) R.string.auth_setup_body else R.string.auth_login_body),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (setup) {
        OutlinedTextField(
            value = s.displayName,
            onValueChange = { v -> vm.edit { copy(displayName = v) } },
            label = { Text(stringResource(R.string.auth_display_name)) },
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth(),
        )
    }
    OutlinedTextField(
        value = s.username,
        onValueChange = { v -> vm.edit { copy(username = v) } },
        label = { Text(stringResource(R.string.auth_username)) },
        singleLine = true,
        shape = MaterialTheme.shapes.medium,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
        modifier = Modifier.fillMaxWidth(),
    )
    val password = rememberTextFieldState(s.password)
    LaunchedEffect(password) {
        snapshotFlow { password.text.toString() }.collect { v ->
            if (v != vm.state.value.password) vm.edit { copy(password = v) }
        }
    }
    OutlinedSecureTextField(
        state = password,
        label = { Text(stringResource(R.string.auth_password)) },
        supportingText = if (setup) ({ Text(stringResource(R.string.auth_password_hint)) }) else null,
        shape = MaterialTheme.shapes.medium,
        keyboardOptions = KeyboardOptions(imeAction = if (setup) ImeAction.Next else ImeAction.Done),
        onKeyboardAction = { if (!setup) vm.submit() },
        modifier = Modifier.fillMaxWidth(),
    )
    if (setup) {
        OutlinedTextField(
            value = s.setupCode,
            onValueChange = { v -> vm.edit { copy(setupCode = v) } },
            label = { Text(stringResource(R.string.auth_setup_code)) },
            supportingText = { Text(stringResource(R.string.auth_setup_code_hint)) },
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { vm.submit() }),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun LanguagesStep(s: AuthState, vm: AuthViewModel) {
    Text(stringResource(R.string.auth_languages_title), style = MaterialTheme.typography.headlineSmall)
    Text(
        stringResource(R.string.auth_languages_body),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Languages.all.forEach { l ->
            val picked = l.code in s.languages
            Tile(onClick = { vm.toggleLanguage(l.code) }, selected = picked, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    LanguageSwatch(l.code)
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                        Text(l.nativeName, style = MaterialTheme.typography.titleMedium.copy(localeList = l.locale))
                        Text(l.englishName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    OutlinedDot(picked)
                }
            }
        }
    }
}
