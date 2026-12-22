package com.talegloss.app.ui.reader

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.talegloss.app.audio.Speaker
import com.talegloss.app.data.BooksRepository
import com.talegloss.app.data.LearningRepository
import com.talegloss.app.data.ReaderPrefs
import com.talegloss.app.data.ReaderSettings
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.BookDetailDto
import com.talegloss.app.data.api.ChapterDto
import com.talegloss.app.data.api.ParagraphDto
import com.talegloss.app.data.api.SentenceDto
import com.talegloss.app.data.api.StudyVocabDto
import com.talegloss.app.data.api.VocabInDto
import com.talegloss.app.data.api.WordExplanationDto
import com.talegloss.app.ui.ReaderRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the bottom panel is showing. */
sealed interface Panel {
    val sentence: SentenceDto
    val paragraph: ParagraphDto

    /** A tapped word, explained in its sentence. */
    data class Word(
        override val sentence: SentenceDto,
        override val paragraph: ParagraphDto,
        val word: String,
        val loading: Boolean = true,
        val gloss: com.talegloss.app.data.api.WordGlossDto? = null,
        val expression: com.talegloss.app.data.api.ExpressionGlossDto? = null,
        val explanation: WordExplanationDto? = null,
        val error: String? = null,
    ) : Panel

    /** A sentence or a whole paragraph, translated. */
    data class Translation(
        override val sentence: SentenceDto,
        override val paragraph: ParagraphDto,
        val wholeParagraph: Boolean,
        val loading: Boolean = true,
        val translation: String = "",
        val note: String = "",
        val error: String? = null,
    ) : Panel
}

data class ReaderState(
    val book: BookDetailDto? = null,
    val chapter: ChapterDto? = null,
    val loading: Boolean = true,
    val error: String? = null,
    val panel: Panel? = null,
    val selectedSentence: String? = null,
    val selectedWord: Pair<String, IntRange>? = null, // sentence id + range within the paragraph text
    val savedWords: Set<String> = emptySet(),
    val bookmarked: Set<String> = emptySet(),
    val message: String? = null,
    val initialParagraph: Int = 0,
)

/** What the reader can ask for. The view model does it; tests can fake it. */
interface ReaderActions {
    fun onVisible(paragraphIndex: Int)
    /** The last line of the chapter is on screen. */
    fun onChapterEnd() = Unit
    fun itemId(chapterIndex: Int): String
    fun playFrom(sentenceId: String?)
    fun togglePlay()
    fun skipSentence(delta: Int)
    fun setSpeed(speed: Float)
    fun tapWord(paragraph: ParagraphDto, sentence: SentenceDto, word: String, range: IntRange)
    fun translateSentence(paragraph: ParagraphDto, sentence: SentenceDto)
    fun translateParagraph(paragraph: ParagraphDto, sentence: SentenceDto)
    fun closePanel()
    fun speak(text: String, slow: Boolean = false)
    fun saveWord()
    fun explainCurrent()
    fun bookmark(sentence: SentenceDto)
    fun dismissMessage()
    fun updatePrefs(f: (ReaderPrefs) -> ReaderPrefs)
    fun imageUrl(key: String): String?
    fun next()
    fun previous()
    fun saveStudyWord(word: StudyVocabDto) = Unit
    fun retry() = Unit
}

@HiltViewModel
class ReaderViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val books: BooksRepository,
    private val learning: LearningRepository,
    private val speaker: Speaker,
    private val settings: ReaderSettings,
    private val player: com.talegloss.app.audio.Player,
) : ViewModel(), ReaderActions {
    val playerState = player.state
    private var autoplayNext = false
    private val route = savedState.toRoute<ReaderRoute>()
    private val _state = MutableStateFlow(ReaderState())
    val state: StateFlow<ReaderState> = _state
    val prefs: StateFlow<ReaderPrefs> = settings.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, ReaderPrefs())
    private var progressJob: Job? = null
    private var panelJob: Job? = null
    private var chapterJob: Job? = null
    private var lastRequestedChapter: Int = -1
    /** The last chapter has been read to its end; scrolling back up in it doesn't undo that. */
    private var finished = false
    private var visibleParagraph = 0

    init {
        // When a chapter's narration ends, continue with the next chapter.
        viewModelScope.launch {
            player.state.collect { ps ->
                val ch = _state.value.chapter ?: return@collect
                if (ps.ended && ps.itemId == itemId(ch.index) && ch.hasNext && !_state.value.loading) {
                    autoplayNext = true
                    next()
                }
            }
        }
        loadInitial()
    }

    private fun loadInitial() {
        chapterJob?.cancel()
        chapterJob = viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                val book = books.book(route.bookId)
                _state.update { it.copy(book = book, bookmarked = book.bookmarks.map { m -> m.sentenceId }.toSet()) }
                val start = if (route.chapter >= 0) route.chapter else book.progress?.chapterIndex ?: 0
                autoplayNext = route.listen
                loadSavedWords(book.language)
                loadChapter(start, resumeSentence = book.progress?.takeIf { it.chapterIndex == start }?.sentenceId)
            } catch (e: UserFacingException) {
                _state.update { it.copy(error = e.message, loading = false) }
            }
        }
    }

    /** The learner's own words get a dotted line in the text. Reading works without them. */
    private fun loadSavedWords(language: String) = viewModelScope.launch {
        runCatching { learning.vocabulary(language) }.onSuccess { words ->
            val forms = words.flatMap { savedForms(it.term) + it.lemma.lowercase() }.filter { it.isNotBlank() }
            _state.update { it.copy(savedWords = it.savedWords + forms) }
        }
    }

    override fun retry() {
        if (_state.value.book == null) loadInitial()
        else loadChapter(if (lastRequestedChapter >= 0) lastRequestedChapter else (_state.value.chapter?.index ?: 0))
    }

    private val language get() = _state.value.book?.language ?: "es-MX"

    fun loadChapter(index: Int, resumeSentence: String? = null): Job {
        lastRequestedChapter = index
        finished = resumeSentence != null && (_state.value.book?.progress?.percent ?: 0f) >= 0.98f
        chapterJob?.cancel()
        panelJob?.cancel()
        return viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null, panel = null, selectedSentence = null, selectedWord = null) }
            try {
                val ch = books.chapter(route.bookId, index)
                val para = resumeSentence?.let { sid -> ch.content.paragraphs.indexOfFirst { p -> p.sentences.any { it.id == sid } } }
                _state.update { it.copy(chapter = ch, initialParagraph = (para ?: 0).coerceAtLeast(0)) }
                onVisible(para ?: 0)
                if (autoplayNext) {
                    autoplayNext = false
                    // Opened with Listen: start where the learner left off. After a chapter ends: from the top.
                    if (ch.audio.available) playFrom(resumeSentence)
                }
            } catch (e: UserFacingException) {
                _state.update { it.copy(error = e.message) }
            } finally {
                _state.update { it.copy(loading = false) }
            }
        }.also { chapterJob = it }
    }

    override fun next() { _state.value.chapter?.let { if (it.hasNext) loadChapter(it.index + 1) } }
    override fun previous() { _state.value.chapter?.let { if (it.index > 0) loadChapter(it.index - 1) } }

    /** Saves the reading position a moment after scrolling stops. */
    override fun onVisible(paragraphIndex: Int) {
        val ch = _state.value.chapter ?: return
        val book = _state.value.book ?: return
        visibleParagraph = paragraphIndex
        val para = ch.content.paragraphs.getOrNull(paragraphIndex) ?: return
        val sid = para.sentences.firstOrNull()?.id ?: ""
        val total = book.chapterCount.coerceAtLeast(1)
        val inChapter = paragraphIndex.toFloat() / ch.content.paragraphs.size.coerceAtLeast(1)
        save(ch.index, sid, if (finished) 1f else ((ch.index + inChapter) / total).coerceIn(0f, 1f))
    }

    override fun onChapterEnd() {
        val ch = _state.value.chapter ?: return
        if (ch.hasNext || finished) return
        finished = true
        save(ch.index, ch.content.paragraphs.lastOrNull { it.sentences.isNotEmpty() }?.sentences?.first()?.id ?: "", 1f)
    }

    private fun save(chapter: Int, sentenceId: String, percent: Float) {
        progressJob?.cancel()
        progressJob = viewModelScope.launch {
            delay(1500)
            books.saveProgress(route.bookId, chapter, sentenceId, percent)
        }
    }

    // ---------- narration ----------

    override fun itemId(chapterIndex: Int) = "${route.bookId}/$chapterIndex"

    /** Plays this chapter's narration from a sentence (or the start). */
    override fun playFrom(sentenceId: String?) {
        val ch = _state.value.chapter ?: return
        val audio = ch.audio.takeIf { it.available } ?: return
        val url = books.absolute(audio.url) ?: return
        val start = sentenceId?.let { com.talegloss.app.audio.Narration.startMs(audio.segments, it) } ?: 0L
        player.play(itemId(ch.index), url, _state.value.book?.title ?: "", ch.title, start)
    }

    override fun togglePlay() {
        val ps = player.state.value
        val ch = _state.value.chapter ?: return
        when {
            ps.itemId == itemId(ch.index) && ps.playing -> player.pause()
            ps.itemId == itemId(ch.index) && !ps.ended -> player.resume()
            // The first press starts at the text on screen, not at the top of the chapter.
            else -> playFrom(ch.content.paragraphs.drop(visibleParagraph).firstNotNullOfOrNull { it.sentences.firstOrNull() }?.id.takeIf { !ps.ended })
        }
    }

    override fun skipSentence(delta: Int) {
        val ch = _state.value.chapter ?: return
        com.talegloss.app.audio.Narration.neighbourMs(ch.audio.segments, player.state.value.positionMs, delta)?.let(player::seekTo)
    }

    fun replaySentence() = skipSentence(-1)

    override fun setSpeed(speed: Float) { player.setSpeed(speed) }

    override fun tapWord(paragraph: ParagraphDto, sentence: SentenceDto, word: String, range: IntRange) {
        panelJob?.cancel()
        if (player.state.value.playing) player.pause() // look up words without losing the place
        // AI-written books carry a gloss for every word: show it instantly, offline, at no cost.
        val gloss = sentence.words.firstOrNull { it.text.equals(word, ignoreCase = true) }
        val expression = matchExpression(sentence, word)
        _state.update {
            it.copy(
                selectedSentence = sentence.id,
                selectedWord = sentence.id to range,
                panel = Panel.Word(sentence, paragraph, word, loading = gloss == null, gloss = gloss, expression = expression),
            )
        }
        if (gloss != null) return
        explainWord(paragraph, sentence, word)
    }

    /** Full contextual explanation from the tutor (used directly for imported books, on request for glossed ones). */
    override fun explainCurrent() {
        val p = _state.value.panel as? Panel.Word ?: return
        updateWordPanel { it.copy(loading = true) }
        explainWord(p.paragraph, p.sentence, p.word)
    }

    private fun explainWord(paragraph: ParagraphDto, sentence: SentenceDto, word: String) {
        panelJob?.cancel()
        panelJob = viewModelScope.launch {
            val context = paragraph.sentences.joinToString(" ") { it.text }
            try {
                val r = learning.explain(word, sentence.text, context.take(3000), language)
                updateWordPanel { it.copy(loading = false, explanation = r.result) }
            } catch (e: UserFacingException) {
                updateWordPanel { it.copy(loading = false, error = e.message) }
            }
        }
    }

    private fun updateWordPanel(f: (Panel.Word) -> Panel.Word) =
        _state.update { s -> (s.panel as? Panel.Word)?.let { s.copy(panel = f(it)) } ?: s }

    override fun translateSentence(paragraph: ParagraphDto, sentence: SentenceDto) { translate(paragraph, sentence, whole = false) }
    override fun translateParagraph(paragraph: ParagraphDto, sentence: SentenceDto) { translate(paragraph, sentence, whole = true) }

    private fun translate(paragraph: ParagraphDto, sentence: SentenceDto, whole: Boolean) {
        panelJob?.cancel()
        val precomputed = if (whole) paragraph.sentences.joinToString(" ") { it.translation }.trim() else sentence.translation
        _state.update {
            it.copy(
                selectedSentence = if (whole) null else sentence.id,
                selectedWord = null,
                panel = Panel.Translation(sentence, paragraph, whole, loading = precomputed.isBlank(), translation = precomputed),
            )
        }
        if (precomputed.isNotBlank() && (whole && paragraph.sentences.all { it.translation.isNotBlank() } || !whole)) return
        panelJob = viewModelScope.launch {
            val text = if (whole) paragraph.sentences.joinToString(" ") { it.text } else sentence.text
            val context = if (whole) "" else paragraph.sentences.joinToString(" ") { it.text }
            try {
                val r = books.quickTranslate(text, context.take(3000), language)
                _state.update { s ->
                    (s.panel as? Panel.Translation)?.let { s.copy(panel = it.copy(loading = false, translation = r.translation, note = r.note)) } ?: s
                }
            } catch (e: UserFacingException) {
                _state.update { s -> (s.panel as? Panel.Translation)?.let { s.copy(panel = it.copy(loading = false, error = e.message)) } ?: s }
            }
        }
    }

    override fun closePanel() {
        panelJob?.cancel()
        _state.update { it.copy(panel = null, selectedSentence = null, selectedWord = null) }
    }

    override fun speak(text: String, slow: Boolean) { speaker.speak(text, language, slow) }

    override fun saveWord() {
        val p = _state.value.panel as? Panel.Word ?: return
        val e = p.explanation
        val key = p.word.lowercase()
        // Optimistic: show it saved at once, undo if the server says no.
        _state.update { it.copy(savedWords = it.savedWords + key) }
        viewModelScope.launch {
            try {
                learning.saveVocabulary(
                    VocabInDto(
                        language = language,
                        term = p.word,
                        lemma = e?.lemma ?: p.gloss?.lemma ?: "",
                        partOfSpeech = e?.partOfSpeech ?: p.gloss?.pos ?: "",
                        meaning = e?.meaningInContext ?: p.gloss?.meaning ?: "",
                        notes = e?.grammar ?: "",
                        contextSentence = p.sentence.text,
                        contextTranslation = e?.sentenceTranslation ?: p.sentence.translation,
                        sourceType = "book",
                        sourceRef = route.bookId,
                    ),
                )
            } catch (ex: UserFacingException) {
                _state.update { it.copy(savedWords = it.savedWords - key, message = "Couldn't save “${p.word}”. ${ex.message}") }
            }
        }
    }

    override fun saveStudyWord(word: StudyVocabDto) {
        val forms = savedForms(word.term)
        _state.update { it.copy(savedWords = it.savedWords + forms) }
        viewModelScope.launch {
            try {
                learning.saveVocabulary(
                    VocabInDto(
                        language = language,
                        term = word.term,
                        meaning = word.meaning,
                        notes = word.note,
                        contextSentence = word.context,
                        contextTranslation = word.contextTranslation,
                        sourceType = "book",
                        sourceRef = route.bookId,
                    ),
                )
            } catch (ex: UserFacingException) {
                _state.update { it.copy(savedWords = it.savedWords - forms.toSet(), message = "Couldn't save “${word.term}”. ${ex.message}") }
            }
        }
    }

    override fun bookmark(sentence: SentenceDto) {
        val ch = _state.value.chapter ?: return
        _state.update { it.copy(bookmarked = it.bookmarked + sentence.id) }
        viewModelScope.launch {
            try {
                books.addBookmark(route.bookId, ch.index, sentence.id, sentence.text)
            } catch (e: UserFacingException) {
                _state.update { it.copy(bookmarked = it.bookmarked - sentence.id, message = "Couldn't add the bookmark. ${e.message}") }
            }
        }
    }

    override fun dismissMessage() { _state.update { it.copy(message = null) } }

    override fun updatePrefs(f: (ReaderPrefs) -> ReaderPrefs) { viewModelScope.launch { settings.update(f) } }

    override fun imageUrl(key: String): String? = books.imageUrl(route.bookId, key)
}

internal fun matchExpression(sentence: SentenceDto, word: String): com.talegloss.app.data.api.ExpressionGlossDto? =
    sentence.expressions.firstOrNull { e ->
        e.text.split(' ').any { token -> token.trim { c -> !c.isLetterOrDigit() }.equals(word, ignoreCase = true) }
    }
