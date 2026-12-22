package com.talegloss.app.ui.learn

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.talegloss.app.audio.LiveVoice
import com.talegloss.app.audio.Speaker
import com.talegloss.app.audio.Speech
import com.talegloss.app.audio.Speed
import com.talegloss.app.audio.TalkVoice
import com.talegloss.app.audio.VoiceFocus
import com.talegloss.app.data.AccountRepository
import com.talegloss.app.data.OfflineStore
import com.talegloss.app.data.Outbox
import com.talegloss.app.data.OutboxSchedule
import com.talegloss.app.data.api.ClientCertException
import com.talegloss.app.data.api.ClientCertMaterial
import com.talegloss.app.data.api.ClientCertProvider
import com.talegloss.app.data.session.SessionStore
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.rules.ExternalResource

class MemoryPreferences : DataStore<Preferences> {
    private val mutex = Mutex()
    private val state = MutableStateFlow(emptyPreferences())
    override val data: Flow<Preferences> = state
    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        mutex.withLock { transform(state.value).also { state.value = it } }
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
/** A main thread like the phone's, so view models run as they do there. */
class MainThread : ExternalResource() {
    private val thread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    override fun before() = Dispatchers.setMain(thread)
    override fun after() {
        Dispatchers.resetMain()
        thread.close()
    }
}

fun <T> onMain(block: suspend CoroutineScope.() -> T): T = runBlocking { withContext(Dispatchers.Main, block) }

/** Waits for something another thread is about to do. */
fun eventually(what: String = "It didn't happen", check: () -> Boolean) {
    val end = System.nanoTime() + 8_000_000_000
    while (!check()) {
        if (System.nanoTime() > end) throw AssertionError(what)
        Thread.sleep(10)
    }
}

/** A server that answers each "METHOD /path" as told, and 404 like an older one otherwise. */
class TestServer : ExternalResource() {
    private val server = MockWebServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val answers = ConcurrentHashMap<String, (RecordedRequest) -> MockResponse>()
    val asked = CopyOnWriteArrayList<Pair<String, String>>()
    lateinit var store: SessionStore
    lateinit var account: AccountRepository
    private val offline = OfflineStore(Files.createTempDirectory("talegloss-test").toFile())

    /** The outbox as the app has it; nothing is left for Android to send later. */
    fun outbox() = Outbox(account, offline, object : OutboxSchedule { override fun sendLater() = Unit })

    override fun before() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val full = "${request.method} ${request.target}"
                asked += full to (request.body?.utf8() ?: "")
                return (answers[full] ?: answers[full.substringBefore('?')])?.invoke(request) ?: json("""{"detail":"Not Found"}""", 404)
            }
        }
        server.start()
        store = SessionStore(MemoryPreferences(), scope)
        runBlocking {
            store.setServer(url())
            store.setTokens("access", "refresh")
        }
        account = AccountRepository(
            store,
            object : ClientCertProvider {
                override fun load(alias: String): ClientCertMaterial = throw ClientCertException("none")
            },
            offline,
        )
        on("GET /api/me", me("es-MX"))
    }

    override fun after() = server.close()

    fun url(): String = server.url("/").toString()

    fun on(request: String, body: String, code: Int = 200) = answer(request) { json(body, code) }

    fun answer(request: String, how: (RecordedRequest) -> MockResponse) {
        answers[request] = how
    }

    fun count(request: String) = bodies(request).size
    fun bodies(request: String) = asked.filter { it.first.substringBefore('?') == request }.map { it.second }

    companion object {
        fun json(body: String, code: Int = 200): MockResponse =
            MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

        fun me(language: String, more: String = "") =
            """{"username":"demo","display_name":"Demo","native_language":"en","current_language":"$language","monthly_budget_usd":"10",
               "languages":[{"language":"es-MX","cefr_level":"A2","active":true},{"language":"de-DE","cefr_level":"A1","active":true}]$more}"""
    }
}

class SilentSpeaker : Speaker(open = { error("no voice in tests") }, tell = {}) {
    val said = CopyOnWriteArrayList<String>()
    override fun speak(text: String, languageTag: String, slow: Boolean) {
        said += text
    }
    override fun stop() = Unit
}

class FakeFocus : VoiceFocus {
    var held = false
    var lost: () -> Unit = {}
    override fun take(onLost: () -> Unit) {
        held = true
        lost = onLost
    }
    override fun release() {
        held = false
    }
}

class FakeVoice : TalkVoice {
    override var listener: LiveVoice.Listener? = null
    override var speed = Speed.Normal
    override var patienceMs = 0L
    override var bargeInEnabled = false
    override var listenInEnglish = false
    override val partial = MutableStateFlow("")
    override val level = MutableStateFlow(0f)
    override val speaking = MutableStateFlow(false)
    override val canListen = true
    val said = CopyOnWriteArrayList<String>()
    @Volatile var listening = 0
    override fun say(speech: Speech) {
        said += speech.text
        speaking.value = true
    }
    override fun stopSpeaking() { speaking.value = false }
    override fun listen() { listening++ }
    override fun stopListening() = Unit
    override fun cancelListening() = Unit
    override fun release() = Unit

    /** The tutor's voice reached the end. */
    fun finish() {
        speaking.value = false
        listener?.onSpokenAll()
    }
}
