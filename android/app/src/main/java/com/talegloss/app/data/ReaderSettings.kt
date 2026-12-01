package com.talegloss.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.readerStore: DataStore<Preferences> by preferencesDataStore("reader")

enum class ReaderTheme { Paper, Sepia, Night, System }

data class ReaderPrefs(
    val fontScale: Float = 1f,
    val lineSpacing: Float = 1.55f,
    val theme: ReaderTheme = ReaderTheme.System,
    val showTranslations: Boolean = false, // hidden by default
    val showImages: Boolean = true,
)

@Singleton
class ReaderSettings @Inject constructor(@ApplicationContext context: Context) {
    private val store = context.readerStore

    val prefs: Flow<ReaderPrefs> = store.data.map {
        ReaderPrefs(
            fontScale = it[FONT] ?: 1f,
            lineSpacing = it[LINE] ?: 1.55f,
            theme = it[THEME]?.let { t -> runCatching { ReaderTheme.valueOf(t) }.getOrNull() } ?: ReaderTheme.System,
            showTranslations = it[TRANSLATIONS] ?: false,
            showImages = it[IMAGES] ?: true,
        )
    }

    suspend fun update(transform: (ReaderPrefs) -> ReaderPrefs) {
        store.edit {
            val current = ReaderPrefs(
                fontScale = it[FONT] ?: 1f,
                lineSpacing = it[LINE] ?: 1.55f,
                theme = it[THEME]?.let { t -> runCatching { ReaderTheme.valueOf(t) }.getOrNull() } ?: ReaderTheme.System,
                showTranslations = it[TRANSLATIONS] ?: false,
                showImages = it[IMAGES] ?: true,
            )
            val next = transform(current)
            it[FONT] = next.fontScale.coerceIn(0.8f, 1.8f)
            it[LINE] = next.lineSpacing.coerceIn(1.2f, 2.0f)
            it[THEME] = next.theme.name
            it[TRANSLATIONS] = next.showTranslations
            it[IMAGES] = next.showImages
        }
    }

    private companion object {
        val FONT = floatPreferencesKey("font_scale")
        val LINE = floatPreferencesKey("line_spacing")
        val THEME = stringPreferencesKey("theme")
        val TRANSLATIONS = booleanPreferencesKey("show_translations")
        val IMAGES = booleanPreferencesKey("show_images")
    }
}
