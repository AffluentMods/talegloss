package com.talegloss.app.data

import com.talegloss.app.data.api.ApiJson
import com.talegloss.app.data.api.CorrectionDto
import com.talegloss.app.data.api.ErrorDto
import com.talegloss.app.data.api.MessageDto
import com.talegloss.app.data.api.VocabItemDto
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** What the server sends back during one spoken turn. */
sealed interface VoiceEvent {
    /** A piece of the reply, as it is written. */
    data class Delta(val text: String) : VoiceEvent

    /** The whole reply. */
    data class Reply(val text: String) : VoiceEvent

    /** Mistakes in what the learner said, and words in the reply they may not know. */
    data class Feedback(
        val corrections: List<CorrectionDto>,
        val vocabulary: List<VocabItemDto>,
        val cardsAdded: List<String>,
    ) : VoiceEvent

    /** The stored reply. */
    data class Done(val message: MessageDto) : VoiceEvent
}

@Serializable private data class TextData(val text: String = "")

@Serializable
private data class FeedbackData(
    val corrections: List<CorrectionDto> = emptyList(),
    @SerialName("new_vocabulary") val newVocabulary: List<VocabItemDto> = emptyList(),
    @SerialName("cards_added") val cardsAdded: List<String> = emptyList(),
)

@Serializable private data class DoneData(val message: MessageDto)

@Serializable private data class ErrorData(val detail: String = "")

@Serializable private data class Said(val content: String)

/**
 * Spoken turns with the tutor. The reply streams as server-sent events, so it can be spoken
 * sentence by sentence while the rest is still being written.
 */
@Singleton
class VoiceTurns @Inject constructor(private val account: AccountRepository) {

    fun turn(conversationId: String, said: String): Flow<VoiceEvent> = flow {
        val handle = account.files() ?: throw UserFacingException("No server set")
        val request = Request.Builder()
            .url(handle.baseUrl + "api/tutor/conversations/$conversationId/voice")
            .header("Accept", "text/event-stream")
            .post(ApiJson.encodeToString(Said.serializer(), Said(said)).toRequestBody("application/json".toMediaType()))
            .build()
        val response = try {
            handle.http.newCall(request).execute()
        } catch (e: IOException) {
            throw UserFacingException("Can't reach the server. Check that you're on your home network.", e)
        }
        response.use { r ->
            if (!r.isSuccessful) throw UserFacingException(errorText(r.code, r.body.string()))
            val source = r.body.source()
            var event = ""
            val data = StringBuilder()
            while (true) {
                currentCoroutineContext().ensureActive()
                val line = source.readUtf8Line() ?: break
                when {
                    line.startsWith("event:") -> event = line.removePrefix("event:").trim()
                    line.startsWith("data:") -> data.append(line.removePrefix("data:").trim())
                    line.isEmpty() && event.isNotEmpty() -> {
                        parse(event, data.toString())?.let { emit(it) }
                        event = ""
                        data.clear()
                    }
                }
            }
        }
    }.flowOn(Dispatchers.IO)

    private fun parse(event: String, data: String): VoiceEvent? = when (event) {
        "delta" -> VoiceEvent.Delta(ApiJson.decodeFromString(TextData.serializer(), data).text)
        "reply" -> VoiceEvent.Reply(ApiJson.decodeFromString(TextData.serializer(), data).text)
        "feedback" -> ApiJson.decodeFromString(FeedbackData.serializer(), data).let { VoiceEvent.Feedback(it.corrections, it.newVocabulary, it.cardsAdded) }
        "done" -> VoiceEvent.Done(ApiJson.decodeFromString(DoneData.serializer(), data).message)
        "error" -> throw UserFacingException(ApiJson.decodeFromString(ErrorData.serializer(), data).detail.ifBlank { "The tutor couldn't answer." })
        else -> null
    }

    private fun errorText(code: Int, body: String): String {
        val detail = runCatching { ApiJson.decodeFromString(ErrorDto.serializer(), body).detail }.getOrNull()
        val text = (detail as? JsonPrimitive)?.takeIf { it.isString }?.jsonPrimitive?.content
        return text ?: "Server error ($code)."
    }
}
