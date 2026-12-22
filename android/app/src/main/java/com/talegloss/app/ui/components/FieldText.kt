package com.talegloss.app.ui.components

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.ImeAction
import com.talegloss.app.ui.theme.LocalLanguage

/**
 * The text a field shows while its real value lives in a view model.
 *
 * View model state comes back a moment after each key press. A field that waits for it can double or
 * drop letters when someone types fast, so the field keeps its own copy and only takes the view
 * model's text when that text isn't an echo of what was just typed.
 */
internal class FieldText(initial: String) {
    var text by mutableStateOf(initial)
        private set
    private val awaiting = ArrayDeque<String>()
    private var seen = initial

    fun typed(value: String) {
        text = value
        awaiting.addLast(value)
    }

    fun arrived(value: String) {
        if (value == seen) return
        seen = value
        val echo = awaiting.indexOf(value)
        if (echo >= 0) {
            repeat(echo + 1) { awaiting.removeFirst() }
        } else {
            awaiting.clear()
            text = value
        }
    }
}

/** The text to show and what to call when it changes, for a field backed by view model state. */
@Composable
fun rememberFieldText(value: String, onChange: (String) -> Unit): Pair<String, (String) -> Unit> {
    val field = remember { FieldText(value) }
    val send by rememberUpdatedState(onChange)
    field.arrived(value)
    val change = remember(field) { { new: String -> field.typed(new); send(new) } }
    return field.text to change
}

/**
 * For writing in the language being learned. The keyboard is asked for that language, and never
 * changes a word by itself: an English keyboard turns "fue" into "fuel".
 */
@Composable
fun studyKeyboard(action: ImeAction = ImeAction.Unspecified): KeyboardOptions =
    KeyboardOptions(autoCorrectEnabled = false, imeAction = action, hintLocales = LocalLanguage.current.locale)
