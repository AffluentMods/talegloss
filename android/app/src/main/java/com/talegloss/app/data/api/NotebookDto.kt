package com.talegloss.app.data.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
data class EntrySummaryDto(
    val id: String,
    val kind: String,
    val language: String,
    val title: String = "",
    val excerpt: String = "",
    val tags: List<String> = emptyList(),
    val handwritten: Boolean = false,
    val checked: Boolean = false,
    /** The corrections that fall inside the excerpt, so the list can show the teacher's marks. */
    val corrections: List<CorrectionDto> = emptyList(),
    @SerialName("correction_count") val correctionCount: Int = 0,
    @SerialName("card_count") val cardCount: Int = 0,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String,
)

@Serializable
data class CardSuggestionDto(val term: String, val meaning: String, val example: String = "")

@Serializable
data class WritingCheckDto(
    @SerialName("corrected_text") val correctedText: String = "",
    @SerialName("natural_version") val naturalVersion: String = "",
    val corrections: List<CorrectionDto> = emptyList(),
    val praise: String = "",
    val title: String = "",
    val tags: List<String> = emptyList(),
    val cards: List<CardSuggestionDto> = emptyList(),
)

@Serializable
data class SheetSectionDto(val heading: String, val points: List<String> = emptyList())

@Serializable
data class QuizQuestionDto(
    val question: String,
    val answer: String,
    /** Two to four options with the answer among them, or none for a free answer. */
    val choices: List<String> = emptyList(),
)

@Serializable
data class StudySheetDto(
    val title: String = "",
    val summary: String = "",
    val sections: List<SheetSectionDto> = emptyList(),
    val vocabulary: List<CardSuggestionDto> = emptyList(),
    val questions: List<QuizQuestionDto> = emptyList(),
    val tags: List<String> = emptyList(),
)

@Serializable
data class EntryDto(
    val id: String,
    val kind: String,
    val language: String,
    val title: String = "",
    val excerpt: String = "",
    val tags: List<String> = emptyList(),
    val handwritten: Boolean = false,
    val checked: Boolean = false,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String,
    val body: String = "",
    val ink: JsonObject = JsonObject(emptyMap()),
    val check: WritingCheckDto? = null,
    val sheet: StudySheetDto? = null,
    @SerialName("cards_added") val cardsAdded: List<String> = emptyList(),
    @SerialName("source_id") val sourceId: String? = null,
)

@Serializable
data class EntryInDto(
    /** Chosen on the phone, so an entry sent again after a lost reply isn't saved twice. */
    val id: String? = null,
    val kind: String = "journal",
    val language: String? = null,
    val title: String = "",
    val body: String = "",
    val ink: JsonObject = JsonObject(emptyMap()),
)

@Serializable
data class EntryUpdateDto(
    val title: String? = null,
    val body: String? = null,
    val ink: JsonObject? = null,
    val tags: List<String>? = null,
)

@Serializable
data class TagCountDto(val tag: String, val count: Int)

@Serializable
data class MemoryDto(
    val id: String,
    val kind: String,
    val text: String,
    val detail: String = "",
    val times: Int = 1,
    val source: String = "",
    @SerialName("last_seen_at") val lastSeenAt: String,
)
