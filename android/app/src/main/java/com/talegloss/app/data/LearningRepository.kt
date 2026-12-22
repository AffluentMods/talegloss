package com.talegloss.app.data

import com.talegloss.app.data.api.AssessmentDto
import com.talegloss.app.data.api.ConversationDetailDto
import com.talegloss.app.data.api.ConversationDto
import com.talegloss.app.data.api.ExplainRequestDto
import com.talegloss.app.data.api.ExplainResponseDto
import com.talegloss.app.data.api.HistoryItemDto
import com.talegloss.app.data.api.MessageDto
import com.talegloss.app.data.api.NewConversationDto
import com.talegloss.app.data.api.ReviewCardDto
import com.talegloss.app.data.api.ReviewQueueDto
import com.talegloss.app.data.api.SendMessageDto
import com.talegloss.app.data.api.TranslateRequestDto
import com.talegloss.app.data.api.TranslateResponseDto
import com.talegloss.app.data.api.UndoReviewDto
import com.talegloss.app.data.api.VocabInDto
import com.talegloss.app.data.api.VocabOutDto
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody

@Singleton
class LearningRepository @Inject constructor(private val account: AccountRepository, private val store: OfflineStore) {
    private val dueLock = Mutex()

    suspend fun translate(text: String, language: String?, context: String = ""): TranslateResponseDto =
        account.request { translate(TranslateRequestDto(text, language, context)) }

    suspend fun history(): List<HistoryItemDto> = account.request { history() }
    suspend fun historyItem(id: String): TranslateResponseDto = account.request { historyItem(id) }
    suspend fun hideHistoryItem(id: String) = account.request { hideHistoryItem(id) }
    suspend fun clearHistory() = account.request { clearHistory() }

    suspend fun explain(selection: String, sentence: String, paragraph: String = "", language: String? = null):
        ExplainResponseDto = account.request { explain(ExplainRequestDto(selection, sentence, paragraph, language)) }

    suspend fun conversations(): List<ConversationDto> = account.request { conversations() }
    suspend fun newConversation(scenario: String, correctionMode: String, language: String? = null): ConversationDto =
        account.request { newConversation(NewConversationDto(language, scenario, correctionMode)) }
    suspend fun conversation(id: String): ConversationDetailDto = account.request { conversation(id) }
    suspend fun deleteConversation(id: String) = account.request { deleteConversation(id) }
    suspend fun send(id: String, content: String): MessageDto = account.request { send(id, SendMessageDto(content)) }
    suspend fun translateMessage(conversationId: String, messageId: String): String =
        account.request { translateMessage(conversationId, messageId) }.translation

    suspend fun vocabulary(language: String? = null): List<VocabOutDto> = account.request { vocabulary(language) }
    suspend fun saveVocabulary(item: VocabInDto): VocabOutDto = account.request { saveVocabulary(item) }
    suspend fun deleteVocabulary(id: String) = account.request { deleteVocabulary(id) }

    /** What is due now. Without a connection, the cards from last time that haven't been answered since. */
    suspend fun reviewQueue(language: String? = null): ReviewQueueDto = try {
        account.request { reviewQueue(language) }.also { q -> due(language) { q } }
    } catch (e: UserFacingException) {
        if (!e.unanswered) throw e
        withContext(Dispatchers.IO) { store.load(dueName(language), ReviewQueueDto.serializer()) }?.takeIf { it.cards.isNotEmpty() } ?: throw e
    }

    /** Takes an answered card out of the cards kept for later, or puts it back when the answer is taken back. */
    suspend fun keepDue(card: ReviewCardDto, still: Boolean) = due(card.language) { q ->
        q?.copy(cards = (if (still) listOf(card) else emptyList()) + q.cards.filterNot { it.id == card.id })
    }

    private suspend fun due(language: String?, edit: (ReviewQueueDto?) -> ReviewQueueDto?) = withContext(NonCancellable + Dispatchers.IO) {
        dueLock.withLock {
            val type = ReviewQueueDto.serializer()
            edit(store.load(dueName(language), type))?.let { store.save(dueName(language), type, it) }
        }
    }

    private fun dueName(language: String?) = "due-$language"

    /** Words that aren't due yet, soonest first. An older server has none to offer. */
    suspend fun reviewAhead(language: String? = null) = account.request { reviewAhead(language) }.let { if (it.ahead) it else it.copy(cards = emptyList()) }

    /** Takes back the answer sent as [clientId]; returns the card as it was before it. */
    suspend fun undoReview(clientId: String) = account.request { undoReview(UndoReviewDto(clientId)) }
    suspend fun course(language: String? = null) = account.request { course(language) }
    suspend fun lesson(language: String, level: String, unit: Int, index: Int) = account.request { lesson(language, level, unit, index) }
    suspend fun checkAnswer(lessonId: String, exercise: Int, answer: String) =
        account.request { checkAnswer(lessonId, com.talegloss.app.data.api.CheckInDto(exercise, answer)) }

    /** Has the lesson written again from scratch. */
    suspend fun regenerateLesson(lessonId: String) = account.request { regenerateLesson(lessonId) }
    suspend fun progress(language: String? = null) = account.request { learningProgress(language) }

    companion object {
        const val MAX_SPEECH_ASSESS_CHARS = 500
    }

    suspend fun assess(file: File, text: String, language: String?): AssessmentDto {
        val audio = MultipartBody.Part.createFormData("file", "practice.m4a", file.readBytes().toRequestBody("audio/mp4".toMediaType()))
        val plain = "text/plain".toMediaType()
        // Server enforces max_length=500 on speech assessment text; callers display the same bounded text.
        return account.request { assess(audio, text.trim().take(MAX_SPEECH_ASSESS_CHARS).toRequestBody(plain), language?.toRequestBody(plain)) }
    }

    suspend fun assessment(id: String): AssessmentDto = account.request { assessment(id) }
}
