package com.talegloss.app.ui.library

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talegloss.app.data.api.BookDto
import com.talegloss.app.data.api.CatalogItemDto

private val IMPORT_TYPES = arrayOf("application/epub+zip", "application/pdf", "text/plain")

@Composable
fun LibraryScreen(onOpenBook: (String) -> Unit, onCreate: () -> Unit, vm: LibraryViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val snackbar = remember { SnackbarHostState() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(vm::import)
    }

    LaunchedEffect(Unit) { vm.refresh() }
    LaunchedEffect(tab) { if (tab == 1 && s.catalogSize < 0) vm.search() }
    LaunchedEffect(s.message) { s.message?.let { snackbar.showSnackbar(it); vm.dismissMessage() } }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            if (tab == 0) {
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SmallFloatingActionButton(onClick = { picker.launch(IMPORT_TYPES) }) {
                        if (s.importing) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        else Icon(Icons.Filled.FileUpload, contentDescription = "Import a book")
                    }
                    ExtendedFloatingActionButton(
                        onClick = onCreate,
                        icon = { Icon(Icons.Filled.AutoAwesome, null) },
                        text = { Text("Write a story") },
                    )
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Text("Library", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 8.dp))
            PrimaryTabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("My books") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Discover") })
            }
            s.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }
            when (tab) {
                0 -> MyBooks(s, vm, onOpenBook)
                else -> Discover(s, vm)
            }
        }
    }
}

@Composable
private fun MyBooks(s: LibraryState, vm: LibraryViewModel, onOpenBook: (String) -> Unit) {
    if (s.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (!s.loading && s.books.isEmpty()) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("No books yet", style = MaterialTheme.typography.titleLarge)
            Text(
                "Have TaleGloss write a story at your level, import an EPUB, PDF or text file, or find a free classic under Discover.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 108.dp),
        contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 96.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        items(s.books, key = { it.id }) { book -> BookTile(book, vm.coverUrl(book)) { onOpenBook(book.id) } }
    }
}

@Composable
private fun BookTile(book: BookDto, coverUrl: String?, onClick: () -> Unit) {
    Column(Modifier.clickable(enabled = book.status == "ready", onClick = onClick), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box {
            BookCover(book.title, book.author, coverUrl)
            if (book.status == "processing" || book.generation.active) {
                CircularProgressIndicator(Modifier.align(Alignment.Center).size(28.dp), strokeWidth = 3.dp)
            }
        }
        book.progress?.let { p ->
            LinearProgressIndicator(progress = { p.percent.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
        }
        Text(book.title, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val meta = book.generation.describe()?.takeIf { book.generation.active || book.generation.stage == "stopped" } ?: when (book.status) {
            "processing" -> "Preparing…"
            "failed" -> book.statusMessage.ifBlank { "Import failed" }
            else -> listOf(book.level, book.language.substringBefore('-').uppercase()).filter { it.isNotBlank() }.joinToString(" · ")
        }
        Text(
            meta,
            style = MaterialTheme.typography.labelMedium,
            color = if (book.status == "failed") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Discover(s: LibraryState, vm: LibraryViewModel) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = s.language == "es-MX", onClick = { vm.setLanguage("es-MX") }, label = { Text("Español") })
            FilterChip(selected = s.language == "de-DE", onClick = { vm.setLanguage("de-DE") }, label = { Text("Deutsch") })
        }
        OutlinedTextField(
            value = s.query,
            onValueChange = vm::setQuery,
            placeholder = { Text("Title, author or subject") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )
        if (s.searching) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
        if (s.catalogSize == 0) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("The free-books catalog hasn't been downloaded yet.", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "TaleGloss uses Project Gutenberg's public-domain catalog. Spanish and German titles are kept on your server.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FilledTonalButton(onClick = vm::refreshCatalog, enabled = !s.searching) { Text("Download catalog") }
            }
            return
        }
        if (s.catalogSize > 0) {
            Text(
                "${s.catalogTotal} books · public domain in the USA, from Project Gutenberg",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
        }
        LazyColumn(contentPadding = PaddingValues(bottom = 32.dp)) {
            items(s.catalog, key = { it.id }) { item -> CatalogRow(item, adding = item.id in s.adding) { vm.add(item) } }
            if (s.catalogSize > 0) {
                item {
                    TextButton(onClick = vm::refreshCatalog, modifier = Modifier.padding(16.dp)) { Text("Update catalog") }
                }
            }
        }
    }
}

@Composable
private fun CatalogRow(item: CatalogItemDto, adding: Boolean, onAdd: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(item.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(item.authors, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        when {
            item.inLibrary -> Icon(Icons.Filled.Check, contentDescription = "In your library", tint = MaterialTheme.colorScheme.secondary)
            adding -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            else -> TextButton(onClick = onAdd) { Text("Add") }
        }
    }
}
