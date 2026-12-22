package com.talegloss.app.ui.learn

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.talegloss.app.audio.Speed
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.talkStore: DataStore<Preferences> by preferencesDataStore("talk")

/** How the learner likes to talk with the tutor. */
data class TalkPrefs(
    val scenario: String = "restaurant",
    val correctionMode: String = "important",
    val speed: Speed = Speed.Normal,
    val handsFree: Boolean = true,
    val extraTime: Boolean = false,
    val captions: Boolean = true,
    val interruptByTalking: Boolean = true,
)

/** Keeps [TalkPrefs] on the phone, so they are chosen once. */
@Singleton
class TalkSettings internal constructor(private val store: DataStore<Preferences>) {
    @Inject constructor(@ApplicationContext context: Context) : this(context.talkStore)

    val prefs: Flow<TalkPrefs> = store.data.map(::read)

    suspend fun update(transform: (TalkPrefs) -> TalkPrefs) {
        store.edit {
            val next = transform(read(it))
            it[SCENARIO] = next.scenario
            it[CORRECTIONS] = next.correctionMode
            it[SPEED] = next.speed.wire
            it[HANDS_FREE] = next.handsFree
            it[EXTRA_TIME] = next.extraTime
            it[CAPTIONS] = next.captions
            it[TALK_OVER] = next.interruptByTalking
        }
    }

    private fun read(p: Preferences): TalkPrefs {
        val usual = TalkPrefs()
        return TalkPrefs(
            scenario = p[SCENARIO]?.takeIf { key -> SCENARIOS.any { it.key == key } } ?: usual.scenario,
            correctionMode = p[CORRECTIONS]?.takeIf { key -> CORRECTION_MODES.any { it.first == key } } ?: usual.correctionMode,
            speed = Speed.of(p[SPEED]) ?: usual.speed,
            handsFree = p[HANDS_FREE] ?: usual.handsFree,
            extraTime = p[EXTRA_TIME] ?: usual.extraTime,
            captions = p[CAPTIONS] ?: usual.captions,
            interruptByTalking = p[TALK_OVER] ?: usual.interruptByTalking,
        )
    }

    private companion object {
        val SCENARIO = stringPreferencesKey("scenario")
        val CORRECTIONS = stringPreferencesKey("corrections")
        val SPEED = stringPreferencesKey("speed")
        val HANDS_FREE = booleanPreferencesKey("hands_free")
        val EXTRA_TIME = booleanPreferencesKey("extra_time")
        val CAPTIONS = booleanPreferencesKey("captions")
        val TALK_OVER = booleanPreferencesKey("talk_over")
    }
}
