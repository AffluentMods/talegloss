package com.talegloss.app.data.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class VocabItemDto(
    val text: String,
    val lemma: String,
    @SerialName("part_of_speech") val partOfSpeech: String,
    val meaning: String,
    val notes: String = "",
)

@Serializable
data class ExpressionDto(
    val text: String,
    val meaning: String,
    val literal: String,
    val usage: String,
    val formality: String,
    val region: String,
)

@Serializable
data class AlternativeDto(val text: String, @SerialName("when_to_use") val whenToUse: String)

@Serializable
data class ExampleDto(val target: String, val english: String)

@Serializable
data class TranslationResultDto(
    @SerialName("detected_language") val detectedLanguage: String,
    @SerialName("natural_translation") val naturalTranslation: String,
    @SerialName("literal_translation") val literalTranslation: String,
    val explanation: String,
    val formality: String,
    val tone: String = "",
    val naturalness: String,
    @SerialName("naturalness_note") val naturalnessNote: String = "",
    val vocabulary: List<VocabItemDto> = emptyList(),
    val expressions: List<ExpressionDto> = emptyList(),
    val alternatives: List<AlternativeDto> = emptyList(),
    val examples: List<ExampleDto> = emptyList(),
    @SerialName("regional_notes") val regionalNotes: List<String> = emptyList(),
    val confidence: String,
)

@Serializable
data class TranslateRequestDto(val text: String, val language: String? = null, val context: String = "")

@Serializable
data class TranslateResponseDto(
    val id: String,
    val language: String,
    @SerialName("input_text") val inputText: String,
    val cached: Boolean,
    @SerialName("created_at") val createdAt: String,
    val result: TranslationResultDto,
)

@Serializable
data class HistoryItemDto(
    val id: String,
    val language: String,
    @SerialName("input_text") val inputText: String,
    @SerialName("natural_translation") val naturalTranslation: String,
    @SerialName("created_at") val createdAt: String,
)

@Serializable
data class ExplainRequestDto(
    val selection: String,
    val sentence: String,
    val paragraph: String = "",
    val language: String? = null,
)

@Serializable
data class WordExplanationDto(
    val selection: String,
    val lemma: String,
    @SerialName("part_of_speech") val partOfSpeech: String,
    @SerialName("meaning_in_context") val meaningInContext: String,
    @SerialName("other_meanings") val otherMeanings: List<String> = emptyList(),
    val grammar: String,
    val gender: String = "",
    val plural: String = "",
    val expression: ExpressionDto? = null,
    @SerialName("sentence_translation") val sentenceTranslation: String,
    val formality: String,
    val pronunciation: String,
    val examples: List<ExampleDto> = emptyList(),
    val confidence: String,
)

@Serializable
data class ExplainResponseDto(val cached: Boolean, val result: WordExplanationDto)

@Serializable
data class CorrectionDto(val original: String, val corrected: String, val explanation: String, val importance: String)

@Serializable
data class ConversationDto(
    val id: String,
    val language: String,
    val title: String,
    val scenario: String,
    @SerialName("correction_mode") val correctionMode: String,
    @SerialName("updated_at") val updatedAt: String,
)

@Serializable
data class MessageDto(
    val id: String,
    val role: String,
    val content: String,
    val corrections: List<CorrectionDto> = emptyList(),
    @SerialName("new_vocabulary") val newVocabulary: List<VocabItemDto> = emptyList(),
    @SerialName("cards_added") val cardsAdded: List<String> = emptyList(),
    /** A spoken reply as the tutor wrote it, with its target lines and translations marked. */
    val marked: String = "",
    @SerialName("created_at") val createdAt: String,
)

@Serializable
data class ConversationDetailDto(
    val id: String,
    val language: String,
    val title: String,
    val scenario: String,
    @SerialName("correction_mode") val correctionMode: String,
    @SerialName("updated_at") val updatedAt: String,
    val messages: List<MessageDto>,
)

@Serializable
data class NewConversationDto(
    val language: String? = null,
    val scenario: String = "free",
    @SerialName("correction_mode") val correctionMode: String = "important",
)

@Serializable
data class SendMessageDto(val content: String)

@Serializable
data class VocabInDto(
    val language: String,
    val term: String,
    val lemma: String = "",
    @SerialName("part_of_speech") val partOfSpeech: String = "",
    val meaning: String = "",
    val notes: String = "",
    @SerialName("context_sentence") val contextSentence: String = "",
    @SerialName("context_translation") val contextTranslation: String = "",
    @SerialName("source_type") val sourceType: String = "manual",
    @SerialName("source_ref") val sourceRef: String = "",
)

@Serializable
data class VocabOutDto(
    val id: String,
    val language: String,
    val term: String,
    val lemma: String = "",
    @SerialName("part_of_speech") val partOfSpeech: String = "",
    val meaning: String = "",
    val notes: String = "",
    @SerialName("context_sentence") val contextSentence: String = "",
    @SerialName("context_translation") val contextTranslation: String = "",
    @SerialName("source_type") val sourceType: String = "manual",
    val state: String,
    @SerialName("due_at") val dueAt: String,
    val reps: Int,
)

// Translating one message of a conversation
@Serializable
data class MessageTranslationDto(val translation: String)
