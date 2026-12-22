package com.talegloss.app.data.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ReviewCardDto(
    val id: String,
    val language: String,
    val term: String,
    val lemma: String = "",
    val meaning: String = "",
    val notes: String = "",
    @SerialName("context_sentence") val contextSentence: String = "",
    @SerialName("context_translation") val contextTranslation: String = "",
    val state: String,
    /** The book the word was saved from, if it came from one. */
    @SerialName("source_title") val sourceTitle: String = "",
    /** Minutes until the card returns for each answer: again, hard, good, easy. */
    @SerialName("next_minutes") val nextMinutes: List<Double> = emptyList(),
)

@Serializable
data class ReviewQueueDto(
    val cards: List<ReviewCardDto>,
    @SerialName("due_total") val dueTotal: Int,
    @SerialName("new_available") val newAvailable: Int,
    /** These cards aren't due yet: practising ahead. */
    val ahead: Boolean = false,
)

@Serializable
data class RatingInDto(
    val rating: Int,
    /** Made on the phone for each answer, so one sent twice counts once and can be undone. */
    @SerialName("client_id") val clientId: String? = null,
)

@Serializable
data class RatingOutDto(val state: String, @SerialName("due_at") val dueAt: String, @SerialName("interval_days") val intervalDays: Double)

@Serializable
data class LessonSummaryDto(
    @SerialName("unit_index") val unitIndex: Int,
    @SerialName("lesson_index") val lessonIndex: Int,
    val title: String,
    val focus: String = "",
    val completed: Boolean = false,
    @SerialName("best_score") val bestScore: Double = 0.0,
)

@Serializable
data class UnitDto(
    val index: Int,
    val title: String,
    val situation: String = "",
    val grammar: String = "",
    val lessons: List<LessonSummaryDto>,
)

@Serializable
data class CourseDto(
    val language: String,
    val level: String,
    val units: List<UnitDto>,
    @SerialName("next_lesson") val nextLesson: LessonSummaryDto? = null,
)

@Serializable
data class PairDto(val target: String, val english: String)

@Serializable
data class ExerciseDto(
    val type: String,
    val instruction: String,
    val target: String,
    val english: String,
    val options: List<String> = emptyList(),
    val answer: String,
    val accepted: List<String> = emptyList(),
    val pairs: List<PairDto> = emptyList(),
    val explanation: String = "",
    /** Why each wrong option is wrong; older lessons have none. */
    @SerialName("wrong_option_reasons") val wrongOptionReasons: List<OptionReasonDto> = emptyList(),
)

@Serializable
data class OptionReasonDto(val option: String, val reason: String)

@Serializable
data class LessonContentDto(
    val title: String,
    val intro: String = "",
    val vocabulary: List<PairDto> = emptyList(),
    val exercises: List<ExerciseDto>,
)

@Serializable
data class LessonDto(
    val id: String,
    val language: String,
    val level: String,
    @SerialName("unit_index") val unitIndex: Int,
    @SerialName("lesson_index") val lessonIndex: Int,
    val content: LessonContentDto,
)

@Serializable
data class CheckInDto(val exercise: Int, val answer: String)

@Serializable
data class AnswerCheckDto(val correct: Boolean, val feedback: String = "")

@Serializable
data class CompleteInDto(val correct: Int, val total: Int)

@Serializable
data class CompleteOutDto(val xp: Int, @SerialName("best_score") val bestScore: Double)

@Serializable
data class DayDto(val day: String, val xp: Int = 0, val reviews: Int = 0, val lessons: Int = 0)

@Serializable
data class LearningProgressDto(
    @SerialName("today_xp") val todayXp: Int = 0,
    @SerialName("daily_goal") val dailyGoal: Int = 30,
    @SerialName("streak_days") val streakDays: Int = 0,
    @SerialName("reviews_due") val reviewsDue: Int = 0,
    @SerialName("words_total") val wordsTotal: Int = 0,
    @SerialName("words_known") val wordsKnown: Int = 0,
    @SerialName("words_learning") val wordsLearning: Int = 0,
    @SerialName("lessons_completed") val lessonsCompleted: Int = 0,
    @SerialName("books_in_progress") val booksInProgress: Int = 0,
    @SerialName("last_7_days") val last7Days: List<DayDto> = emptyList(),
)

@Serializable
data class ActivityInDto(@SerialName("words_read") val wordsRead: Int = 0, @SerialName("seconds_listened") val secondsListened: Int = 0)


@Serializable
data class WordScoreDto(val word: String, val score: Double? = null)

@Serializable
data class SpeechIssueDto(
    val word: String,
    val kind: String,
    val expected: String,
    val heard: String = "",
    val confident: Boolean = false,
)

@Serializable
data class TipDto(val word: String, val issue: String, @SerialName("how_to_fix") val howToFix: String)

@Serializable
data class CoachingDto(val summary: String = "", val tips: List<TipDto> = emptyList(), @SerialName("uncertain_note") val uncertainNote: String = "")

@Serializable
data class AssessmentResultDto(
    val transcript: String = "",
    @SerialName("matched_text") val matchedText: Boolean = true,
    val score: Double = 0.0,
    val words: List<WordScoreDto> = emptyList(),
    val issues: List<SpeechIssueDto> = emptyList(),
    val coaching: CoachingDto? = null,
)

@Serializable
data class AssessmentDto(
    @SerialName("job_id") val jobId: String,
    val status: String,
    val message: String = "",
    val result: AssessmentResultDto? = null,
)

// Undoing a review
@Serializable
data class UndoReviewDto(@SerialName("client_id") val clientId: String)
