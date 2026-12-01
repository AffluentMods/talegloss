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
import javax.inject.Inject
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
}
