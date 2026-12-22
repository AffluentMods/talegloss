package com.talegloss.app.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.talegloss.app.data.api.ApiJson
import com.talegloss.app.data.api.BookDetailDto
import com.talegloss.app.data.api.BookDto
import com.talegloss.app.data.api.BookmarkDto
import com.talegloss.app.data.api.BookmarkInDto
import com.talegloss.app.data.api.CatalogPageDto
import com.talegloss.app.data.api.ChapterDto
import com.talegloss.app.data.api.ImportResponseDto
import com.talegloss.app.data.api.JobDto
import com.talegloss.app.data.api.ProgressInDto
import com.talegloss.app.data.api.QuickRequestDto
import com.talegloss.app.data.api.QuickTranslationDto
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody

@Singleton
class BooksRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val account: AccountRepository,
) {
    private val cacheDir = File(context.filesDir, "chapters").apply { mkdirs() }

    suspend fun books(): List<BookDto> = account.request { books() }
    suspend fun book(id: String): BookDetailDto = account.request { book(id) }

    suspend fun excerpt(id: String): com.talegloss.app.data.api.ExcerptDto = account.request { excerpt(id) }

    suspend fun delete(id: String) {
        account.request { deleteBook(id) }
        File(cacheDir, id).deleteRecursively()
    }

    /** Chapters are kept on the phone after the first load, so books stay readable offline. */
    suspend fun chapter(bookId: String, index: Int): ChapterDto = withContext(Dispatchers.IO) {
        val file = File(File(cacheDir, bookId).apply { mkdirs() }, "$index.json")
        try {
            val fresh = account.request { chapter(bookId, index) }
            file.writeText(ApiJson.encodeToString(ChapterDto.serializer(), fresh))
            fresh
        } catch (e: UserFacingException) {
            if (file.exists()) ApiJson.decodeFromString(ChapterDto.serializer(), file.readText()) else throw e
        }
    }

    suspend fun importBook(uri: Uri, language: String?): ImportResponseDto = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: "book.txt"
        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw UserFacingException("Couldn't read that file.")
        if (bytes.size > 80 * 1024 * 1024) throw UserFacingException("Files up to 80 MB are supported.")
        val type = resolver.getType(uri) ?: "application/octet-stream"
        val part = MultipartBody.Part.createFormData("file", name, bytes.toRequestBody(type.toMediaType()))
        val lang = language?.toRequestBody("text/plain".toMediaType())
        account.request { importBook(part, lang) }
    }

    suspend fun job(id: String): JobDto = account.request { job(id) }

    suspend fun saveProgress(bookId: String, chapter: Int, sentenceId: String, percent: Float, mode: String = "read") {
        runCatching { account.request { saveProgress(bookId, ProgressInDto(chapter, sentenceId, percent, mode)) } }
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

    suspend fun narrators(): List<com.talegloss.app.data.api.NarratorDto> = account.request { narrators() }

    suspend fun narrate(id: String, narrator: String?, mode: String) =
        account.request { narrate(id, com.talegloss.app.data.api.NarrateRequestDto(narrator, mode)) }

    /** Absolute URL for a server path such as /api/books/<id>/files/audio/... */
    fun absolute(path: String): String? = account.cachedBaseUrl()?.let { it.trimEnd('/') + path }

    /** Absolute URL of a book file (cover, illustration) for the image loader. */
    fun fileUrl(bookId: String, path: String): String? =
        account.cachedBaseUrl()?.let { "${it}api/books/$bookId/files/$path" }

    /** The server names the cover file; older servers only ever wrote cover.webp. */
    fun coverUrl(bookId: String, hasCover: Boolean, coverPath: String?): String? =
        if (hasCover) fileUrl(bookId, coverPath ?: "cover.webp") else null

    fun imageUrl(bookId: String, imageKey: String): String? =
        fileUrl(bookId, imageKey.removePrefix("books/$bookId/"))
}
