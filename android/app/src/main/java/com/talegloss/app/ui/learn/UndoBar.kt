package com.talegloss.app.ui.learn

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.talegloss.app.R

/** Says what was just removed, with a way to bring it back. [what] tells one removal from the next; null shows nothing. */
@Composable
internal fun UndoBar(what: Any?, message: String, onUndo: () -> Unit, modifier: Modifier = Modifier) {
    val host = remember { SnackbarHostState() }
    val label = stringResource(R.string.learn_undo)
    val undo by rememberUpdatedState(onUndo)
    LaunchedEffect(what) {
        if (what != null && host.showSnackbar(message, label, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) undo()
    }
    SnackbarHost(host, modifier)
}
