package com.talegloss.app.ui.auth

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.edit
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talegloss.app.R
import com.talegloss.app.data.api.LanguageInfoDto
import com.talegloss.app.data.api.chooseClientCertificate
import com.talegloss.app.data.api.findActivity
import com.talegloss.app.ui.components.Art
import com.talegloss.app.ui.components.BackHeader
import com.talegloss.app.ui.components.Button
import com.talegloss.app.ui.components.CEFR
import com.talegloss.app.ui.components.Dock
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.GlossMark
import com.talegloss.app.ui.components.GlossText
import com.talegloss.app.ui.components.LanguageOption
import com.talegloss.app.ui.components.OutlinedDot
import com.talegloss.app.ui.components.dismissKeyboardOnTap
import com.talegloss.app.ui.components.findSpan
import com.talegloss.app.ui.components.pageWidth
import com.talegloss.app.ui.components.rememberFieldText
import com.talegloss.app.ui.theme.Languages
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.TaleGlossTheme
import com.talegloss.app.ui.theme.TaleType

@Composable
fun AuthScreen(vm: AuthViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    BackHandler(enabled = s.step != AuthStep.Server && !s.busy) { vm.back() }
    AnimatedContent(s.step, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "auth") { step ->
        when (step) {
            AuthStep.Server -> Banner(tall = true, top = { Promise() }) { ServerStep(s, vm) }
            AuthStep.Login -> Banner(tall = false, top = { WelcomeBack() }) { LoginStep(s, vm) }
            AuthStep.Setup, AuthStep.Join -> AccountStep(s, vm)
            AuthStep.Languages -> LanguagesStep(s, vm)
        }
    }
}

/** A coloured panel with the mascot at the top, and the form under it. */
@Composable
private fun Banner(tall: Boolean, top: @Composable BoxScope.() -> Unit, form: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().dismissKeyboardOnTap().verticalScroll(rememberScrollState()).imePadding().navigationBarsPadding()) {
        Box(Modifier.fillMaxWidth().background(LocalCandy.current.accentTint), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.widthIn(max = 560.dp).fillMaxWidth().statusBarsPadding().heightIn(min = if (tall) 296.dp else 220.dp)) { top() }
        }
        Column(Modifier.align(Alignment.CenterHorizontally).widthIn(max = 560.dp).fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = form)
    }
}

/** What the app does, shown by doing it: a sentence with two of its words glossed. */
@Composable
private fun BoxScope.Promise() {
    val sentence = stringResource(R.string.auth_demo_sentence)
    val marks = listOf(
        stringResource(R.string.auth_demo_word_1) to stringResource(R.string.auth_demo_meaning_1),
        stringResource(R.string.auth_demo_word_2) to stringResource(R.string.auth_demo_meaning_2),
    ).mapNotNull { (word, meaning) -> findSpan(sentence, word)?.let { GlossMark(it, meaning) } }
    Art("mascot_wave", Modifier.align(Alignment.BottomEnd).size(150.dp).offset(x = 2.dp, y = 8.dp))
    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 18.dp)) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.displayMedium, color = LocalCandy.current.accentText, modifier = Modifier.semantics { heading() })
        GlossText(
            AnnotatedString(sentence),
            marks,
            Modifier.padding(top = 12.dp),
            style = TaleType.studyLarge.copy(fontSize = 26.sp, lineHeight = 36.sp, localeList = LocaleList("es-MX")),
        )
        Text(stringResource(R.string.auth_promise_short), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 18.dp).fillMaxWidth(0.46f))
    }
}

@Composable
private fun BoxScope.WelcomeBack() {
    Art("mascot_sleep", Modifier.align(Alignment.BottomEnd).padding(end = 8.dp).size(168.dp))
    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 32.dp, bottom = 20.dp)) {
        Text(stringResource(R.string.auth_login_title), style = MaterialTheme.typography.displaySmall, color = LocalCandy.current.accentText, modifier = Modifier.semantics { heading() })
        Text(stringResource(R.string.auth_login_where), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp).fillMaxWidth(0.52f))
    }
}

/** A text field with its name above it and an optional hint below. */
@Composable
private fun Field(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    keyboard: KeyboardOptions,
    hint: String? = null,
    placeholder: String? = null,
    content: ContentType? = null,
    onDone: (() -> Unit)? = null,
) {
    val (text, change) = rememberFieldText(value, onValue)
    Labelled(label, hint) {
        OutlinedTextField(
            value = text,
            onValueChange = change,
            placeholder = placeholder?.let { { Text(it) } },
            singleLine = true,
            shape = FieldShape,
            keyboardOptions = keyboard,
            keyboardActions = if (onDone != null) KeyboardActions(onDone = { onDone() }, onGo = { onDone() }) else KeyboardActions.Default,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = label; if (content != null) contentType = content },
        )
    }
}

@Composable
private fun MainButton(text: String, busy: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled && !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)) {
        if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text(text)
    }
}

@Composable
private fun ColumnScope.QuietButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text(text, color = LocalCandy.current.accentText) }
}

@Composable
private fun ColumnScope.ServerStep(s: AuthState, vm: AuthViewModel) {
    Column {
        Text(stringResource(R.string.auth_server_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        Text(stringResource(R.string.auth_server_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Field(
        stringResource(R.string.auth_server_label),
        s.serverUrl,
        { v -> vm.edit { copy(serverUrl = v) } },
        KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
        placeholder = stringResource(R.string.auth_server_placeholder),
        onDone = vm::connect,
    )
    ErrorNote(s.error)
    MainButton(stringResource(R.string.auth_connect_to_server), s.busy, onClick = vm::connect)
    val context = LocalContext.current
    QuietButton(s.clientCertAlias?.let { stringResource(R.string.cert_selected_label, it) } ?: stringResource(R.string.auth_use_certificate), !s.busy) {
        context.findActivity()?.let { activity -> chooseClientCertificate(activity, s.clientCertAlias, s.serverUrl, vm::setClientCertAlias) }
    }
    if (s.clientCertAlias != null) QuietButton(stringResource(R.string.auth_clear_certificate), !s.busy) { vm.setClientCertAlias(null) }
}

@Composable
private fun ColumnScope.LoginStep(s: AuthState, vm: AuthViewModel) {
    Field(
        stringResource(R.string.auth_username),
        s.username,
        { v -> vm.edit { copy(username = v) } },
        KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Next),
        content = ContentType.Username,
    )
    PasswordField(stringResource(R.string.auth_password), s.password, { v -> vm.edit { copy(password = v) } }, new = false, onDone = vm::submit)
    ErrorNote(s.error)
    MainButton(stringResource(R.string.auth_sign_in), s.busy, onClick = vm::submit)
    QuietButton(stringResource(R.string.auth_join), !s.busy, vm::join)
    QuietButton(stringResource(R.string.auth_change_server), !s.busy, vm::back)
}

/** Who the new account is for, and the code that allows it: the server's own, or an invite. */
@Composable
private fun AccountStep(s: AuthState, vm: AuthViewModel) {
    val code = KeyboardOptions(capitalization = if (s.joining) KeyboardCapitalization.Characters else KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Done)
    Column(Modifier.fillMaxSize().dismissKeyboardOnTap().wrapContentWidth().pageWidth().statusBarsPadding().imePadding().navigationBarsPadding()) {
        BackHeader(stringResource(if (s.joining) R.string.auth_join_title else R.string.auth_setup_title), vm::back)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(if (s.joining) R.string.auth_join_body else R.string.auth_setup_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Field(
                stringResource(R.string.auth_display_name),
                s.displayName,
                { v -> vm.edit { copy(displayName = v) } },
                KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
                content = ContentType.PersonFullName,
            )
            Field(
                stringResource(R.string.auth_username),
                s.username,
                { v -> vm.edit { copy(username = v) } },
                KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Next),
                content = ContentType.NewUsername,
            )
            PasswordField(stringResource(R.string.auth_password), s.password, { v -> vm.edit { copy(password = v) } }, new = true, hint = stringResource(R.string.auth_password_hint))
            PasswordField(stringResource(R.string.auth_password_again), s.passwordAgain, { v -> vm.edit { copy(passwordAgain = v) } }, new = true)
            if (s.joining) {
                Field(stringResource(R.string.auth_invite_code), s.inviteCode, { v -> vm.edit { copy(inviteCode = v) } }, code, hint = stringResource(R.string.auth_invite_code_where), onDone = vm::submit)
            } else {
                Field(stringResource(R.string.auth_setup_code), s.setupCode, { v -> vm.edit { copy(setupCode = v) } }, code, hint = stringResource(R.string.auth_setup_code_where), onDone = vm::submit)
            }
            Spacer(Modifier.height(8.dp))
        }
        Dock {
            // Beside the button that was just tapped, where it is seen.
            ErrorNote(s.error, Modifier.padding(bottom = 10.dp))
            MainButton(stringResource(R.string.auth_choose_languages), s.busy, onClick = vm::submit)
        }
    }
}

@Composable
private fun LanguagesStep(s: AuthState, vm: AuthViewModel) {
    // The app takes on the first language's colour as soon as it is picked.
    TaleGlossTheme(language = s.languages.firstOrNull()) {
        Column(Modifier.fillMaxSize().wrapContentWidth().pageWidth().statusBarsPadding().navigationBarsPadding()) {
            BackHeader(stringResource(R.string.auth_languages_title), vm::back)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
                Text(
                    stringResource(R.string.auth_languages_how),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 12.dp),
                )
                Languages.all.forEach { l ->
                    LanguageOption(
                        LanguageInfoDto(l.code, l.englishName, l.nativeName, CEFR, hasNarration = true),
                        level = if (l.code in s.languages) s.levels[l.code] ?: "A1" else null,
                        onPick = { vm.toggleLanguage(l.code) },
                        onLevel = { vm.setLevel(l.code, it) },
                        mark = { OutlinedDot(false) },
                    )
                }
                Spacer(Modifier.height(12.dp))
            }
            Dock(line = true) {
                ErrorNote(s.error, Modifier.padding(bottom = 10.dp))
                MainButton(stringResource(R.string.auth_create_my_account), s.busy, enabled = s.languages.isNotEmpty(), onClick = vm::submit)
            }
        }
    }
}
