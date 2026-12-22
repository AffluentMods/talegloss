package com.talegloss.app.ui.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.talegloss.app.R

internal const val MIN_PASSWORD = 12

internal val FieldShape = RoundedCornerShape(18.dp)

/** A field with its name above it and an optional hint below. */
@Composable
internal fun Labelled(label: String, hint: String?, field: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.clearAndSetSemantics {})
        field()
        if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * A password with a way to look at it. [new] tells password managers to offer a fresh one.
 * It is never written to the screen's saved state; [value] in the view model outlives a rotation.
 */
@Composable
internal fun PasswordField(label: String, value: String, onValue: (String) -> Unit, new: Boolean, hint: String? = null, onDone: (() -> Unit)? = null) {
    val text = remember { TextFieldState(value) }
    var shown by remember { mutableStateOf(false) }
    val now by rememberUpdatedState(value)
    val change by rememberUpdatedState(onValue)
    LaunchedEffect(text) {
        // Only real typing counts as an edit: reporting the first text would clear a server error.
        snapshotFlow { text.text.toString() }.collect { if (it != now) change(it) }
    }
    Labelled(label, hint) {
        OutlinedSecureTextField(
            state = text,
            shape = FieldShape,
            textObfuscationMode = if (shown) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = if (onDone != null) ImeAction.Done else ImeAction.Next),
            onKeyboardAction = { next -> if (onDone != null) onDone() else next() },
            trailingIcon = {
                IconButton(onClick = { shown = !shown }) {
                    Icon(if (shown) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, stringResource(if (shown) R.string.auth_hide_password else R.string.auth_show_password))
                }
            },
            modifier = Modifier.fillMaxWidth().semantics {
                contentDescription = label
                contentType = if (new) ContentType.NewPassword else ContentType.Password
            },
        )
    }
}

/** What is wrong with a new password, or null. */
internal fun passwordProblem(password: String, again: String): String? = when {
    password.length < MIN_PASSWORD -> "Use at least $MIN_PASSWORD characters for the password."
    password != again -> "The two passwords aren't the same."
    else -> null
}
