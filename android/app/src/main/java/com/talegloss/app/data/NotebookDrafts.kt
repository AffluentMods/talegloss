package com.talegloss.app.data

import android.content.Context
import com.talegloss.app.data.api.ApiJson
import com.talegloss.app.ink.InkPage
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject

/** Writing the server hasn't confirmed yet. */
data class NotebookDraft(
    /** Names the draft; the entry's own id when it was opened from one. */
    val key: String,
    /** The entry on the server these changes belong to; null for a new one. */
    val entryId: String? = null,
    val kind: String = "journal",
    val language: String? = null,
    val title: String = "",
    val body: String = "",
    val ink: InkPage = InkPage(),
    val handwriting: Boolean = false,
    val savedAt: Long = 0,
) {
    val isBlank get() = title.isBlank() && body.isBlank() && ink.isEmpty

    fun sameWriting(o: NotebookDraft) = title == o.title && body == o.body && ink.strokes == o.ink.strokes
}

/**
 * Keeps unsaved notebook writing on the phone, so neither a lost connection nor the app being
 * closed loses it. Everything runs in the order it was asked for, off the main thread.
 */
@Singleton
class NotebookDrafts internal constructor(private val dir: File) {
    @Inject constructor(@ApplicationContext context: Context) : this(File(context.filesDir, "drafts"))

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val _changes = MutableStateFlow(0)

    /** Changes whenever a draft is kept or removed. */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    private val _saving = MutableStateFlow<Set<String>>(emptySet())

    /** Drafts being sent to the server right now, by key. */
    val saving: StateFlow<Set<String>> = _saving.asStateFlow()

    fun sending(key: String, on: Boolean) = _saving.update { if (on) it + key else it - key }

    /** Keeps [draft], replacing an earlier version. [owner] is the learner's username. */
    fun keep(owner: String?, draft: NotebookDraft): Job = scope.launch {
        try {
            dir.mkdirs()
            val temporary = File(dir, "${name(draft.key)}.tmp")
            temporary.writeText(ApiJson.encodeToString(DraftFile.serializer(), DraftFile(owner(owner), draft)))
            // Moved into place whole, so a draft is never left half written.
            Files.move(temporary.toPath(), file(draft.key).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            _changes.update { it + 1 }
        } catch (e: IOException) {
            // The phone is full. The writing is still on screen and is still sent on saving.
        }
    }

    /** Removes the draft, or only when it still holds the same writing as [saved]. */
    fun remove(key: String, saved: NotebookDraft? = null): Job = scope.launch {
        if (saved != null && read(file(key))?.draft()?.sameWriting(saved) == false) return@launch
        if (file(key).delete()) _changes.update { it + 1 }
    }

    /** The draft kept under [key], or the one with changes to the entry with that id. */
    suspend fun find(owner: String?, key: String): NotebookDraft? = scope.async {
        mine(owner).let { all -> all.firstOrNull { it.key == key } ?: all.firstOrNull { it.entryId == key } }
    }.await()

    /** Every draft of this learner, newest first. */
    suspend fun all(owner: String?): List<NotebookDraft> = scope.async { mine(owner) }.await()

    private fun mine(owner: String?): List<NotebookDraft> {
        val who = owner(owner)
        return dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty().mapNotNull(::read).filter { it.owner == who }.map { it.draft() }.sortedByDescending { it.savedAt }
    }

    /** Without a connection the learner isn't known yet: it is the last one who was. */
    private fun owner(known: String?): String {
        val last = File(dir, "owner")
        return try {
            val before = if (last.exists()) last.readText() else ""
            if (known == null || known == before) before else known.also { dir.mkdirs(); last.writeText(it) }
        } catch (e: IOException) {
            known.orEmpty()
        }
    }

    private fun file(key: String) = File(dir, "${name(key)}.json")
    private fun name(key: String) = key.filter { it.isLetterOrDigit() || it == '-' }

    private fun read(f: File): DraftFile? = try {
        if (f.exists()) ApiJson.decodeFromString(DraftFile.serializer(), f.readText()) else null
    } catch (e: IOException) {
        null
    } catch (e: SerializationException) {
        null
    }
}

@Serializable
private data class DraftFile(
    val owner: String,
    val key: String,
    @SerialName("entry_id") val entryId: String? = null,
    val kind: String,
    val language: String? = null,
    val title: String = "",
    val body: String = "",
    val ink: JsonObject = JsonObject(emptyMap()),
    val handwriting: Boolean = false,
    @SerialName("saved_at") val savedAt: Long = 0,
) {
    constructor(owner: String, d: NotebookDraft) : this(owner, d.key, d.entryId, d.kind, d.language, d.title, d.body, d.ink.toJson(), d.handwriting, d.savedAt)

    fun draft() = NotebookDraft(key, entryId, kind, language, title, body, InkPage.fromJson(ink), handwriting, savedAt)
}
