package com.talegloss.app.offline

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talegloss.app.R
import com.talegloss.app.ui.components.IconWell
import com.talegloss.app.ui.components.ListRow
import com.talegloss.app.ui.theme.LocalCandy
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class DownloadsViewModel @Inject constructor(val downloads: Downloads) : ViewModel()

/** The row in Profile about books kept on this phone, with a sheet to see and remove them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsSetting(vm: DownloadsViewModel = hiltViewModel()) {
    val all by vm.downloads.all.collectAsStateWithLifecycle()
    val used by vm.downloads.used.collectAsStateWithLifecycle()
    val context = LocalContext.current
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    var open by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.downloads.measure() }
    val books = if (all.isEmpty()) stringResource(R.string.downloads_none) else pluralStringResource(R.plurals.downloads_books, all.size, all.size)
    ListRow(
        stringResource(R.string.downloads_title),
        sub = if (used > 0) stringResource(R.string.downloads_sub, books, size(used)) else books,
        onClick = { open = true },
        start = { IconWell(Icons.Outlined.DownloadForOffline) },
    )
    if (!open) return
    ModalBottomSheet(onDismissRequest = { open = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 20.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(stringResource(R.string.downloads_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.downloads_how), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val list = all.values.sortedBy { it.title }
            list.forEachIndexed { i, d ->
                val remove = stringResource(R.string.downloads_remove_book, d.title)
                ListRow(
                    d.title,
                    sub = when (d.status) {
                        Download.Status.Done -> size(d.bytes)
                        Download.Status.Failed -> d.error ?: stringResource(R.string.download_failed)
                        Download.Status.Waiting -> stringResource(R.string.download_waiting)
                        Download.Status.Running -> stringResource(R.string.download_running, d.done, d.total)
                    },
                    divider = i < list.lastIndex,
                    end = {
                        TextButton(onClick = { vm.downloads.remove(d.bookId) }, modifier = Modifier.semantics { contentDescription = remove }) {
                            Text(stringResource(R.string.downloads_remove), color = LocalCandy.current.accentText)
                        }
                    },
                )
            }
            if (used > 0) {
                TextButton(onClick = { vm.downloads.removeAll(); open = false }) {
                    Text(stringResource(R.string.downloads_remove_all, size(used)), color = LocalCandy.current.onWrongTint)
                }
            }
        }
    }
}
