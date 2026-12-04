package com.talegloss.app.ui.library

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import com.talegloss.app.ui.components.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.talegloss.app.ui.components.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import com.talegloss.app.R
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talegloss.app.data.api.BookDto
import com.talegloss.app.data.api.CatalogItemDto
import com.talegloss.app.ui.components.EmptyState
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.Pill
import com.talegloss.app.ui.components.ProgressTrack
import com.talegloss.app.ui.components.ScreenHeader
import com.talegloss.app.ui.components.SectionHeader
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.LocalLanguage
import com.talegloss.app.ui.theme.TaleType

private val IMPORT_TYPES = arrayOf("application/epub+zip", "application/pdf", "text/plain")

@Composable
fun LibraryScreen(onOpenBook: (String) -> Unit, onCreate: () -> Unit, vm: LibraryViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        vm.setVisible(true)
        onPauseOrDispose { vm.setVisible(false) }
    }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val snackbar = remember { SnackbarHostState() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::import) }
    val look = LocalLanguage.current
    val mine = s.books.filter { it.language == s.language }

    LaunchedEffect(Unit) { vm.refresh() }
    LaunchedEffect(tab, s.language) { if (tab == 1 && s.catalogSize < 0) vm.search() }
    LaunchedEffect(s.message) { s.message?.let { snackbar.showSnackbar(it); vm.dismissMessage() } }

    Scaffold(
        containerColor = Color.Transparent,
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            ScreenHeader(
                stringResource(R.string.tab_library),
                subtitle = when {
                    tab == 1 -> stringResource(R.string.library_classics_subtitle, look.englishName)
                    mine.isEmpty() -> null
                    else -> pluralStringResource(R.plurals.library_books_subtitle, mine.size, mine.size, look.englishName)
                },
            )
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
                listOf(stringResource(R.string.library_tab_yours), stringResource(R.string.library_tab_classics)).forEachIndexed { i, label ->
                    SegmentedButton(
                        selected = tab == i,
                        onClick = { tab = i },
                        shape = SegmentedButtonDefaults.itemShape(i, 2),
                        icon = {},
                    ) { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
            ErrorNote(s.error, Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
            when (tab) {
                0 -> MyBooks(s, mine, vm, onOpenBook, onCreate, onImport = { picker.launch(IMPORT_TYPES) }, language = look.englishName)
                else -> Discover(s, vm, look.englishName)
            }
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun MyBooks(
    s: LibraryState,
    books: List<BookDto>,
    vm: LibraryViewModel,
    onOpenBook: (String) -> Unit,
    onCreate: () -> Unit,
    onImport: () -> Unit,
    language: String,
) {
    if (s.loading && books.isEmpty()) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            repeat(3) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    com.talegloss.app.ui.components.Skeleton(Modifier.fillMaxWidth().aspectRatio(2f / 3f))
                    com.talegloss.app.ui.components.SkeletonLines(2, lineHeight = 12)
                }
            }
        }
        return
    }
    if (!s.loading && books.isEmpty()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            EmptyState(
                stringResource(R.string.library_empty_title, language),
                stringResource(R.string.library_empty_body),
                art = "mascot_read",
            )
            ShelfActions(importing = s.importing, onCreate = onCreate, onImport = onImport)
        }
        return
    }
    val reading = books.filter { it.status == "ready" && it.progress != null && it.progress.percent < 0.98f }
    val rest = books - reading.toSet()
    androidx.compose.material3.pulltorefresh.PullToRefreshBox(
        isRefreshing = s.refreshing,
        onRefresh = { vm.refresh(pulled = true) },
        modifier = Modifier.fillMaxSize(),
    ) {
    LazyVerticalGrid(
        // 100dp gives three covers across on a 384dp phone; 104dp fell back to two oversized ones.
        columns = GridCells.Adaptive(minSize = 100.dp),
        contentPadding = PaddingValues(20.dp, 4.dp, 20.dp, 32.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) { ShelfActions(importing = s.importing, onCreate = onCreate, onImport = onImport) }
        if (reading.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) { SectionHeader(stringResource(R.string.library_reading_now), Modifier.padding(top = 0.dp)) }
            items(reading, key = { it.id }) { book -> BookTile(book, vm.coverUrl(book)) { onOpenBook(book.id) } }
            if (rest.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { SectionHeader(stringResource(R.string.library_everything_else)) }
        }
        items(rest, key = { it.id }) { book -> BookTile(book, vm.coverUrl(book)) { onOpenBook(book.id) } }
    }
    }
}

/** The two ways to add a book of your own, side by side at the top of the shelf. */
@Composable
private fun ShelfActions(importing: Boolean, onCreate: () -> Unit, onImport: () -> Unit) {
    // Equal heights even when a large font wraps one label onto two lines.
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        com.talegloss.app.ui.components.Button(
            onClick = onCreate,
            modifier = Modifier.weight(1f).fillMaxHeight(),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
        ) {
            Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(stringResource(R.string.library_write_story), modifier = Modifier.padding(start = 6.dp), textAlign = TextAlign.Center)
        }
        OutlinedButton(
            onClick = onImport,
            enabled = !importing,
            modifier = Modifier.weight(1f).fillMaxHeight(),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
        ) {
            if (importing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            else Icon(Icons.Outlined.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(stringResource(R.string.library_import_file), modifier = Modifier.padding(start = 6.dp), textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun BookTile(book: BookDto, coverUrl: String?, onClick: () -> Unit) {
    val busy = book.status == "processing" || book.generation.active
    Surface(onClick = onClick, color = Color.Transparent) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box {
                BookCover(book.title, book.author, coverUrl)
                if (busy) {
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f), modifier = Modifier.align(Alignment.Center).size(44.dp)) {
                        Box(contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp) }
                    }
                }
            }
            book.progress?.let { p -> ProgressTrack(p.percent, height = 3) }
            Text(book.title, style = TaleType.bookTitleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val writing = generationStatus(book.generation)?.takeIf { book.generation.active || book.generation.stage == "stopped" }
            val audio = stringResource(R.string.library_audio)
            val meta = writing ?: when (book.status) {
                "processing" -> stringResource(R.string.library_preparing)
                "failed" -> book.statusMessage.ifBlank { stringResource(R.string.library_import_failed) }
                else -> listOfNotNull(
                    book.level.takeIf { it.isNotBlank() },
                    book.author.takeIf { it.isNotBlank() && book.kind != "original" },
                    audio.takeIf { book.hasAudio },
                ).joinToString(" · ")
            }
            if (meta.isNotBlank()) {
                Text(
                    meta,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (book.status == "failed") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun Discover(s: LibraryState, vm: LibraryViewModel, language: String) {
    Column(Modifier.fillMaxSize()) {
        TextField(
            value = s.query,
            onValueChange = vm::setQuery,
            placeholder = { Text(stringResource(R.string.library_search_hint), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            singleLine = true,
            shape = CircleShape,
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        )
        if (s.searching) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp))
        if (s.catalogSize == 0) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
                EmptyState(
                    stringResource(R.string.library_catalog_title),
                    stringResource(R.string.library_catalog_body),
                    action = stringResource(R.string.library_catalog_download),
                    onAction = vm::refreshCatalog,
                )
            }
            return
        }
        if (s.catalogSize > 0) {
            Text(
                if (s.query.isBlank()) pluralStringResource(R.plurals.library_catalog_count, s.catalogTotal, s.catalogTotal, language)
                else pluralStringResource(R.plurals.library_catalog_matches, s.catalogTotal, s.catalogTotal),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            )
        }
        LazyColumn(contentPadding = PaddingValues(bottom = 32.dp)) {
            items(s.catalog, key = { it.id }) { item ->
                CatalogRow(item, adding = item.id in s.adding) { vm.add(item) }
                HorizontalDivider(Modifier.padding(start = 20.dp), color = MaterialTheme.colorScheme.outlineVariant)
            }
            if (s.catalogSize > 0) {
                item {
                    TextButton(onClick = vm::refreshCatalog, modifier = Modifier.padding(12.dp)) { Text(stringResource(R.string.library_catalog_update)) }
                }
            }
        }
    }
}

@Composable
private fun CatalogRow(item: CatalogItemDto, adding: Boolean, onAdd: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(item.title, style = TaleType.bookTitleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (item.authors.isNotBlank()) {
                Text(item.authors, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        when {
            item.inLibrary -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 12.dp)) {
                Icon(Icons.Filled.Check, contentDescription = null, tint = LocalCandy.current.accentText, modifier = Modifier.size(18.dp))
                Text(stringResource(R.string.library_in_library), style = MaterialTheme.typography.labelLarge, color = LocalCandy.current.accentText, modifier = Modifier.padding(start = 4.dp))
            }
            adding -> CircularProgressIndicator(Modifier.padding(horizontal = 20.dp).size(22.dp), strokeWidth = 2.dp)
            else -> FilledTonalButton(onClick = onAdd, modifier = Modifier.padding(start = 8.dp)) { Text(stringResource(R.string.library_add)) }
        }
    }
}
