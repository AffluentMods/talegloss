package com.talegloss.app.ui.library

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.talegloss.app.R
import com.talegloss.app.data.api.GenerationDto

/**
 * Where the writing of a generated book has got to, from the app's strings. The same as
 * [GenerationDto.describe], which stays for code that has no Context.
 */
@Composable
fun generationStatus(g: GenerationDto): String? = when (g.stage) {
    "queued" -> stringResource(R.string.library_gen_queued)
    "planning" -> stringResource(R.string.library_gen_planning)
    "writing" -> stringResource(R.string.library_gen_writing, g.chaptersWritten + 1, g.chaptersTotal.coerceAtLeast(g.chaptersWritten + 1))
    "finishing" -> stringResource(R.string.library_gen_finishing)
    "stopped" -> g.error.ifBlank { stringResource(R.string.library_gen_stopped) }
    "cancelled" -> stringResource(R.string.library_gen_cancelled)
    else -> null
}
