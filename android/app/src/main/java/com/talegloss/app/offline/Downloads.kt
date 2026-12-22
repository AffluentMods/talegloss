package com.talegloss.app.offline

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.talegloss.app.data.AccountRepository
import com.talegloss.app.data.AppScope
import com.talegloss.app.data.BooksRepository
import com.talegloss.app.data.OfflineStore
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.BookDetailDto
import com.talegloss.app.data.api.ChapterDto
import com.talegloss.app.data.replace
import dagger.Binds
import dagger.Module
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import okhttp3.Request

/** A book kept on the phone, or on its way there. */
@Serializable
data class Download(
    val bookId: String,
    val title: String,
    val status: Status = Status.Waiting,
    val done: Int = 0,
    val total: Int = 0,
    val bytes: Long = 0,
    /** What it held when it was finished, to notice chapters or sound added since. */
    val chapters: Int = 0,
    val narrated: Int = 0,
    val error: String? = null,
) {
    enum class Status { Waiting, Running, Done, Failed }

    val busy: Boolean get() = status == Status.Waiting || status == Status.Running

    fun outdated(b: BookDetailDto): Boolean = status == Status.Done && (b.chapters.size > chapters || b.narration.ready > narrated)
}

/** Runs a download in the background, also with the app closed. */
interface DownloadSchedule {
    fun start(bookId: String)
    fun cancel(bookId: String)
}

/** The files a chapter needs besides its text: its pictures and its sound. */
internal fun filesOf(bookId: String, chapter: ChapterDto): List<String> {
    val pictures = chapter.content.paragraphs.map { it.imageKey.removePrefix("books/$bookId/") }
    val sound = chapter.audio.url.substringAfter("/api/books/$bookId/files/", "")
    return (pictures + sound).filter { it.isNotBlank() }.distinct()
}

/** Books kept on the phone: their text with meanings, their pictures and their narration. */
@Singleton
class Downloads @Inject constructor(
    private val account: AccountRepository,
    private val books: BooksRepository,
    private val store: OfflineStore,
    private val schedule: DownloadSchedule,
    private val app: AppScope,
) {
    private val type = MapSerializer(String.serializer(), Download.serializer())
    private val _all = MutableStateFlow<Map<String, Download>>(emptyMap())
    val all: StateFlow<Map<String, Download>> = _all

    private val _used = MutableStateFlow(0L)

    /** Everything kept for reading offline, in bytes, with the chapters saved while reading. */
    val used: StateFlow<Long> = _used

    init {
        app.launch {
            val saved = store.load(NAME, type).orEmpty()
            _all.updateAndGet { saved + it }
            measure()
        }
        val forget = suspend {
            _all.value.keys.forEach(schedule::cancel)
            _all.value = emptyMap()
            _used.value = 0
        }
        account.onSignOut(forget)
        account.onNewOwner(forget)
    }

    private fun set(id: String, edit: (Download?) -> Download?) {
        val next = _all.updateAndGet { m -> edit(m[id])?.let { m + (id to it) } ?: (m - id) }
        store.save(NAME, type, next)
    }

    fun start(book: BookDetailDto) {
        app.launch {
            set(book.id) { Download(book.id, book.title, total = book.chapters.size, bytes = it?.bytes ?: 0) }
            schedule.start(book.id)
        }
    }

    fun remove(bookId: String) {
        app.launch {
            schedule.cancel(bookId)
            set(bookId) { null }
            books.removeFiles(bookId)
            measure()
        }
    }

    /** Frees everything kept for reading offline. Books, places and words stay on the server. */
    fun removeAll() {
        app.launch {
            _all.value.keys.forEach(schedule::cancel)
            _all.value = emptyMap()
            store.save(NAME, type, emptyMap())
            store.chapters.deleteRecursively()
            store.media.deleteRecursively()
            measure()
        }
    }

    fun measure() {
        app.launch { _used.value = sizeOf(store.chapters) + sizeOf(store.media) }
    }

    /** Fetches what is missing. True when finished or given up on, false to try again later. */
    suspend fun run(bookId: String): Boolean = withContext(Dispatchers.IO) {
        if (bookId !in _all.value && store.load(NAME, type)?.containsKey(bookId) != true) return@withContext true
        try {
            val book = books.book(bookId)
            set(bookId) { (it ?: Download(bookId, book.title)).copy(title = book.title, status = Download.Status.Running, total = book.chapters.size, error = null) }
            if (book.hasCover) fetch(bookId, book.coverPath ?: "cover.webp", needed = false)
            val wanted = mutableSetOf<File?>()
            var narrated = 0
            book.chapters.forEachIndexed { i, info ->
                ensureActive()
                val chapter = books.chapter(bookId, info.index)
                if (chapter.audio.available) narrated++
                val sound = chapter.audio.url.substringAfter("/files/", "")
                filesOf(bookId, chapter).forEach { path ->
                    fetch(bookId, path, needed = path == sound)
                    wanted += store.media(bookId, path)
                }
                if (bookId !in _all.value) return@withContext true // removed meanwhile
                set(bookId) { it?.copy(done = i + 1) }
            }
            // Sound from an earlier narration is of no use any more.
            File(File(store.media, bookId), "audio").walkBottomUp().filter { it.isFile && it !in wanted }.forEach { it.delete() }
            set(bookId) {
                it?.copy(status = Download.Status.Done, bytes = sizeOf(File(store.chapters, bookId)) + sizeOf(File(store.media, bookId)), chapters = book.chapters.size, narrated = narrated)
            }
            measure()
            true
        } catch (e: UserFacingException) {
            set(bookId) { it?.copy(status = Download.Status.Failed, error = e.message) }
            !e.unanswered || e.cause == null
        }
    }

    private suspend fun fetch(bookId: String, path: String, needed: Boolean) {
        val file = store.media(bookId, path) ?: return
        if (file.isFile) return
        if (store.media.apply { mkdirs() }.usableSpace < SPARE_BYTES) throw UserFacingException("Not enough free space on this phone.")
        val handle = account.files() ?: throw UserFacingException("Sign in again to download.")
        val part = File(file.parentFile, "${file.name}.part")
        try {
            file.parentFile?.mkdirs()
            handle.http.newCall(Request.Builder().url("${handle.baseUrl}api/books/$bookId/files/$path").build()).execute().use { r ->
                if (!r.isSuccessful) {
                    // A missing picture doesn't stop a book; missing sound does.
                    if (!needed && r.code == 404) return
                    throw UserFacingException("The server couldn't send a file of this book (${r.code}).")
                }
                part.outputStream().use { out -> r.body.byteStream().copyTo(out) }
            }
            part.replace(file)
        } catch (e: IOException) {
            throw UserFacingException("The connection was lost. The download carries on when it is back.", e)
        } finally {
            part.delete()
        }
    }

    private fun sizeOf(dir: File): Long = dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }

    private companion object {
        const val NAME = "downloads"
        const val SPARE_BYTES = 100L * 1024 * 1024
    }
}

@Singleton
class WorkDownloadSchedule @Inject constructor(@ApplicationContext private val context: Context) : DownloadSchedule {
    override fun start(bookId: String) {
        val work = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(workDataOf(DownloadWorker.BOOK to bookId))
            .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
            .setBackoffCriteria(BackoffPolicy.LINEAR, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("download-$bookId", ExistingWorkPolicy.REPLACE, work)
    }

    override fun cancel(bookId: String) {
        WorkManager.getInstance(context).cancelUniqueWork("download-$bookId")
    }
}

class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Needs {
        fun downloads(): Downloads
    }

    override suspend fun doWork(): Result {
        val book = inputData.getString(BOOK) ?: return Result.success()
        val done = EntryPointAccessors.fromApplication(applicationContext, Needs::class.java).downloads().run(book)
        return if (done || runAttemptCount >= 10) Result.success() else Result.retry()
    }

    companion object {
        const val BOOK = "book"
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class DownloadsModule {
    @Binds
    abstract fun schedule(impl: WorkDownloadSchedule): DownloadSchedule
}
