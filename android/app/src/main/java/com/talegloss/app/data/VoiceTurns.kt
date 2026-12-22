package com.talegloss.app.data

import com.talegloss.app.data.api.ApiHandle
import com.talegloss.app.data.api.ApiJson
import com.talegloss.app.data.api.CorrectionDto
import com.talegloss.app.data.api.ErrorDto
import com.talegloss.app.data.api.MessageDto
import com.talegloss.app.data.api.VocabItemDto
import com.talegloss.app.data.api.classifySslError
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.SSLException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** What the server sends back during one spoken turn. */
sealed interface VoiceEvent {
    /**
     * The next piece of the reply. [lang] is "target" (spoken in the target language), "native"
     * (an English note, shown) or "translation" (English for the target line before it, shown).
     */
    data class Say(val text: String, val lang: String, val pace: String?) : VoiceEvent {
        val target: Boolean get() = lang == "target"
    }

    /**
     * Something for the app to do. [kind] is "speed" (value normal/slow/slower), "corrections"
     * (the new mode), "save" (value is the word, [meaning] its meaning) or "wait".
     */
    data class Control(val kind: String, val value: String, val meaning: String = "") : VoiceEvent

    /** A piece of the reply as shown on screen, as it is written. */
    data class Delta(val text: String) : VoiceEvent

    /** The whole reply. */
    data class Reply(val text: String) : VoiceEvent

    /** Mistakes in what the learner said, and words in the reply they may not know. */
    data class Feedback(
        val corrections: List<CorrectionDto>,
        val vocabulary: List<VocabItemDto>,
        val cardsAdded: List<String>,
    ) : VoiceEvent

    /** The stored reply (none when the learner only asked for a moment). */
    data class Done(val message: MessageDto?) : VoiceEvent
}

@Serializable private data class TextData(val text: String = "")

@Serializable private data class SayData(val text: String = "", val lang: String = "native", val pace: String? = null)

@Serializable private data class ControlData(val kind: String = "", val value: String = "", val meaning: String = "")

@Serializable
private data class FeedbackData(
    val corrections: List<CorrectionDto> = emptyList(),
    @SerialName("new_vocabulary") val newVocabulary: List<VocabItemDto> = emptyList(),
    @SerialName("cards_added") val cardsAdded: List<String> = emptyList(),
)

@Serializable private data class DoneData(val message: MessageDto? = null)

@Serializable private data class ErrorData(val detail: String = "")

@Serializable private data class Said(val content: String, val confidence: Float? = null, val speed: String? = null)

/**
 * Spoken turns with the tutor. The reply streams as server-sent events, so it can be spoken
 * sentence by sentence while the rest is still being written.
 */
@Singleton
class VoiceTurns @Inject constructor(private val account: AccountRepository) {

    /**
     * Sends what the learner said and streams the reply. Cancelling the collection closes the
     * connection at once, so an interrupted reply stops being written on the server too.
     */
    fun turn(conversationId: String, said: String, confidence: Float? = null, speed: String? = null): Flow<VoiceEvent> = flow {
        val handle = account.files() ?: throw UserFacingException("No server set")
        val request = Request.Builder()
            .url(handle.baseUrl + "api/tutor/conversations/$conversationId/voice")
            .header("Accept", "text/event-stream")
            .post(ApiJson.encodeToString(Said.serializer(), Said(said, confidence, speed)).toRequestBody("application/json".toMediaType()))
            .build()
        val call = handle.http.newCall(request)
        // Runs beside the blocking read below. It is told of a cancellation the moment it happens;
        // the read itself only ends once the connection is closed under it.
        val closer = CoroutineScope(currentCoroutineContext()).launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                call.cancel()
            }
        }
        try {
            read(handle, call)
        } finally {
            closer.cancel()
        }
    }.flowOn(Dispatchers.IO)

    /** Reads the answer to [call], one event at a time, until the server closes it. */
    private suspend fun FlowCollector<VoiceEvent>.read(handle: ApiHandle, call: Call) {
        val response = try {
            call.execute()
        } catch (e: SSLException) {
            currentCoroutineContext().ensureActive()
            val loadError = handle.keyManager?.lastLoadError
            handle.keyManager?.invalidate()
            throw UserFacingException(
                classifySslError(e, !handle.clientCertAlias.isNullOrBlank(), loadError),
                e,
            )
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive() // cancelled on purpose: not an error
            throw UserFacingException("Can't reach the server. Check that you're on your home network.", e)
        }
        response.use { r ->
            if (!r.isSuccessful) throw UserFacingException(errorText(r.code, r.body.string()))
            val source = r.body.source()
            var event = ""
            val data = StringBuilder()
            while (true) {
                currentCoroutineContext().ensureActive()
                val line = try {
                    source.readUtf8Line() ?: break
                } catch (e: IOException) {
                    currentCoroutineContext().ensureActive() // cancelled on purpose: not an error
                    throw UserFacingException("Lost the connection to the server mid-reply.", e)
                }
                when {
                    line.startsWith("event:") -> event = line.removePrefix("event:").trim()
                    line.startsWith("data:") -> {
                        if (data.isNotEmpty()) data.append('\n')
                        data.append(line.removePrefix("data:").trim())
                    }
                    line.isEmpty() && event.isNotEmpty() -> {
                        parseVoiceEvent(event, data.toString())?.let { emit(it) }
                        event = ""
                        data.clear()
                    }
                }
            }
            if (event.isNotEmpty() && data.isNotEmpty()) {
                parseVoiceEvent(event, data.toString())?.let { emit(it) }
            }
        }
    }

    internal fun errorText(code: Int, body: String): String {
        val detail = runCatching { ApiJson.decodeFromString(ErrorDto.serializer(), body).detail }.getOrNull()
        val text = (detail as? JsonPrimitive)?.takeIf { it.isString }?.jsonPrimitive?.content
        return when {
            text != null -> text
            code == 422 -> "Please check your message and try again."
            else -> "Server error ($code)."
        }
    }
}

internal fun parseVoiceEvent(event: String, data: String): VoiceEvent? = try {
    when (event) {
        "say" -> ApiJson.decodeFromString(SayData.serializer(), data).let { VoiceEvent.Say(it.text, it.lang, it.pace) }
        "control" -> ApiJson.decodeFromString(ControlData.serializer(), data).let { VoiceEvent.Control(it.kind, it.value, it.meaning) }
        "delta" -> VoiceEvent.Delta(ApiJson.decodeFromString(TextData.serializer(), data).text)
        "reply" -> VoiceEvent.Reply(ApiJson.decodeFromString(TextData.serializer(), data).text)
        "feedback" -> ApiJson.decodeFromString(FeedbackData.serializer(), data).let { VoiceEvent.Feedback(it.corrections, it.newVocabulary, it.cardsAdded) }
        "done" -> VoiceEvent.Done(ApiJson.decodeFromString(DoneData.serializer(), data).message)
        "error" -> throw UserFacingException(ApiJson.decodeFromString(ErrorData.serializer(), data).detail.ifBlank { "The tutor couldn't answer." })
        else -> null
    }
} catch (e: SerializationException) {
    throw UserFacingException("Received an unreadable reply from the server.", e)
}
