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

/** Page colours for reading. System follows the app's light or dark theme. */
enum class ReaderTheme(val label: String) { System("Match app"), Light("White"), Sepia("Sepia"), Grey("Dusk"), Night("Black") }

data class ReaderPrefs(
    val fontScale: Float = 1f,
    val lineSpacing: Float = 1.6f,
    val theme: ReaderTheme = ReaderTheme.System,
    val serif: Boolean = true,
    val showTranslations: Boolean = false, // hidden by default
    val showImages: Boolean = true,
)

@Singleton
class ReaderSettings(private val store: DataStore<Preferences>) {
    @Inject constructor(@ApplicationContext context: Context) : this(context.readerStore)

    val prefs: Flow<ReaderPrefs> = store.data.map(::read)

    suspend fun update(transform: (ReaderPrefs) -> ReaderPrefs) {
        store.edit {
            val next = transform(read(it))
            it[FONT] = next.fontScale.coerceIn(0.8f, 1.8f)
            it[LINE] = next.lineSpacing.coerceIn(1.3f, 2.0f)
            it[THEME] = next.theme.name
            it[SERIF] = next.serif
            it[TRANSLATIONS] = next.showTranslations
            it[IMAGES] = next.showImages
        }
    }

    private fun read(p: Preferences) = ReaderPrefs(
        fontScale = p[FONT] ?: 1f,
        lineSpacing = p[LINE] ?: 1.6f,
        // "Paper" was the old name of the light page.
        theme = p[THEME]?.let { t -> if (t == "Paper") ReaderTheme.Light else runCatching { ReaderTheme.valueOf(t) }.getOrNull() } ?: ReaderTheme.System,
        serif = p[SERIF] ?: true,
        showTranslations = p[TRANSLATIONS] ?: false,
        showImages = p[IMAGES] ?: true,
    )

    private companion object {
        val FONT = floatPreferencesKey("font_scale")
        val LINE = floatPreferencesKey("line_spacing")
        val THEME = stringPreferencesKey("theme")
        val SERIF = booleanPreferencesKey("serif")
        val TRANSLATIONS = booleanPreferencesKey("show_translations")
        val IMAGES = booleanPreferencesKey("show_images")
    }
}
