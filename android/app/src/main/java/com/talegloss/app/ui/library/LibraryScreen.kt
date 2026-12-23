package com.talegloss.app.ui.library

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.ui.semantics.Role
import com.talegloss.app.ui.components.OfflineNote
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talegloss.app.R
import com.talegloss.app.data.api.BookDto
import com.talegloss.app.data.api.CatalogItemDto
import com.talegloss.app.ui.components.Button
import com.talegloss.app.ui.components.CEFR
import com.talegloss.app.ui.components.ChunkyProgress
import com.talegloss.app.ui.components.EmptyState
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.FilledTonalButton
import com.talegloss.app.ui.components.ListRow
import com.talegloss.app.ui.components.ScreenHeader
import com.talegloss.app.ui.components.Segments
import com.talegloss.app.ui.components.Skeleton
import com.talegloss.app.ui.components.rememberFieldText
import com.talegloss.app.ui.components.upToScale
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.LocalLanguage
import com.talegloss.app.ui.theme.TaleType

private val IMPORT_TYPES = arrayOf("application/epub+zip", "application/pdf", "text/plain")

internal enum class ShelfKind { Writing, Reading, YourLevel, Easier, Harder, Own, Finished }

/** The learner's books on shelves, in the order they are worth looking at. */
internal fun arrangeShelves(books: List<BookDto>, level: String?): List<Pair<ShelfKind, List<BookDto>>> {
    val mine = CEFR.indexOf(level).coerceAtLeast(0)
    fun step(b: BookDto) = CEFR.indexOf(b.level.take(2))
    val by = books.groupBy { b ->
        val p = b.progress
        when {
            b.status != "ready" || b.generation.active -> ShelfKind.Writing
            p != null && p.atEnd -> ShelfKind.Finished
            p != null -> ShelfKind.Reading
            step(b) < 0 -> ShelfKind.Own
            step(b) == mine -> ShelfKind.YourLevel
            step(b) < mine -> ShelfKind.Easier
            else -> ShelfKind.Harder
        }
    }
    return ShelfKind.entries.mapNotNull { k ->
        val shelf = by[k] ?: return@mapNotNull null
        k to when (k) {
            ShelfKind.Reading -> shelf.sortedByDescending { it.progress?.updatedAt.orEmpty() }
            ShelfKind.Harder -> shelf.sortedBy(::step)
            ShelfKind.Easier -> shelf.sortedByDescending(::step)
            else -> shelf
        }
    }
}

/** Catalogues file people surname first; "Quiroga, Horacio, 1878-1937" reads as Horacio Quiroga. */
internal fun readableAuthor(filed: String): String = filed.split(';').joinToString(", ") { one ->
    val parts = one.split(',').map { it.trim() }.filter { it.isNotEmpty() && !it.any(Char::isDigit) }
    when (parts.size) {
        0 -> one.trim()
        1 -> parts[0]
        else -> (parts.drop(1) + parts[0]).joinToString(" ")
    }.replace(Regex("\\s*\\([^)]*\\)"), "").trim()
}

@Composable
fun LibraryScreen(
    onOpenBook: (String) -> Unit,
    onRead: (String, Int) -> Unit,
    onCreate: () -> Unit,
    vm: LibraryViewModel = hiltViewModel(),
) {
    val s by vm.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        vm.setVisible(true)
        onPauseOrDispose { vm.setVisible(false) }
    }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val snackbar = remember { SnackbarHostState() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::import) }
    val mine = s.books.filter { it.language == s.language }

    LaunchedEffect(Unit) { vm.refresh() }
    LaunchedEffect(tab, s.language) {
        vm.dismissError()
        if (tab == 1 && s.catalogSize < 0) vm.search()
    }
    LaunchedEffect(s.message) { s.message?.let { snackbar.showSnackbar(it); vm.dismissMessage() } }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            ScreenHeader(stringResource(R.string.tab_library), trailing = {
                TextButton(onClick = { picker.launch(IMPORT_TYPES) }, enabled = !s.importing) {
                    val candy = LocalCandy.current
                    if (s.importing) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Outlined.FileUpload, contentDescription = null, tint = candy.accentText, modifier = Modifier.size(20.dp))
                    Text(stringResource(R.string.library_import), color = candy.accentText, modifier = Modifier.padding(start = 6.dp))
                }
            })
            Segments(
                listOf(stringResource(R.string.library_tab_yours), stringResource(R.string.library_tab_classics)),
                tab,
                { tab = it },
                Modifier.padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 14.dp),
            )
            if (s.offline) OfflineNote(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 10.dp))
            ErrorNote(s.error, Modifier.padding(start = 20.dp, end = 20.dp, bottom = 10.dp))
            // Each view retries its own list.
            val failed = if (tab == 0) s.booksError.takeIf { mine.isNotEmpty() && !s.offline } else s.catalogError.takeIf { s.catalog.isNotEmpty() }
            ErrorNote(failed, Modifier.padding(start = 20.dp, end = 20.dp, bottom = 10.dp), onRetry = { if (tab == 0) vm.refresh() else vm.retryCatalog() })
            when (tab) {
                0 -> MyBooks(s, mine, vm, onOpenBook, onRead, onCreate)
                else -> Discover(s, vm)
            }
        }
        if (tab == 0 && mine.isNotEmpty()) {
            Surface(
                onClick = onCreate,
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shadowElevation = 6.dp,
                modifier = Modifier.align(Alignment.BottomEnd).padding(14.dp),
            ) {
                Row(Modifier.heightIn(min = 54.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(20.dp))
                    Text(stringResource(R.string.library_write_story), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 10.dp))
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MyBooks(
    s: LibraryState,
    books: List<BookDto>,
    vm: LibraryViewModel,
    onOpenBook: (String) -> Unit,
    onRead: (String, Int) -> Unit,
    onCreate: () -> Unit,
) {
    if (books.isEmpty()) {
        if (s.loading) {
            Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                repeat(3) { Skeleton(Modifier.weight(1f).aspectRatio(2f / 3f)) }
            }
        } else if (s.booksError != null) {
            // Not loaded is not the same as none.
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
                EmptyState(
                    stringResource(R.string.library_load_failed),
                    stringResource(R.string.library_load_failed_body),
                    action = stringResource(R.string.common_try_again),
                    onAction = { vm.refresh() },
                    art = "mascot_sad",
                )
                ErrorNote(s.booksError)
            }
        } else {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
                EmptyState(
                    stringResource(R.string.library_empty_title, LocalLanguage.current.englishName),
                    stringResource(R.string.library_empty_body),
                    action = stringResource(R.string.library_write_story),
                    onAction = onCreate,
                    art = "mascot_read",
                )
            }
        }
        return
    }
    val shelves = remember(books, s.level) { arrangeShelves(books, s.level) }
    PullToRefreshBox(isRefreshing = s.refreshing, onRefresh = { vm.refresh(pulled = true) }, modifier = Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            // 100dp gives three covers across on a 384dp phone; 104dp fell back to two oversized ones.
            columns = GridCells.Adaptive(minSize = 100.dp),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 92.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            val now = shelves.firstOrNull { it.first == ShelfKind.Reading }?.second?.first()
            if (now != null) {
                item(key = "now", span = { GridItemSpan(maxLineSpan) }) {
                    ReadingNow(now, vm.coverUrl(now), { onOpenBook(now.id) }) { onRead(now.id, now.progress?.chapterIndex ?: 0) }
                }
            }
            shelves.forEach { (kind, shelf) ->
                val shown = shelf.filter { it.id != now?.id }
                if (shown.isEmpty()) return@forEach
                item(key = kind.name, span = { GridItemSpan(maxLineSpan) }) {
                    // Only one shelf, and it needs no name.
                    if (shelves.size > 1 || kind != ShelfKind.Own) {
                        Text(stringResource(kind.title()), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 8.dp).semantics { heading() })
                    }
                }
                items(shown, key = { it.id }) { b -> BookTile(b, kind, s.level, vm.coverUrl(b)) { onOpenBook(b.id) } }
            }
        }
    }
}

private fun ShelfKind.title(): Int = when (this) {
    ShelfKind.Writing -> R.string.shelf_writing
    ShelfKind.Reading -> R.string.shelf_reading
    ShelfKind.YourLevel -> R.string.shelf_your_level
    ShelfKind.Easier -> R.string.shelf_easier
    ShelfKind.Harder -> R.string.shelf_harder
    ShelfKind.Own -> R.string.shelf_own
    ShelfKind.Finished -> R.string.shelf_finished
}

@Composable
private fun ReadingNow(book: BookDto, coverUrl: String?, onOpen: () -> Unit, onRead: () -> Unit) {
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button, onClick = onOpen),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BookCover(book.title, book.author, coverUrl, Modifier.width(116.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.library_reading_now), style = MaterialTheme.typography.labelMedium, color = LocalCandy.current.accentText)
            Text(book.title, style = TaleType.bookTitle.copy(localeList = LocalLanguage.current.locale).upToScale(1.4f), maxLines = 3, overflow = TextOverflow.Ellipsis)
            val chapter = stringResource(R.string.library_chapter_at, (book.progress?.chapterIndex ?: 0) + 1, book.chapterCount)
            Text(
                listOfNotNull(book.level.takeIf { it.isNotBlank() }, chapter, stringResource(R.string.library_narrated_short).takeIf { book.hasAudio }).joinToString(", "),
                style = MaterialTheme.typography.bodySmall,
                color = soft,
            )
            ChunkyProgress(book.progress?.percent ?: 0f, Modifier.padding(vertical = 6.dp))
            Button(onClick = onRead) { Text(stringResource(R.string.home_keep_reading)) }
        }
    }
}

@Composable
private fun BookTile(book: BookDto, kind: ShelfKind, level: String?, coverUrl: String?, onClick: () -> Unit) {
    val busy = book.status == "processing" || book.generation.active
    val failed = book.status == "failed"
    val steps = CEFR.indexOf(book.level.take(2)) - CEFR.indexOf(level).coerceAtLeast(0)
    val under = when {
        busy || book.generation.halted -> generationStatus(book.generation) ?: stringResource(R.string.library_preparing)
        failed -> book.statusMessage.ifBlank { stringResource(R.string.library_import_failed) }
        kind == ShelfKind.Harder -> stringResource(if (steps <= 1) R.string.shelf_one_up else if (steps == 2) R.string.shelf_two_up else R.string.shelf_later)
        kind == ShelfKind.Reading -> stringResource(R.string.library_percent_read, ((book.progress?.percent ?: 0f) * 100).toInt())
        kind == ShelfKind.Own -> readableAuthor(book.author)
        book.chapterCount > 0 -> pluralStringResource(R.plurals.home_chapters, book.chapterCount, book.chapterCount)
        else -> ""
    }
    Column(Modifier.clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button, onClick = onClick)) {
        Box {
            BookCover(book.title, book.author, coverUrl)
            if (busy) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.background.copy(alpha = 0.92f), modifier = Modifier.align(Alignment.Center).size(44.dp)) {
                    Box(contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp) }
                }
            }
        }
        // The cover already says the title; a level or, without one, the title goes under it.
        Text(
            book.level.ifBlank { book.title },
            style = MaterialTheme.typography.labelMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp),
        )
        if (under.isNotBlank()) {
            Text(
                under,
                style = MaterialTheme.typography.bodySmall,
                color = if (failed) LocalCandy.current.onWrongTint else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun Discover(s: LibraryState, vm: LibraryViewModel) {
    val language = LocalLanguage.current.englishName
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 28.dp)) {
        item(key = "search") {
            val (query, setQuery) = rememberFieldText(s.query, vm::setQuery)
            OutlinedTextField(
                value = query,
                onValueChange = setQuery,
                placeholder = { Text(stringResource(R.string.library_search), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                singleLine = true,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (s.searching) item(key = "busy") { LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 10.dp)) }
        if (s.catalogSize < 0 && s.catalogError != null && !s.searching) {
            item(key = "failed") {
                EmptyState(
                    stringResource(R.string.library_classics_failed),
                    s.catalogError,
                    action = stringResource(R.string.common_try_again),
                    onAction = { vm.search() },
                    art = "mascot_sad",
                )
            }
        }
        if (s.catalogSize == 0) {
            item(key = "none") {
                EmptyState(
                    stringResource(R.string.library_catalog_title),
                    stringResource(R.string.library_catalog_body),
                    action = stringResource(R.string.library_catalog_download),
                    onAction = vm::refreshCatalog,
                )
            }
        } else if (s.catalogSize > 0) {
            item(key = "count") {
                Text(
                    if (s.query.isBlank()) pluralStringResource(R.plurals.library_gutenberg_count, s.catalogTotal, s.catalogTotal, language.substringBefore(" ("))
                    else pluralStringResource(R.plurals.library_catalog_matches, s.catalogTotal, s.catalogTotal),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                )
            }
            items(s.catalog, key = { it.id }) { item -> CatalogRow(item, adding = item.id in s.adding) { vm.add(item) } }
            if (s.hasMore) {
                item(key = "more") {
                    // Reaching the end of the list fetches the next page; the button is there when that failed.
                    LaunchedEffect(s.catalog.size) { if (s.catalogError == null) vm.loadMore() }
                    Column(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(stringResource(R.string.library_shown, s.catalog.size, s.catalogTotal), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (s.loadingMore) CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
                        else TextButton(onClick = vm::loadMore) { Text(stringResource(R.string.library_more_classics), color = LocalCandy.current.accentText) }
                    }
                }
            }
            item(key = "update") {
                TextButton(onClick = vm::refreshCatalog, modifier = Modifier.padding(top = 8.dp)) { Text(stringResource(R.string.library_catalog_update), color = LocalCandy.current.accentText) }
            }
        }
    }
}

@Composable
private fun CatalogRow(item: CatalogItemDto, adding: Boolean, onAdd: () -> Unit) {
    val candy = LocalCandy.current
    ListRow(
        item.title,
        sub = readableAuthor(item.authors),
        titleStyle = TaleType.study.copy(localeList = LocalLanguage.current.locale),
        end = {
            when {
                item.inLibrary -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Check, contentDescription = null, tint = candy.accentText, modifier = Modifier.size(20.dp))
                    Text(stringResource(R.string.library_in_library), style = MaterialTheme.typography.labelLarge, color = candy.accentText, modifier = Modifier.padding(start = 5.dp))
                }
                adding -> CircularProgressIndicator(Modifier.padding(horizontal = 20.dp).size(22.dp), strokeWidth = 2.dp)
                else -> FilledTonalButton(onClick = onAdd) { Text(stringResource(R.string.library_add)) }
            }
        },
    )
}
