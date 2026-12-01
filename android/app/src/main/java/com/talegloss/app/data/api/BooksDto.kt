package com.talegloss.app.data.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ProgressDto(
    @SerialName("chapter_index") val chapterIndex: Int,
    @SerialName("sentence_id") val sentenceId: String = "",
    val percent: Float = 0f,
    val mode: String = "read",
    @SerialName("updated_at") val updatedAt: String = "",
)

@Serializable
data class ProgressInDto(
    @SerialName("chapter_index") val chapterIndex: Int,
    @SerialName("sentence_id") val sentenceId: String,
    val percent: Float,
    val mode: String = "read",
)

@Serializable
data class BookDto(
    val id: String,
    val kind: String,
    val title: String,
    val author: String = "",
    val language: String,
    val description: String = "",
    val level: String = "",
    val status: String,
    @SerialName("status_message") val statusMessage: String = "",
    @SerialName("has_cover") val hasCover: Boolean = false,
    @SerialName("word_count") val wordCount: Int = 0,
    @SerialName("chapter_count") val chapterCount: Int = 0,
    @SerialName("has_translations") val hasTranslations: Boolean = false,
    @SerialName("has_audio") val hasAudio: Boolean = false,
    @SerialName("has_illustrations") val hasIllustrations: Boolean = false,
    @SerialName("source_url") val sourceUrl: String = "",
    val license: String = "",
    val progress: ProgressDto? = null,
)

@Serializable
data class ChapterInfoDto(val index: Int, val title: String, @SerialName("word_count") val wordCount: Int)

@Serializable
data class BookmarkDto(
    val id: String,
    @SerialName("chapter_index") val chapterIndex: Int,
    @SerialName("sentence_id") val sentenceId: String,
    val excerpt: String = "",
    val note: String = "",
)

@Serializable
data class BookmarkInDto(
    @SerialName("chapter_index") val chapterIndex: Int,
    @SerialName("sentence_id") val sentenceId: String,
    val excerpt: String = "",
    val note: String = "",
)

@Serializable
data class BookDetailDto(
    val id: String,
    val kind: String,
    val title: String,
    val author: String = "",
    val language: String,
    val description: String = "",
    val level: String = "",
    val status: String,
    @SerialName("status_message") val statusMessage: String = "",
    @SerialName("has_cover") val hasCover: Boolean = false,
    @SerialName("word_count") val wordCount: Int = 0,
    @SerialName("chapter_count") val chapterCount: Int = 0,
    @SerialName("has_translations") val hasTranslations: Boolean = false,
    @SerialName("has_audio") val hasAudio: Boolean = false,
    @SerialName("source_url") val sourceUrl: String = "",
    val license: String = "",
    val progress: ProgressDto? = null,
    val chapters: List<ChapterInfoDto> = emptyList(),
    val bookmarks: List<BookmarkDto> = emptyList(),
    @SerialName("level_detail") val levelDetail: Map<String, kotlinx.serialization.json.JsonElement> = emptyMap(),
)

@Serializable
data class SentenceDto(val id: String, val text: String, val translation: String = "")

@Serializable
data class ParagraphDto(
    val id: String,
    val kind: String = "text",
    val sentences: List<SentenceDto> = emptyList(),
    @SerialName("image_key") val imageKey: String = "",
    val caption: String = "",
)

@Serializable
data class ChapterContentDto(val paragraphs: List<ParagraphDto> = emptyList())

@Serializable
data class ChapterDto(
    @SerialName("book_id") val bookId: String,
    val index: Int,
    val title: String,
    val content: ChapterContentDto,
    @SerialName("has_next") val hasNext: Boolean,
)

@Serializable
data class ImportResponseDto(val book: BookDto, @SerialName("job_id") val jobId: String)

@Serializable
data class JobDto(
    val id: String,
    val kind: String,
    val status: String,
    val progress: Float = 0f,
    val message: String = "",
    val error: String = "",
)

@Serializable
data class QuickRequestDto(val text: String, val context: String = "", val language: String? = null)

@Serializable
data class QuickTranslationDto(val translation: String, val note: String = "")

@Serializable
data class CatalogItemDto(
    val id: String,
    val title: String,
    val authors: String = "",
    val language: String,
    val subjects: String = "",
    @SerialName("in_library") val inLibrary: Boolean = false,
)

@Serializable
data class CatalogPageDto(
    val items: List<CatalogItemDto>,
    val total: Int,
    @SerialName("catalog_size") val catalogSize: Int,
)

@Serializable
data class JobRefDto(@SerialName("job_id") val jobId: String)
