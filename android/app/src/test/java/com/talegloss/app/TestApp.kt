package com.talegloss.app

import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.talegloss.app.audio.NowPlaying
import com.talegloss.app.audio.Playback
import com.talegloss.app.audio.PlayerState
import com.talegloss.app.audio.Sleep
import com.talegloss.app.audio.itemIdOf
import com.talegloss.app.data.AccountRepository
import com.talegloss.app.data.AppScope
import com.talegloss.app.data.BooksRepository
import com.talegloss.app.data.LearningRepository
import com.talegloss.app.data.OfflineStore
import com.talegloss.app.data.Outbox
import com.talegloss.app.data.OutboxSchedule
import com.talegloss.app.data.api.BookDetailDto
import com.talegloss.app.data.api.ChapterDto
import com.talegloss.app.data.api.ClientCertMaterial
import com.talegloss.app.data.api.ClientCertProvider
import com.talegloss.app.data.session.SessionStore
import com.talegloss.app.offline.DownloadSchedule
import com.talegloss.app.offline.Downloads
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest

class MemoryPreferences : DataStore<Preferences> {
    private val mutex = Mutex()
    private val state = MutableStateFlow(emptyPreferences())
    override val data: Flow<Preferences> = state
    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        mutex.withLock { transform(state.value).also { state.value = it } }
}

class FakePlayback : Playback {
    override val state = MutableStateFlow(PlayerState())
    override fun play(book: BookDetailDto, chapter: ChapterDto, startMs: Long) {
        state.value = PlayerState(
            itemId = itemIdOf(book.id, chapter.index),
            playing = true,
            positionMs = startMs,
            book = NowPlaying(book.id, book.title, book.language, null, book.chapters),
            chapterIndex = chapter.index,
        )
    }

    override fun playChapter(index: Int) { state.value = state.value.copy(chapterIndex = index, itemId = itemIdOf(state.value.book!!.bookId, index)) }
    override fun pause() { state.value = state.value.copy(playing = false) }
    override fun resume() { state.value = state.value.copy(playing = true) }
    override fun seekTo(ms: Long) { state.value = state.value.copy(positionMs = ms) }
    override fun setSpeed(speed: Float) = Unit
    override fun setSleep(sleep: Sleep) = Unit
    override fun stop() { state.value = PlayerState() }
}

/** One thing the app asked the server. */
data class Asked(val method: String, val path: String, val body: String)

/** The app's own data layer against a pretend server and a temporary folder instead of a phone. */
@OptIn(ExperimentalCoroutinesApi::class)
class TestApp : AutoCloseable {
    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val folder: File = Files.createTempDirectory("talegloss-test").toFile()
    val asked = CopyOnWriteArrayList<Asked>()

    /** True: nothing answers at the server's address, as without a network. */
    var down = false
        set(value) {
            if (value == field) return
            field = value
            if (value) server.close() else server = pretend(port)
        }
    private val answers = java.util.concurrent.ConcurrentHashMap<String, (Asked) -> MockResponse>()

    private fun pretend(port: Int) = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val query = request.url.encodedQuery?.let { "?$it" }.orEmpty()
                val a = Asked(request.method, request.url.encodedPath + query, request.body?.utf8().orEmpty())
                asked += a
                val answer = answers["${a.method} ${a.path}"] ?: answers["${a.method} ${request.url.encodedPath}"]
                return answer?.invoke(a) ?: json("""{"detail":"Not found"}""", 404)
            }
        }
        start(port)
    }

    private var server = pretend(0)
    private val port = server.port

    init { Dispatchers.setMain(main) }

    val session = SessionStore(MemoryPreferences(), scope)
    val store = OfflineStore(folder)
    var scheduled = 0
    private val schedule = object : OutboxSchedule { override fun sendLater() { scheduled++ } }
    val account = AccountRepository(session, object : ClientCertProvider { override fun load(alias: String): ClientCertMaterial = error("no certificate") }, store)
    val outbox = newOutbox()
    val context = ContextWrapper(null)
    val books = BooksRepository(context, account, store, outbox)
    val learning = LearningRepository(account, store)
    val app = AppScope(SupervisorJob() + Dispatchers.IO)
    val playback = FakePlayback()
    val downloads = Downloads(account, books, store, object : DownloadSchedule {
        override fun start(bookId: String) = Unit
        override fun cancel(bookId: String) = Unit
    }, app)

    init { on("GET /api/me") { me() } }

    init { runBlocking { session.setServer(server.url("/").toString()); session.setTokens("access", "refresh") } }

    /** As after the app was closed and opened again: nothing in memory, only the files. */
    fun newOutbox(scope: CoroutineScope = this.scope) = Outbox(account, store, schedule, scope)

    fun json(body: String, code: Int = 200): MockResponse =
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

    fun on(what: String, code: Int = 200, body: (Asked) -> String) { answers[what] = { json(body(it), code) } }
    fun onRaw(what: String, answer: (Asked) -> MockResponse) { answers[what] = answer }

    fun sent(what: String) = asked.filter { "${it.method} ${it.path.substringBefore('?')}" == what }

    override fun close() {
        app.coroutineContext.cancel()
        scope.cancel()
        server.close()
        Dispatchers.resetMain()
        main.close()
        runCatching { folder.deleteRecursively() } // a last write may still be under way
    }

    companion object {
        fun me(language: String = "es-MX", username: String = "sam") =
            """{"username":"$username","display_name":"Sam","native_language":"en","current_language":"$language","monthly_budget_usd":"5","languages":[]}"""

        fun book(id: String, title: String = "Book $id", language: String = "es-MX", progress: String = "null", extra: String = "") =
            """{"id":"$id","kind":"generated","title":"$title","language":"$language","status":"ready","chapter_count":3,"progress":$progress$extra}"""

        fun detail(id: String, progress: String = "null", extra: String = "") =
            book(id, progress = progress, extra = ""","chapters":[{"index":0,"title":"One","word_count":9},{"index":1,"title":"Two","word_count":9},{"index":2,"title":"Three","word_count":9}]$extra""")

        fun place(chapter: Int, sentence: String, percent: Double) = """{"chapter_index":$chapter,"sentence_id":"$sentence","percent":$percent}"""

        /** Ten paragraphs of one sentence each. */
        fun chapter(book: String, index: Int, last: Boolean = index == 2) = """{"book_id":"$book","index":$index,"title":"Chapter $index","has_next":${!last},"content":{"paragraphs":[${
            (0 until 10).joinToString(",") { """{"id":"c${index}p$it","sentences":[{"id":"c${index}p${it}s0","text":"El gato duerme.","translation":"The cat sleeps."}]}""" }
        }]}}"""
    }
}

suspend fun <T> StateFlow<T>.until(what: (T) -> Boolean): T = withTimeout(10_000) { first(what) }

suspend fun eventually(what: suspend () -> Boolean) = withTimeout(10_000) { while (!what()) delay(10) }
