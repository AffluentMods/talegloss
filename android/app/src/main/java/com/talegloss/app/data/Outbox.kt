package com.talegloss.app.data

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.talegloss.app.data.api.ActivityInDto
import com.talegloss.app.data.api.ApiJson
import com.talegloss.app.data.api.CompleteInDto
import com.talegloss.app.data.api.CompleteOutDto
import com.talegloss.app.data.api.ProgressInDto
import com.talegloss.app.data.api.RatingInDto
import dagger.Binds
import dagger.Module
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** Asks Android to send what is left once there is a connection, even if the app has been closed. */
interface OutboxSchedule {
    fun sendLater()
}

@Serializable
internal data class WaitingRating(val key: String, val cardId: String, val body: RatingInDto)

@Serializable
internal data class WaitingLesson(val key: String, val lessonId: String, val body: CompleteInDto)

/** What is waiting to be sent, exactly as it is kept on the phone. */
@Serializable
internal data class Waiting(
    val progress: Map<String, ProgressInDto> = emptyMap(),
    val wordsRead: Int = 0,
    val secondsListened: Int = 0,
    val ratings: List<WaitingRating> = emptyList(),
    val lessons: List<WaitingLesson> = emptyList(),
) {
    val hasActivity: Boolean get() = wordsRead > 0 || secondsListened > 0
    val count: Int get() = progress.size + ratings.size + lessons.size + if (hasActivity) 1 else 0
}

/**
 * The place to send when [old] is still waiting and [new] arrives. Looking back never replaces a
 * place further on, unless the reader chose to read from there.
 */
internal fun laterPlace(old: ProgressInDto?, new: ProgressInDto): ProgressInDto = when {
    old == null || new.reread -> new
    new.percent >= old.percent -> new.copy(reread = old.reread)
    else -> old
}

/**
 * Finished work on its way to the server. Everything handed to it is kept on the phone until the
 * server has confirmed it, so closing a screen, losing the connection or the app being closed
 * loses nothing.
 */
@Singleton
class Outbox internal constructor(
    private val account: AccountRepository,
    private val store: OfflineStore,
    private val schedule: OutboxSchedule,
    private val scope: CoroutineScope,
) {
    @Inject constructor(account: AccountRepository, store: OfflineStore, schedule: OutboxSchedule) :
        this(account, store, schedule, CoroutineScope(SupervisorJob() + Dispatchers.IO))

    private val _pending = MutableStateFlow(0)

    /** How many things are still waiting to be sent. */
    val pending: StateFlow<Int> = _pending

    private val fileLock = Mutex()
    private val sending = Mutex()
    private val answers = ConcurrentHashMap<String, CompletableDeferred<CompleteOutDto?>>()
    private var memory: Waiting? = null
    @Volatile private var settle: Job? = null

    init {
        account.onNewOwner { reload() }
        scope.launch { fileLock.withLock { _pending.value = read().count } }
    }

    // A full disk leaves the memory copy, which is still sent while the app is open.
    private fun read(): Waiting = memory ?: (store.queue.readSaved(Waiting.serializer()) ?: Waiting()).also { memory = it }

    private suspend fun change(edit: (Waiting) -> Waiting) = withContext(NonCancellable + Dispatchers.IO) {
        fileLock.withLock {
            val before = read()
            val after = edit(before)
            if (after != before) {
                memory = after
                runCatching { store.queue.writeSafely(ApiJson.encodeToString(Waiting.serializer(), after)) }
            }
            _pending.value = after.count
        }
    }

    private suspend fun reload() = fileLock.withLock {
        memory = null
        _pending.value = read().count
    }

    private suspend fun waiting(): Waiting = withContext(Dispatchers.IO) { fileLock.withLock { read() } }

    /** The place of a book that the server hasn't confirmed yet. */
    suspend fun unsentProgress(bookId: String): ProgressInDto? = waiting().progress[bookId]

    private fun send() {
        // Scheduled first: if the app is closed in the middle, Android still finishes the job.
        runCatching { schedule.sendLater() }
        scope.launch { flush() }
    }

    /** The latest reading place of a book. A newer one replaces an unsent older one. */
    suspend fun progress(bookId: String, body: ProgressInDto) {
        var first = false
        change {
            first = bookId !in it.progress
            it.copy(progress = it.progress + (bookId to laterPlace(it.progress[bookId], body)))
        }
        if (first) runCatching { schedule.sendLater() }
        // Kept at once, but sent when the scrolling settles, not for every paragraph.
        settle?.cancel()
        settle = scope.launch {
            delay(SETTLE_MS)
            scope.launch { flush() }
        }
    }

    suspend fun activity(wordsRead: Int, secondsListened: Int) {
        if (wordsRead <= 0 && secondsListened <= 0) return
        change { it.copy(wordsRead = it.wordsRead + wordsRead.coerceAtLeast(0), secondsListened = it.secondsListened + secondsListened.coerceAtLeast(0)) }
        send()
    }

    /** A rating with the same client id is only ever kept once. */
    suspend fun rating(cardId: String, body: RatingInDto) {
        val id = clientId(body)
        change { w ->
            if (id != null && w.ratings.any { it.cardId == cardId && clientId(it.body) == id }) w
            else w.copy(ratings = w.ratings + WaitingRating(UUID.randomUUID().toString(), cardId, body))
        }
        send()
    }

    /** Drops an answer that hasn't been sent. False when it isn't here, or is on its way right now. */
    suspend fun withdrawRating(clientId: String): Boolean {
        if (!sending.tryLock()) return false
        try {
            var found = false
            change { w ->
                val left = w.ratings.filterNot { clientId(it.body) == clientId }
                found = left.size < w.ratings.size
                w.copy(ratings = left)
            }
            return found
        } finally {
            sending.unlock()
        }
    }

    /** The server's answer, or null when it couldn't be reached and will be told later. */
    suspend fun lesson(lessonId: String, body: CompleteInDto): CompleteOutDto? {
        val entry = WaitingLesson(UUID.randomUUID().toString(), lessonId, body)
        val answer = CompletableDeferred<CompleteOutDto?>()
        answers[entry.key] = answer
        change { it.copy(lessons = it.lessons + entry) }
        send()
        return try {
            answer.await()
        } finally {
            answers.remove(entry.key)
        }
    }

    /** Sends what is waiting, oldest first. True when nothing is left to try again. */
    suspend fun flush(): Boolean = sending.withLock {
        try {
            if (!account.signedIn()) return@withLock true // kept, and sent after signing in again
            // Whose account this is has to be known first: another person's work is dropped, never sent as theirs.
            if (account.profile.value == null && runCatching { account.me() }.isFailure) return@withLock false
            while (true) {
                val w = waiting()
                if (w.count == 0) return@withLock true
                if (!sendOnce(w)) return@withLock false
            }
            @Suppress("UNREACHABLE_CODE")
            true
        } finally {
            // Whoever is still waiting for an answer is told it will come later.
            val left = waiting().lessons.map { it.key }.toSet()
            answers.filterKeys { it in left }.values.forEach { it.complete(null) }
        }
    }

    /** One pass over [w]. False as soon as the server can't be reached. */
    private suspend fun sendOnce(w: Waiting): Boolean {
        for (r in w.ratings) {
            if (!deliver { account.request { rate(r.cardId, r.body) } }) return false
            change { it.copy(ratings = it.ratings.filterNot { x -> x.key == r.key }) }
        }
        for (l in w.lessons) {
            var out: CompleteOutDto? = null
            if (!deliver { out = account.request { completeLesson(l.lessonId, l.body) } }) return false
            change { it.copy(lessons = it.lessons.filterNot { x -> x.key == l.key }) }
            answers[l.key]?.complete(out)
        }
        for ((book, place) in w.progress) {
            if (!deliver { account.request { saveProgress(book, place) } }) return false
            // A place written while this one was on its way stays in the queue.
            change { if (it.progress[book] == place) it.copy(progress = it.progress - book) else it }
        }
        if (w.hasActivity) {
            val body = ActivityInDto(w.wordsRead.coerceAtMost(MAX_WORDS), w.secondsListened.coerceAtMost(MAX_SECONDS))
            if (!deliver { account.request { recordActivity(body) } }) return false
            change { it.copy(wordsRead = it.wordsRead - body.wordsRead, secondsListened = it.secondsListened - body.secondsListened) }
        }
        return true
    }

    /** True when it is dealt with: accepted, or refused for good (a deleted book, a card that is gone). */
    private suspend fun deliver(call: suspend () -> Unit): Boolean = try {
        call()
        true
    } catch (e: UserFacingException) {
        e.refused
    }

    private fun clientId(body: RatingInDto): String? {
        val json: JsonObject = ApiJson.encodeToJsonElement(RatingInDto.serializer(), body).jsonObject
        return json["client_id"]?.toString()?.trim('"')?.takeIf { it.isNotBlank() && it != "null" }
    }

    private companion object {
        // The most the server takes in one report.
        const val MAX_WORDS = 100_000
        const val MAX_SECONDS = 86_400
        const val SETTLE_MS = 1_500L
    }
}

@Singleton
class WorkOutboxSchedule @Inject constructor(@ApplicationContext private val context: Context) : OutboxSchedule {
    override fun sendLater() {
        val work = OneTimeWorkRequestBuilder<OutboxWorker>()
            .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
            // The app sends right away itself; this only finds something when that didn't work.
            .setInitialDelay(20, TimeUnit.SECONDS)
            .setBackoffCriteria(BackoffPolicy.LINEAR, 5, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("outbox", ExistingWorkPolicy.KEEP, work)
    }
}

class OutboxWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Needs {
        fun outbox(): Outbox
    }

    override suspend fun doWork(): Result =
        if (EntryPointAccessors.fromApplication(applicationContext, Needs::class.java).outbox().flush()) Result.success() else Result.retry()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class OutboxModule {
    @Binds
    abstract fun schedule(impl: WorkOutboxSchedule): OutboxSchedule
}
