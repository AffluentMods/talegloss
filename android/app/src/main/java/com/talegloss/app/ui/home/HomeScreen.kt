package com.talegloss.app.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.talegloss.app.R
import com.talegloss.app.data.AccountRepository
import com.talegloss.app.data.BooksRepository
import com.talegloss.app.data.LearningRepository
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.BookDto
import com.talegloss.app.data.api.LearningProgressDto
import com.talegloss.app.data.api.MeDto
import com.talegloss.app.ui.components.SectionLabel
import com.talegloss.app.ui.learn.ProgressCard
import com.talegloss.app.ui.library.BookCover
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HomeState(
    val me: MeDto? = null,
    val progress: LearningProgressDto? = null,
    val reading: List<BookDto> = emptyList(),
    val error: String? = null,
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val account: AccountRepository,
    private val books: BooksRepository,
    private val learning: LearningRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(HomeState())
    val state: StateFlow<HomeState> = _state

    fun refresh() = viewModelScope.launch {
        try {
            val me = account.me()
            _state.update { it.copy(me = me, error = null) }
            val all = runCatching { books.books() }.getOrDefault(emptyList())
            val reading = all.filter { it.status == "ready" && it.progress != null && it.progress.percent < 0.98f }.take(3)
            val progress = runCatching { learning.progress() }.getOrNull()
            _state.update { it.copy(reading = reading, progress = progress) }
        } catch (e: UserFacingException) {
            _state.update { it.copy(error = e.message) }
        }
    }

    fun coverUrl(b: BookDto): String? = if (b.hasCover) books.fileUrl(b.id, "cover.webp") else null
}

@Composable
fun HomeScreen(
    onTranslate: () -> Unit,
    onOpenBook: (String, Int) -> Unit = { _, _ -> },
    onReview: () -> Unit = {},
    onLibrary: () -> Unit = {},
    modifier: Modifier = Modifier,
    vm: HomeViewModel = hiltViewModel(),
) {
    val s by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.refresh() }
    val me = s.me
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.displaySmall)
        Text(stringResource(R.string.tagline), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        if (me != null) {
            val current = me.languages.firstOrNull { it.language == me.currentLanguage }
            Text(
                stringResource(R.string.home_greeting, me.displayName) + (current?.let { " · ${it.language} ${it.cefrLevel}" } ?: ""),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        s.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        s.progress?.let { ProgressCard(it, onReview) }

        SectionLabel("Continue reading")
        if (s.reading.isEmpty()) {
            ElevatedCard(onClick = onLibrary, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("Start a book", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Have TaleGloss write a story at your level, or pick a free classic.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        s.reading.forEach { b ->
            ElevatedCard(onClick = { onOpenBook(b.id, b.progress?.chapterIndex ?: 0) }, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    BookCover(b.title, b.author, vm.coverUrl(b), Modifier.width(56.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(b.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            "Chapter ${(b.progress?.chapterIndex ?: 0) + 1} of ${b.chapterCount}" + if (b.hasAudio) " · 🎧" else "",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        LinearProgressIndicator(progress = { b.progress?.percent ?: 0f }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }

        SectionLabel("Quick translate")
        ElevatedCard(onClick = onTranslate, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text(stringResource(R.string.home_translate_title), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.home_translate_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
