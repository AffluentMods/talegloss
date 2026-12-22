package com.talegloss.app.ui.reader

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talegloss.app.audio.Narration
import com.talegloss.app.audio.Playback
import com.talegloss.app.audio.Speaker
import com.talegloss.app.audio.itemIdOf
import com.talegloss.app.audio.percentAt
import com.talegloss.app.data.AppScope
import com.talegloss.app.data.BooksRepository
import com.talegloss.app.data.LearningRepository
import com.talegloss.app.data.Outbox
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
import dagger.Lazy
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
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
    /** Set while an earlier chapter is open: the chapter the reader's place is kept in. */
    val placeInChapter: Int? = null,
)

/** The meaning a word would be saved with. Without one there is nothing to learn from the card. */
internal val Panel.Word.meaning: String
    get() = (explanation?.meaningInContext?.takeIf { it.isNotBlank() } ?: gloss?.meaning).orEmpty().trim()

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
    fun seekTo(ms: Long) = Unit
    fun tapWord(paragraph: ParagraphDto, sentence: SentenceDto, word: String, range: IntRange)
    fun translateSentence(paragraph: ParagraphDto, sentence: SentenceDto)
    fun translateParagraph(paragraph: ParagraphDto, sentence: SentenceDto)
    fun closePanel()

    /** Asks again for what the open panel couldn't show. */
    fun retryPanel() = Unit
    fun speak(text: String, slow: Boolean = false)
    fun saveWord()
    fun unsaveWord() = Unit
    fun explainCurrent()

    /** Adds a bookmark at [sentence], or takes it away again. */
    fun bookmark(sentence: SentenceDto)
    fun dismissMessage()
    fun updatePrefs(f: (ReaderPrefs) -> ReaderPrefs)
    fun imageUrl(key: String): String?
    fun next()
    fun previous()
    fun saveStudyWord(word: StudyVocabDto) = Unit
    fun unsaveStudyWord(word: StudyVocabDto) = Unit
    fun retry() = Unit

    /** Returns to the kept place after looking back. */
    fun backToPlace() = Unit

    /** Makes this earlier spot the place. */
    fun readFromHere() = Unit
}

@HiltViewModel
class ReaderViewModel @Inject constructor(
    private val saved: SavedStateHandle,
    private val books: BooksRepository,
    private val learning: LearningRepository,
    private val outbox: Outbox,
    private val speaker: Lazy<Speaker>,
    private val settings: ReaderSettings,
    private val player: Playback,
    private val app: AppScope,
) : ViewModel(), ReaderActions {
    val playerState = player.state
    private var listenOnOpen = false

    // Read by name: decoding the whole route needs a running Android, which the unit tests don't have.
    private val bookId: String = checkNotNull(saved["bookId"])
    private val routeChapter: Int = saved["chapter"] ?: -1
    private val routeSentence: String = saved["sentence"] ?: ""
    private val routeListen: Boolean = saved["listen"] ?: false
    private val routeReread: Boolean = saved["reread"] ?: false

    private val _state = MutableStateFlow(ReaderState())
    val state: StateFlow<ReaderState> = _state

    val prefs: StateFlow<ReaderPrefs> = settings.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, ReaderPrefs())

    private var panelJob: Job? = null
    private var chapterJob: Job? = null
    private var lastRequestedChapter: Int = -1
    private var visibleParagraph = 0
    private var place = PlaceKeeper(null)
    private val meter = ReadingMeter { System.nanoTime() / 1_000_000 }

    /** Ids of the saved words shown in the text, so they can be taken off the list again. */
    private val savedIds = mutableMapOf<String, String>()
    private val bookmarkIds = mutableMapOf<String, String>()

    init {
        // The narration goes on into the next chapter by itself; the page follows if it was on the chapter being read.
        viewModelScope.launch {
            var heard: Int? = null
            player.state.collect { ps ->
                if (ps.book?.bookId != bookId) {
                    heard = null
                    return@collect
                }
                val shown = _state.value.chapter?.index
                if (ps.chapterIndex != heard) {
                    val following = heard != null && shown == heard && !_state.value.loading
                    heard = ps.chapterIndex
                    if (following && shown != ps.chapterIndex) loadChapter(ps.chapterIndex)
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
                val book = books.book(bookId)
                bookmarkIds.clear()
                book.bookmarks.forEach { bookmarkIds[it.sentenceId] = it.id }
                _state.update { it.copy(book = book, bookmarked = bookmarkIds.keys.toSet()) }
                loadSavedWords(book.language)
                val at = book.progress
                val open: Int? = saved[OPEN_CHAPTER]
                place = PlaceKeeper(at, reread = routeReread && open == null)
                when {
                    // Back after Android closed the app: the chapter that was open, where it was.
                    open != null -> loadChapter(open, saved[OPEN_SENTENCE], chosen = true)
                    routeReread -> loadChapter(routeChapter.coerceAtLeast(0))
                    routeSentence.isNotEmpty() -> loadChapter(routeChapter.coerceAtLeast(0), routeSentence, chosen = true)
                    routeChapter >= 0 && routeChapter != at?.chapterIndex -> {
                        listenOnOpen = routeListen
                        loadChapter(routeChapter, chosen = true)
                    }
                    else -> {
                        listenOnOpen = routeListen
                        // A finished book opens at the top of the chapter asked for, not after its last line.
                        loadChapter(at?.chapterIndex ?: 0, at?.sentenceId?.takeIf { !at.atEnd })
                    }
                }
            } catch (e: UserFacingException) {
                _state.update { it.copy(error = e.message, loading = false) }
            }
        }
    }

    /** The learner's own words get a dotted line in the text. Reading works without them. */
    private fun loadSavedWords(language: String) = viewModelScope.launch {
        runCatching { learning.vocabulary(language) }.onSuccess { words ->
            words.forEach { w -> (savedForms(w.term) + w.lemma.lowercase()).filter { it.isNotBlank() }.forEach { savedIds[it] = w.id } }
            _state.update { it.copy(savedWords = it.savedWords + savedIds.keys) }
        }
    }

    override fun retry() {
        if (_state.value.book == null) loadInitial()
        else loadChapter(if (lastRequestedChapter >= 0) lastRequestedChapter else (_state.value.chapter?.index ?: 0), lastRequestedSentence)
    }

    private val language get() = _state.value.book?.language ?: "es-MX"
    private var lastRequestedSentence: String? = null

    /** Opens a chapter, at [sentence] if given. [chosen] when it was picked rather than read up to. */
    fun loadChapter(index: Int, sentence: String? = null, chosen: Boolean = false): Job {
        lastRequestedChapter = index
        lastRequestedSentence = sentence
        chapterJob?.cancel()
        panelJob?.cancel()
        return viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null, panel = null, selectedSentence = null, selectedWord = null) }
            try {
                val ch = books.chapter(bookId, index)
                val para = sentence?.let { sid -> ch.content.paragraphs.indexOfFirst { p -> p.sentences.any { it.id == sid } } }?.coerceAtLeast(0) ?: 0
                place.open(index, para, chosen)
                visibleParagraph = para
                saved[OPEN_CHAPTER] = index
                _state.update {
                    it.copy(chapter = ch, initialParagraph = para, placeInChapter = place.kept?.chapterIndex.takeIf { place.lookingBack(index) })
                }
                onVisible(para)
                if (listenOnOpen) {
                    listenOnOpen = false
                    if (ch.audio.available) playFrom(sentence)
                }
                // The next chapter is fetched ahead, so turning the page works on a train too.
                if (ch.hasNext && !books.hasChapter(bookId, index + 1)) app.launch { runCatching { books.chapter(bookId, index + 1) } }
            } catch (e: UserFacingException) {
                _state.update { it.copy(error = e.message) }
            } finally {
                _state.update { it.copy(loading = false) }
            }
        }.also { chapterJob = it }
    }

    override fun next() { _state.value.chapter?.let { if (it.hasNext) loadChapter(it.index + 1) } }
    override fun previous() { _state.value.chapter?.let { if (it.index > 0) loadChapter(it.index - 1, chosen = true) } }

    override fun backToPlace() { place.kept?.let { loadChapter(it.chapterIndex, it.sentenceId) } }

    override fun readFromHere() {
        val ch = _state.value.chapter ?: return
        val to = place.rereadFrom(ch.index, visibleParagraph, sentenceAt(ch, visibleParagraph), percent(ch, visibleParagraph))
        _state.update { it.copy(placeInChapter = null) }
        app.launch { books.saveProgress(bookId, to) }
    }

    private fun sentenceAt(ch: ChapterDto, paragraph: Int): String =
        ch.content.paragraphs.drop(paragraph).firstNotNullOfOrNull { it.sentences.firstOrNull() }?.id.orEmpty()

    private fun percent(ch: ChapterDto, paragraph: Int): Float =
        percentAt(ch.index, paragraph, ch.content.paragraphs.size, _state.value.book?.chapterCount ?: 1)

    /** Keeps the reading place, at once and on the phone, whenever another paragraph reaches the top. */
    override fun onVisible(paragraphIndex: Int) {
        val ch = _state.value.chapter ?: return
        // Words heard are counted by the player, so following along doesn't count them twice.
        if (paragraphIndex > visibleParagraph && !hearing(ch)) meter.passed(ch.index, visibleParagraph, paragraphIndex, ch.content.paragraphs)
        visibleParagraph = paragraphIndex
        saved[OPEN_SENTENCE] = sentenceAt(ch, paragraphIndex)
        keep(ch, paragraphIndex, percent(ch, paragraphIndex))
        if (meter.waiting() >= REPORT_WORDS) reportWords()
    }

    override fun onChapterEnd() {
        val ch = _state.value.chapter ?: return
        if (!hearing(ch)) meter.passed(ch.index, visibleParagraph, ch.content.paragraphs.size, ch.content.paragraphs)
        reportWords()
        if (!ch.hasNext) keep(ch, (ch.content.paragraphs.size - 1).coerceAtLeast(0), 1f)
    }

    private fun hearing(ch: ChapterDto) = player.state.value.let { it.playing && it.itemId == itemId(ch.index) }

    private fun keep(ch: ChapterDto, paragraph: Int, percent: Float) {
        val sentence = sentenceAt(ch, paragraph).ifEmpty { ch.content.paragraphs.lastOrNull { it.sentences.isNotEmpty() }?.sentences?.first()?.id.orEmpty() }
        val to = place.at(ch.index, paragraph, sentence, percent) ?: return
        if (_state.value.placeInChapter != null) _state.update { it.copy(placeInChapter = null) }
        // Outlives this screen, so leaving right after the last scroll loses nothing.
        app.launch { books.saveProgress(bookId, to) }
    }

    private fun reportWords() {
        val n = meter.take()
        if (n > 0) app.launch { outbox.activity(n, 0) }
    }

    override fun onCleared() = reportWords()

    // ---------- narration ----------

    override fun itemId(chapterIndex: Int) = itemIdOf(bookId, chapterIndex)

    /** Plays this chapter's narration from a sentence (or the start). */
    override fun playFrom(sentenceId: String?) {
        val book = _state.value.book ?: return
        val ch = _state.value.chapter ?: return
        val audio = ch.audio.takeIf { it.available } ?: return
        player.play(book, ch, sentenceId?.let { Narration.startMs(audio.segments, it) } ?: 0L)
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
        if (player.state.value.itemId != itemId(ch.index)) return
        Narration.neighbourMs(ch.audio.segments, player.state.value.positionMs, delta)?.let(player::seekTo)
    }

    override fun seekTo(ms: Long) {
        val book = _state.value.book ?: return
        val ch = _state.value.chapter ?: return
        if (player.state.value.itemId == itemId(ch.index)) player.seekTo(ms) else if (ch.audio.available) player.play(book, ch, ms)
    }

    override fun setSpeed(speed: Float) { player.setSpeed(speed) }

    // ---------- looking up ----------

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
        updateWordPanel { it.copy(loading = true, error = null) }
        explainWord(p.paragraph, p.sentence, p.word)
    }

    override fun retryPanel() {
        when (val p = _state.value.panel) {
            is Panel.Word -> explainCurrent()
            is Panel.Translation -> translate(p.paragraph, p.sentence, p.wholeParagraph)
            null -> Unit
        }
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

    override fun speak(text: String, slow: Boolean) { speaker.get().speak(text, language, slow) }

    // ---------- words ----------

    override fun saveWord() {
        val p = _state.value.panel as? Panel.Word ?: return
        if (p.meaning.isEmpty()) return // a card without a meaning teaches nothing
        val e = p.explanation
        save(
            listOf(p.word.lowercase()),
            VocabInDto(
                language = language,
                term = p.word,
                lemma = e?.lemma ?: p.gloss?.lemma ?: "",
                partOfSpeech = e?.partOfSpeech ?: p.gloss?.pos ?: "",
                meaning = p.meaning,
                notes = e?.grammar ?: "",
                contextSentence = p.sentence.text,
                contextTranslation = e?.sentenceTranslation?.takeIf { it.isNotBlank() } ?: p.sentence.translation,
                sourceType = "book",
                sourceRef = bookId,
            ),
        )
    }

    override fun saveStudyWord(word: StudyVocabDto) = save(
        savedForms(word.term),
        VocabInDto(
            language = language,
            term = word.term,
            meaning = word.meaning,
            notes = word.note,
            contextSentence = word.context,
            contextTranslation = word.contextTranslation,
            sourceType = "book",
            sourceRef = bookId,
        ),
    )

    private fun save(forms: List<String>, word: VocabInDto) {
        // Optimistic: show it saved at once, undo if the server says no.
        _state.update { it.copy(savedWords = it.savedWords + forms) }
        viewModelScope.launch {
            try {
                val out = learning.saveVocabulary(word)
                (forms + savedForms(out.term)).forEach { savedIds[it] = out.id }
            } catch (ex: UserFacingException) {
                _state.update { it.copy(savedWords = it.savedWords - forms.toSet(), message = "Couldn't save “${word.term}”. ${ex.message}") }
            }
        }
    }

    override fun unsaveWord() {
        val p = _state.value.panel as? Panel.Word ?: return
        unsave(p.word, listOfNotNull(p.word.lowercase(), p.explanation?.lemma?.lowercase(), p.gloss?.lemma?.lowercase()))
    }

    override fun unsaveStudyWord(word: StudyVocabDto) = unsave(word.term, savedForms(word.term))

    private fun unsave(shown: String, forms: List<String>) {
        val id = forms.firstNotNullOfOrNull { savedIds[it] } ?: return
        val gone = savedIds.filterValues { it == id }.keys.toSet() + forms.first()
        _state.update { it.copy(savedWords = it.savedWords - gone) }
        viewModelScope.launch {
            try {
                learning.deleteVocabulary(id)
                savedIds.values.removeAll { it == id }
            } catch (ex: UserFacingException) {
                _state.update { it.copy(savedWords = it.savedWords + gone, message = "Couldn't remove “$shown”. ${ex.message}") }
            }
        }
    }

    // ---------- bookmarks ----------

    override fun bookmark(sentence: SentenceDto) {
        val ch = _state.value.chapter ?: return
        val removing = sentence.id in _state.value.bookmarked
        fun show(on: Boolean) = _state.update { it.copy(bookmarked = if (on) it.bookmarked + sentence.id else it.bookmarked - sentence.id) }
        show(!removing)
        viewModelScope.launch {
            try {
                if (removing) {
                    // Without an id yet, the bookmark is still on its way; look it up.
                    val id = bookmarkIds[sentence.id] ?: books.book(bookId).bookmarks.firstOrNull { it.sentenceId == sentence.id }?.id
                    if (id != null) books.deleteBookmark(bookId, id)
                    bookmarkIds -= sentence.id
                } else {
                    bookmarkIds[sentence.id] = books.addBookmark(bookId, ch.index, sentence.id, sentence.text).id
                }
            } catch (e: UserFacingException) {
                show(removing)
                _state.update { it.copy(message = "Couldn't ${if (removing) "remove" else "add"} the bookmark. ${e.message}") }
            }
        }
    }

    override fun dismissMessage() { _state.update { it.copy(message = null) } }

    override fun updatePrefs(f: (ReaderPrefs) -> ReaderPrefs) { viewModelScope.launch { settings.update(f) } }

    override fun imageUrl(key: String): String? = books.imageUrl(bookId, key)

    private companion object {
        const val OPEN_CHAPTER = "open_chapter"
        const val OPEN_SENTENCE = "open_sentence"
        const val REPORT_WORDS = 150
    }
}

internal fun matchExpression(sentence: SentenceDto, word: String): com.talegloss.app.data.api.ExpressionGlossDto? =
    sentence.expressions.firstOrNull { e ->
        e.text.split(' ').any { token -> token.trim { c -> !c.isLetterOrDigit() }.equals(word, ignoreCase = true) }
    }
