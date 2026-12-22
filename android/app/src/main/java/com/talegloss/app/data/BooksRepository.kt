package com.talegloss.app.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.talegloss.app.data.api.BookDetailDto
import com.talegloss.app.data.api.BookDto
import com.talegloss.app.data.api.BookmarkDto
import com.talegloss.app.data.api.BookmarkInDto
import com.talegloss.app.data.api.CatalogPageDto
import com.talegloss.app.data.api.ChapterDto
import com.talegloss.app.data.api.ImportResponseDto
import com.talegloss.app.data.api.JobDto
import com.talegloss.app.data.api.LearningProgressDto
import com.talegloss.app.data.api.NarratorDto
import com.talegloss.app.data.api.ProgressDto
import com.talegloss.app.data.api.ProgressInDto
import com.talegloss.app.data.api.QuickRequestDto
import com.talegloss.app.data.api.QuickTranslationDto
import com.talegloss.app.data.api.WorkerStatusDto
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody

/** Where the reader is in a book, noted on the phone the moment it changes. */
@Serializable
internal data class Place(val at: ProgressInDto, val time: String)

/** The newer of what the server said and what this phone knows. */
internal fun Place.over(server: ProgressDto?): ProgressDto {
    val back = server != null && at.percent < server.percent && !at.reread
    if (back) return server
    return ProgressDto(at.chapterIndex, at.sentenceId, at.percent, at.mode, time, finished = server?.finished == true || at.percent >= 0.98f)
}

@Singleton
class BooksRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val account: AccountRepository,
    private val store: OfflineStore,
    private val outbox: Outbox,
) {
    /** Whether the server couldn't be reached last time, so what is on screen comes from the phone. */
    val offline: StateFlow<Boolean> = account.offline

    private val placesLock = Mutex()
    private val placesType = MapSerializer(String.serializer(), Place.serializer())

    /**
     * Asks the server and keeps the answer. When it can't be reached, or is slow while a saved copy
     * exists, the saved copy is used. A refusal (deleted, signed out) is passed on.
     */
    private suspend fun <T : Any> keep(name: String, type: KSerializer<T>, fresh: suspend () -> T): Pair<T, Boolean> =
        orSaved({ store.load(name, type) }, { store.save(name, type, it) }, fresh)

    private suspend fun <T : Any> orSaved(load: () -> T?, save: (T) -> Unit, fresh: suspend () -> T): Pair<T, Boolean> = withContext(Dispatchers.IO) {
        val saved = load()
        try {
            val answer = if (saved == null) fresh() else withTimeoutOrNull(if (offline.value) 1_500L else 6_000L) { fresh() }
            if (answer == null) saved!! to false
            else {
                save(answer)
                answer to true
            }
        } catch (e: UserFacingException) {
            if (saved == null || !e.unanswered) throw e
            saved to false
        }
    }

    private suspend fun places(): Map<String, Place> = placesLock.withLock { store.load(PLACES, placesType).orEmpty() }

    /** After a fresh answer the server knows best, except for places it hasn't been told yet. */
    private suspend fun settle(fresh: Boolean, ids: Collection<String>): Map<String, Place> {
        val all = places()
        if (!fresh || all.isEmpty()) return all
        val told = ids.filter { it in all && outbox.unsentProgress(it) == null }.toSet()
        if (told.isEmpty()) return all
        return placesLock.withLock {
            val left = store.load(PLACES, placesType).orEmpty().filterNot { (id, p) -> id in told && all[id] == p }
            store.save(PLACES, placesType, left)
            left
        }
    }

    suspend fun books(): List<BookDto> {
        val (list, fresh) = keep(BOOKS, ListSerializer(BookDto.serializer())) { account.request { books() } }
        return withContext(Dispatchers.IO) {
            val places = settle(fresh, list.map { it.id })
            list.map { b -> places[b.id]?.let { b.copy(progress = it.over(b.progress)) } ?: b }
        }
    }

    /** The list as it was last seen, for the widget and the reminder. */
    suspend fun savedBooks(): List<BookDto> = withContext(Dispatchers.IO) {
        val places = places()
        store.load(BOOKS, ListSerializer(BookDto.serializer())).orEmpty().map { b -> places[b.id]?.let { b.copy(progress = it.over(b.progress)) } ?: b }
    }

    suspend fun book(id: String): BookDetailDto {
        val (book, fresh) = keep("book-$id", BookDetailDto.serializer()) { account.request { book(id) } }
        return withContext(Dispatchers.IO) { settle(fresh, listOf(id))[id]?.let { book.copy(progress = it.over(book.progress)) } ?: book }
    }

    suspend fun excerpt(id: String): com.talegloss.app.data.api.ExcerptDto =
        keep("excerpt-$id", com.talegloss.app.data.api.ExcerptDto.serializer()) { account.request { excerpt(id) } }.first

    suspend fun delete(id: String) {
        account.request { deleteBook(id) }
        forget(id)
    }

    /** Removes a book's chapters, sound and pictures from the phone. The book itself stays on the server. */
    suspend fun removeFiles(id: String) = withContext(Dispatchers.IO) {
        File(store.chapters, id).deleteRecursively()
        File(store.media, id).deleteRecursively()
        Unit
    }

    private suspend fun forget(id: String) = withContext(Dispatchers.IO) {
        removeFiles(id)
        store.remove("book-$id")
        store.remove("excerpt-$id")
        val list = ListSerializer(BookDto.serializer())
        store.load(BOOKS, list)?.let { all -> store.save(BOOKS, list, all.filterNot { it.id == id }) }
        placesLock.withLock { store.save(PLACES, placesType, store.load(PLACES, placesType).orEmpty() - id) }
    }

    /** Chapters are kept on the phone after the first load, so books stay readable offline. */
    suspend fun chapter(bookId: String, index: Int): ChapterDto {
        val file = store.chapter(bookId, index)
        return orSaved(
            { file.readSaved(ChapterDto.serializer()) },
            { runCatching { file.writeSafely(com.talegloss.app.data.api.ApiJson.encodeToString(ChapterDto.serializer(), it)) } },
        ) { account.request { chapter(bookId, index) } }.first
    }

    fun hasChapter(bookId: String, index: Int): Boolean = store.chapter(bookId, index).isFile

    suspend fun importBook(uri: Uri, language: String?): ImportResponseDto = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        var name = "book.txt"
        var size: Long? = null
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getString(0)?.let { name = it }
                    if (!c.isNull(1)) size = c.getLong(1)
                }
            }
        }
        val open = { resolver.openInputStream(uri) }
        checkImport(size, open)
        val type = runCatching { resolver.getType(uri) }.getOrNull()?.toMediaTypeOrNull() ?: "application/octet-stream".toMediaType()
        val part = MultipartBody.Part.createFormData("file", name, StreamBody(type, open))
        val lang = language?.toRequestBody("text/plain".toMediaType())
        account.request { importBook(part, lang) }
    }

    suspend fun job(id: String): JobDto = account.request { job(id) }

    /** Notes the place on the phone at once and sends it when it can. */
    suspend fun saveProgress(bookId: String, place: ProgressInDto) {
        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
            placesLock.withLock {
                val all = store.load(PLACES, placesType).orEmpty()
                val at = laterPlace(all[bookId]?.at, place)
                store.save(PLACES, placesType, all + (bookId to Place(at, Instant.now().toString())))
            }
            outbox.progress(bookId, place)
        }
    }

    suspend fun addBookmark(bookId: String, chapter: Int, sentenceId: String, excerpt: String): BookmarkDto =
        account.request { addBookmark(bookId, BookmarkInDto(chapter, sentenceId, excerpt.take(500))) }

    suspend fun deleteBookmark(bookId: String, markId: String) = account.request { deleteBookmark(bookId, markId) }

    suspend fun quickTranslate(text: String, context: String, language: String): QuickTranslationDto =
        account.request { quickTranslate(QuickRequestDto(text, context, language)) }

    suspend fun discover(language: String?, query: String, offset: Int = 0): CatalogPageDto =
        account.request { discover(language, query, offset) }

    suspend fun refreshCatalog(): String = account.request { refreshCatalog() }.jobId
    suspend fun addFromCatalog(id: String): ImportResponseDto = account.request { addFromCatalog(id) }

    suspend fun generate(request: com.talegloss.app.data.api.GenerateRequestDto): ImportResponseDto =
        account.request { generate(request) }

    suspend fun resume(id: String) = account.request { resume(id) }

    /** Stops writing, drawing and narrating. What is finished stays, and [resume] carries on. */
    suspend fun cancel(id: String) = account.request { cancelBook(id) }

    suspend fun workerStatus(): WorkerStatusDto = account.request { workerStatus() }

    suspend fun narrators(): List<NarratorDto> = account.request { narrators() }

    /** Points, streak and words waiting, kept for the widget and the reminder. */
    suspend fun learningProgress(language: String?): LearningProgressDto =
        keep("progress-$language", LearningProgressDto.serializer()) { account.request { learningProgress(language) } }.first

    fun savedProgress(language: String?): LearningProgressDto? = store.load("progress-$language", LearningProgressDto.serializer())

    suspend fun narrate(id: String, narrator: String?, mode: String) =
        account.request { narrate(id, com.talegloss.app.data.api.NarrateRequestDto(narrator, mode)) }

    /** Absolute URL for a server path such as /api/books/<id>/files/audio/... */
    fun absolute(path: String): String? = account.cachedBaseUrl()?.let { it.trimEnd('/') + path }

    /** A book file (cover, illustration, sound): the copy on the phone if there is one, else its address on the server. */
    fun fileUrl(bookId: String, path: String): String? =
        store.media(bookId, path)?.takeIf { it.isFile }?.let { "file://${it.absolutePath}" }
            ?: account.cachedBaseUrl()?.let { "${it}api/books/$bookId/files/$path" }

    /** The sound of a chapter, from the phone or the server. */
    fun audioUrl(bookId: String, chapter: ChapterDto): String? {
        if (!chapter.audio.available) return null
        val path = chapter.audio.url.substringAfter("/api/books/$bookId/files/", "")
        return if (path.isEmpty()) absolute(chapter.audio.url) else fileUrl(bookId, path)
    }

    /** The server names the cover file; older servers only ever wrote cover.webp. */
    fun coverUrl(bookId: String, hasCover: Boolean, coverPath: String?): String? =
        if (hasCover) fileUrl(bookId, coverPath ?: "cover.webp") else null

    fun imageUrl(bookId: String, imageKey: String): String? =
        fileUrl(bookId, imageKey.removePrefix("books/$bookId/"))

    private companion object {
        const val BOOKS = "books"
        const val PLACES = "places"
    }
}
