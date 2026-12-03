package com.talegloss.app.data

import com.talegloss.app.data.api.EntryDto
import com.talegloss.app.data.api.EntryInDto
import com.talegloss.app.data.api.EntrySummaryDto
import com.talegloss.app.data.api.EntryUpdateDto
import com.talegloss.app.data.api.MemoryDto
import com.talegloss.app.data.api.TagCountDto
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.serialization.json.JsonObject

@Singleton
class NotebookRepository @Inject constructor(private val account: AccountRepository) {
    private val _changes = MutableSharedFlow<Unit>(extraBufferCapacity = 4)

    /** Emits after an entry is created, changed or deleted, so open lists can refresh. */
    val changes: SharedFlow<Unit> = _changes

    suspend fun entries(kind: String? = null, tag: String? = null, query: String = ""): List<EntrySummaryDto> =
        account.request { notebook(account.currentLanguage(), kind, tag, query) }

    suspend fun tags(): List<TagCountDto> = account.request { notebookTags(account.currentLanguage()) }

    suspend fun create(kind: String, title: String, body: String, ink: JsonObject): EntryDto =
        account.request { createEntry(EntryInDto(kind = kind, language = account.currentLanguage(), title = title, body = body, ink = ink)) }
            .also { _changes.tryEmit(Unit) }

    suspend fun entry(id: String): EntryDto = account.request { entry(id) }

    suspend fun update(id: String, title: String? = null, body: String? = null, ink: JsonObject? = null, tags: List<String>? = null): EntryDto =
        account.request { updateEntry(id, EntryUpdateDto(title, body, ink, tags)) }.also { _changes.tryEmit(Unit) }

    suspend fun delete(id: String) = account.request { deleteEntry(id) }.also { _changes.tryEmit(Unit) }

    suspend fun check(id: String): EntryDto = account.request { checkEntry(id) }.also { _changes.tryEmit(Unit) }

    suspend fun studySheet(id: String): EntryDto = account.request { studySheet(id) }.also { _changes.tryEmit(Unit) }

    suspend fun memories(): List<MemoryDto> = account.request { memories(account.currentLanguage()) }

    suspend fun forget(id: String) = account.request { forget(id) }

    suspend fun forgetAll() = account.request { forgetAll(account.currentLanguage()) }
}
