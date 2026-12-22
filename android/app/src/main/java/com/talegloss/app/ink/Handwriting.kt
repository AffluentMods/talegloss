package com.talegloss.app.ink

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModelIdentifier
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizerOptions
import com.google.mlkit.vision.digitalink.recognition.Ink
import com.google.mlkit.vision.digitalink.recognition.RecognitionContext
import com.google.mlkit.vision.digitalink.recognition.WritingArea
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.float
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/** One pen stroke: points in page coordinates with the time they were drawn. */
data class StrokePoint(val x: Float, val y: Float, val t: Long)

typealias Stroke = List<StrokePoint>

/** A handwritten page, kept with the entry so it can be shown as written. */
data class InkPage(val strokes: List<Stroke> = emptyList(), val width: Float = 0f, val height: Float = 0f) {
    val isEmpty get() = strokes.isEmpty()

    fun toJson(): JsonObject = JsonObject(
        mapOf(
            "strokes" to JsonArray(strokes.map { s -> JsonArray(s.map { p -> JsonArray(listOf(JsonPrimitive(p.x), JsonPrimitive(p.y), JsonPrimitive(p.t))) }) }),
            "width" to JsonPrimitive(width),
            "height" to JsonPrimitive(height),
        ),
    )

    companion object {
        fun fromJson(o: JsonObject): InkPage = runCatching {
            val strokes = o["strokes"]?.jsonArray?.map { s ->
                s.jsonArray.map { p ->
                    val a = p.jsonArray
                    StrokePoint(a[0].jsonPrimitive.float, a[1].jsonPrimitive.float, a.getOrNull(2)?.jsonPrimitive?.long ?: 0L)
                }
            }.orEmpty()
            InkPage(strokes, o["width"]?.jsonPrimitive?.float ?: 0f, o["height"]?.jsonPrimitive?.float ?: 0f)
        }.getOrDefault(InkPage())
    }
}

/**
 * Turns handwriting into text on the phone with ML Kit Digital Ink. Each language's model (about
 * 20 MB) downloads the first time it is used. A page is split into lines first, because the
 * recognizer reads one line of writing at a time.
 */
@Singleton
open class Handwriting @Inject constructor() {
    private val models by lazy { RemoteModelManager.getInstance() }

    private fun modelFor(languageTag: String): DigitalInkRecognitionModel? {
        val base = languageTag.substringBefore('-').lowercase()
        val region = languageTag.substringAfter('-', "").uppercase()
        val all = DigitalInkRecognitionModelIdentifier.allModelIdentifiers()
        val candidates = all.filter { it.languageSubtag.equals(base, ignoreCase = true) }
        val id = DigitalInkRecognitionModelIdentifier.fromLanguageTag(languageTag)
            ?: candidates.firstOrNull { it.regionSubtag.equals(region, ignoreCase = true) && it.scriptSubtag.isNullOrEmpty() }
            ?: candidates.firstOrNull { it.regionSubtag.isNullOrEmpty() && it.scriptSubtag.isNullOrEmpty() }
            ?: candidates.firstOrNull { it.regionSubtag.equals(region, ignoreCase = true) }
            ?: candidates.firstOrNull()
            ?: return null
        return DigitalInkRecognitionModel.builder(id).build()
    }

    open fun supports(languageTag: String) = modelFor(languageTag) != null

    open suspend fun isReady(languageTag: String): Boolean =
        modelFor(languageTag)?.let { models.isModelDownloaded(it).await() } ?: false

    /** Downloads the language's model if needed. */
    open suspend fun prepare(languageTag: String) {
        val model = modelFor(languageTag) ?: throw IllegalStateException("Handwriting isn't available for this language.")
        if (!models.isModelDownloaded(model).await()) {
            models.download(model, DownloadConditions.Builder().build()).await()
        }
    }

    /** Recognises the page, line by line, and returns it as text with one line per written line. */
    open suspend fun recognize(page: InkPage, languageTag: String): String {
        val model = modelFor(languageTag) ?: throw IllegalStateException("Handwriting isn't available for this language.")
        prepare(languageTag)
        val recognizer = DigitalInkRecognition.getClient(DigitalInkRecognizerOptions.builder(model).build())
        try {
            val out = StringBuilder()
            for (line in lines(page.strokes)) {
                val ink = Ink.builder().apply {
                    line.forEach { s ->
                        addStroke(Ink.Stroke.builder().apply { s.forEach { p -> addPoint(Ink.Point.create(p.x, p.y, p.t)) } }.build())
                    }
                }.build()
                val top = line.minOf { s -> s.minOf { it.y } }
                val bottom = line.maxOf { s -> s.maxOf { it.y } }
                val context = RecognitionContext.builder()
                    .setPreContext(out.toString().takeLast(20))
                    .setWritingArea(WritingArea(page.width.coerceAtLeast(1f), (bottom - top).coerceAtLeast(1f)))
                    .build()
                val text = recognizer.recognize(ink, context).await().candidates.firstOrNull()?.text.orEmpty()
                if (text.isNotBlank()) {
                    if (out.isNotEmpty()) out.append('\n')
                    out.append(text.trim())
                }
            }
            return out.toString()
        } finally {
            recognizer.close()
        }
    }

    /**
     * Groups strokes into written lines: a stroke joins the current line when it overlaps it
     * vertically, otherwise it starts a new one. Lines are returned top to bottom, strokes in the
     * order they were written.
     */
    private fun lines(strokes: List<Stroke>): List<List<Stroke>> {
        data class Line(var top: Float, var bottom: Float, val strokes: MutableList<Stroke>)
        val result = mutableListOf<Line>()
        for (s in strokes.filter { it.isNotEmpty() }) {
            val top = s.minOf { it.y }
            val bottom = s.maxOf { it.y }
            val mid = (top + bottom) / 2
            val line = result.firstOrNull { mid >= it.top - (it.bottom - it.top) * 0.25f && mid <= it.bottom + (it.bottom - it.top) * 0.25f }
            if (line != null) {
                line.top = minOf(line.top, top)
                line.bottom = maxOf(line.bottom, bottom)
                line.strokes += s
            } else {
                result += Line(top, bottom, mutableListOf(s))
            }
        }
        return result.sortedBy { it.top }.map { it.strokes }
    }
}
