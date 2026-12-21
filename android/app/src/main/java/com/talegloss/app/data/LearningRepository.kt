package com.talegloss.app.data

import com.talegloss.app.data.api.ConversationDetailDto
import com.talegloss.app.data.api.ConversationDto
import com.talegloss.app.data.api.ExplainRequestDto
import com.talegloss.app.data.api.ExplainResponseDto
import com.talegloss.app.data.api.HistoryItemDto
import com.talegloss.app.data.api.MessageDto
import com.talegloss.app.data.api.NewConversationDto
import com.talegloss.app.data.api.SendMessageDto
import com.talegloss.app.data.api.TranslateRequestDto
import com.talegloss.app.data.api.TranslateResponseDto
import com.talegloss.app.data.api.VocabInDto
import com.talegloss.app.data.api.VocabOutDto
import com.talegloss.app.data.api.AssessmentDto
import java.io.File
import javax.inject.Inject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Singleton

@Singleton
class LearningRepository @Inject constructor(private val account: AccountRepository) {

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

    suspend fun vocabulary(language: String? = null): List<VocabOutDto> = account.request { vocabulary(language) }
    suspend fun saveVocabulary(item: VocabInDto): VocabOutDto = account.request { saveVocabulary(item) }
    suspend fun deleteVocabulary(id: String) = account.request { deleteVocabulary(id) }

    suspend fun reviewQueue(language: String? = null) = account.request { reviewQueue(language) }
    suspend fun rate(id: String, rating: Int) = account.request { rate(id, com.talegloss.app.data.api.RatingInDto(rating)) }
    suspend fun course(language: String? = null) = account.request { course(language) }
    suspend fun lesson(language: String, level: String, unit: Int, index: Int) = account.request { lesson(language, level, unit, index) }
    suspend fun checkAnswer(lessonId: String, exercise: Int, answer: String) =
        account.request { checkAnswer(lessonId, com.talegloss.app.data.api.CheckInDto(exercise, answer)) }
    suspend fun completeLesson(lessonId: String, correct: Int, total: Int) =
        account.request { completeLesson(lessonId, com.talegloss.app.data.api.CompleteInDto(correct, total)) }
    suspend fun progress(language: String? = null) = account.request { learningProgress(language) }
    suspend fun recordActivity(wordsRead: Int, secondsListened: Int) =
        runCatching { account.request { recordActivity(com.talegloss.app.data.api.ActivityInDto(wordsRead, secondsListened)) } }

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
