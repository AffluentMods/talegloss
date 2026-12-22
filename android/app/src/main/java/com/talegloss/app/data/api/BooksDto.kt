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
    /** Read to the end at least once. Looking back never undoes it. */
    val finished: Boolean = false,
) {
    /** At the end now, as opposed to reading it again. */
    val atEnd: Boolean get() = percent >= 0.98f
}

@Serializable
data class ProgressInDto(
    @SerialName("chapter_index") val chapterIndex: Int,
    @SerialName("sentence_id") val sentenceId: String,
    val percent: Float,
    val mode: String = "read",
    /** The reader chose to go back, so a lower [percent] counts. */
    val reread: Boolean = false,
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
    @SerialName("cover_path") val coverPath: String? = null,
    @SerialName("word_count") val wordCount: Int = 0,
    @SerialName("chapter_count") val chapterCount: Int = 0,
    @SerialName("has_translations") val hasTranslations: Boolean = false,
    @SerialName("has_audio") val hasAudio: Boolean = false,
    @SerialName("has_illustrations") val hasIllustrations: Boolean = false,
    @SerialName("source_url") val sourceUrl: String = "",
    val license: String = "",
    val progress: ProgressDto? = null,
    val generation: GenerationDto = GenerationDto(),
)

@Serializable
data class GenerationDto(
    val stage: String = "",
    @SerialName("chapters_total") val chaptersTotal: Int = 0,
    @SerialName("chapters_written") val chaptersWritten: Int = 0,
    @SerialName("chapters_glossed") val chaptersGlossed: Int = 0,
    @SerialName("current_chapter") val currentChapter: Int = 0,
    val error: String = "",
) {
    val active: Boolean get() = stage in setOf("queued", "planning", "writing", "finishing")

    /** Stopped by a problem or by the reader; Resume carries on from what is there. */
    val halted: Boolean get() = stage == "stopped" || stage == "cancelled"
    fun describe(): String? = when (stage) {
        "queued" -> "Waiting to start…"
        "planning" -> "Planning the story…"
        "writing" -> "Writing chapter ${chaptersWritten + 1} of ${chaptersTotal.coerceAtLeast(chaptersWritten + 1)}…"
        "finishing" -> "Adding translations…"
        "stopped" -> error.ifBlank { "Stopped" }
        "cancelled" -> "You stopped this book"
        else -> null
    }
}

@Serializable
data class NarrationStatusDto(
    val narrator: String? = null,
    val mode: String? = null,
    val status: String = "",
    @SerialName("chapters_done") val chaptersDone: List<Int> = emptyList(),
    val error: String = "",
    @SerialName("chapters_ready") val chaptersReady: Int = 0,
    @SerialName("chapters_total") val chaptersTotal: Int = 0,
) {
    val active: Boolean get() = status in setOf("queued", "running", "narrating")
    val ready: Int get() = maxOf(chaptersReady, chaptersDone.size)
}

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
    @SerialName("cover_path") val coverPath: String? = null,
    @SerialName("word_count") val wordCount: Int = 0,
    @SerialName("chapter_count") val chapterCount: Int = 0,
    @SerialName("has_translations") val hasTranslations: Boolean = false,
    @SerialName("has_audio") val hasAudio: Boolean = false,
    @SerialName("source_url") val sourceUrl: String = "",
    val license: String = "",
    val progress: ProgressDto? = null,
    val generation: GenerationDto = GenerationDto(),
    val narration: NarrationStatusDto = NarrationStatusDto(),
    val chapters: List<ChapterInfoDto> = emptyList(),
    val bookmarks: List<BookmarkDto> = emptyList(),
    @SerialName("level_detail") val levelDetail: Map<String, kotlinx.serialization.json.JsonElement> = emptyMap(),
    /** Whether the audiobook can give each character a voice of their own. */
    @SerialName("has_cast") val hasCast: Boolean = false,
    @SerialName("can_sequel") val canSequel: Boolean = false,
    /** Chapters of an imported file that had nothing readable in them. */
    @SerialName("skipped_chapters") val skippedChapters: List<String> = emptyList(),
)

@Serializable
data class WordGlossDto(val text: String, val lemma: String = "", val pos: String = "", val meaning: String = "", val reading: String = "")

@Serializable
data class ExpressionGlossDto(val text: String, val meaning: String = "")

@Serializable
data class SentenceDto(
    val id: String,
    val text: String,
    val translation: String = "",
    val words: List<WordGlossDto> = emptyList(),
    val expressions: List<ExpressionGlossDto> = emptyList(),
)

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
    val study: StudyDto = StudyDto(),
    val audio: ChapterAudioDto = ChapterAudioDto(),
)

@Serializable
data class AudioSegmentDto(val id: String, val start: Double, val end: Double)

@Serializable
data class ChapterAudioDto(
    val url: String = "",
    val duration: Double = 0.0,
    val segments: List<AudioSegmentDto> = emptyList(),
    val narrator: String? = null,
    val mode: String? = null,
) {
    val available: Boolean get() = url.isNotBlank() && segments.isNotEmpty()
}

@Serializable
data class NarratorDto(val id: String, val label: String, val language: String)

@Serializable
data class NarrateRequestDto(val narrator: String? = null, val mode: String = "narrator")

@Serializable
data class StudyVocabDto(
    val term: String,
    val meaning: String,
    val note: String = "",
    /** The sentence it appears in, kept with the word when it is saved. */
    val context: String = "",
    @SerialName("context_translation") val contextTranslation: String = "",
)

/** The passage a reader stopped at, or the opening of a book not started yet. */
@Serializable
data class ExcerptDto(
    @SerialName("chapter_index") val chapterIndex: Int = 0,
    @SerialName("chapter_title") val chapterTitle: String = "",
    val text: String = "",
    val translation: String = "",
    @SerialName("words_left") val wordsLeft: Int = 0,
    val started: Boolean = false,
)

@Serializable
data class QuestionDto(val question: String, val answer: String)

@Serializable
data class StudyDto(
    val vocabulary: List<StudyVocabDto> = emptyList(),
    @SerialName("grammar_notes") val grammarNotes: List<String> = emptyList(),
    val questions: List<QuestionDto> = emptyList(),
) {
    val isEmpty: Boolean get() = vocabulary.isEmpty() && grammarNotes.isEmpty() && questions.isEmpty()
}

@Serializable
data class GenerateRequestDto(
    val language: String? = null,
    val level: String? = null,
    val genre: String,
    val format: String,
    val chapters: Int? = null,
    val prompt: String = "",
    val illustrate: Boolean = true,
    val narrate: Boolean = false,
    @SerialName("sequel_of") val sequelOf: String? = null,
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
    /** How many jobs go first; 0 once it runs. */
    @SerialName("queue_position") val queuePosition: Int = 0,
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

/** Whether the PC that narrates and draws is on, and how much is waiting for it. */
@Serializable
data class WorkerStatusDto(
    @SerialName("pc_online") val pcOnline: Boolean = false,
    @SerialName("last_seen_at") val lastSeenAt: String? = null,
    val waiting: Int = 0,
)
