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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import com.talegloss.app.ui.components.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talegloss.app.ui.components.LanguageSwatch
import com.talegloss.app.ui.components.dismissKeyboardOnTap
import com.talegloss.app.ui.components.OutlinedDot
import com.talegloss.app.ui.theme.Languages
import com.talegloss.app.ui.theme.LocalDark
import com.talegloss.app.ui.theme.TaleType

@Composable
fun AuthScreen(vm: AuthViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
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
                s.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                Button(
                    onClick = { if (step == AuthStep.Server) vm.connect() else vm.submit() },
                    enabled = !s.busy,
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                ) {
                    if (s.busy) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    } else {
                        Text(
                            when (step) {
                                AuthStep.Server -> "Connect to server"
                                AuthStep.Setup -> "Continue"
                                AuthStep.Languages -> "Create my account"
                                AuthStep.Login -> "Sign in"
                            },
                        )
                    }
                }
                if (step != AuthStep.Server) {
                    TextButton(onClick = vm::back, enabled = !s.busy, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                        Text(if (step == AuthStep.Languages) "Back to account details" else "Use a different server")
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
    com.talegloss.app.ui.components.PopIn { com.talegloss.app.ui.components.Art("mascot_wave", Modifier.size(168.dp)) }
    Text("TaleGloss", style = MaterialTheme.typography.displayMedium, color = com.talegloss.app.ui.theme.LocalCandy.current.accentText)
    Text(
        "Read stories in the language you're learning. Tap any word to understand it, and listen as it's read to you.",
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
    Text("Connect to your server", style = MaterialTheme.typography.headlineSmall)
    Text(
        "TaleGloss runs on your own server. Enter its address, the same one you set up with Docker.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    OutlinedTextField(
        value = s.serverUrl,
        onValueChange = { v -> vm.edit { copy(serverUrl = v) } },
        label = { Text("Server address") },
        placeholder = { Text("https://talegloss.example") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { vm.connect() }),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun AccountStep(s: AuthState, vm: AuthViewModel, setup: Boolean) {
    Text(if (setup) "Create your account" else "Welcome back", style = MaterialTheme.typography.headlineSmall)
    Text(
        if (setup) "This server has no account yet. Yours will be the only one." else "Sign in to pick up where you left off.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (setup) {
        OutlinedTextField(
            value = s.displayName,
            onValueChange = { v -> vm.edit { copy(displayName = v) } },
            label = { Text("Your name") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth(),
        )
    }
    OutlinedTextField(
        value = s.username,
        onValueChange = { v -> vm.edit { copy(username = v) } },
        label = { Text("Username") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
        modifier = Modifier.fillMaxWidth(),
    )
    val password = rememberTextFieldState(s.password)
    LaunchedEffect(password) {
        snapshotFlow { password.text.toString() }.collect { v -> vm.edit { copy(password = v) } }
    }
    OutlinedSecureTextField(
        state = password,
        label = { Text("Password") },
        supportingText = if (setup) ({ Text("At least 12 characters") }) else null,
        keyboardOptions = KeyboardOptions(imeAction = if (setup) ImeAction.Next else ImeAction.Done),
        onKeyboardAction = { if (!setup) vm.submit() },
        modifier = Modifier.fillMaxWidth(),
    )
    if (setup) {
        OutlinedTextField(
            value = s.setupCode,
            onValueChange = { v -> vm.edit { copy(setupCode = v) } },
            label = { Text("Setup code") },
            supportingText = { Text("Printed in the server log when it starts with no account") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { vm.submit() }),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun LanguagesStep(s: AuthState, vm: AuthViewModel) {
    Text("What are you learning?", style = MaterialTheme.typography.headlineSmall)
    Text(
        "Pick one or more. You can add others later, and switch between them any time from the top of the screen.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Languages.all.forEach { l ->
            val picked = l.code in s.languages
            Surface(
                onClick = { vm.toggleLanguage(l.code) },
                shape = MaterialTheme.shapes.medium,
                color = if (picked) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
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
