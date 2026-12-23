package com.talegloss.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talegloss.app.data.AccountRepository
import com.talegloss.app.audio.Playback
import com.talegloss.app.audio.PlayerState
import com.talegloss.app.data.AppLink
import com.talegloss.app.data.AppLinks
import com.talegloss.app.data.Outbox
import com.talegloss.app.data.SharedText
import com.talegloss.app.data.api.language
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class AppViewModel @Inject constructor(
    private val repo: AccountRepository,
    shared: SharedText,
    private val links: AppLinks,
    private val playback: Playback,
    private val outbox: Outbox,
) : ViewModel() {
    private val _language = MutableStateFlow<String?>(null)

    /** The language whose color the app wears. */
    val language: StateFlow<String?> = _language

    /** null while the stored session is still loading. */
    val signedIn: StateFlow<Boolean?> = repo.session
        .map { session ->
            // Read before the first screen shows, so it opens in the language's color.
            if (!session.signedIn) _language.value = null
            else if (_language.value == null) _language.value = repo.lastLanguage()
            session.signedIn
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val sharedText: StateFlow<String?> = shared.text

    /** A tap on the widget, the reminder or the player's notification, waiting to be followed. */
    val link: StateFlow<AppLink?> = links.link
    val player: StateFlow<PlayerState> = playback.state

    fun linkFollowed() = links.consume()
    fun togglePlay() = if (player.value.playing) playback.pause() else playback.resume()
    fun stopPlaying() = playback.stop()

    init {
        viewModelScope.launch { repo.profile.filterNotNull().collect { _language.value = it.language } }
        // Load the learner as soon as there is a session.
        viewModelScope.launch {
            signedIn.collect { isSignedIn ->
                // Also when the server ended the session: narration belongs to the account.
                if (isSignedIn == false) playback.stop()
                if (isSignedIn == true) {
                    runCatching { repo.me() }
                    // What couldn't be sent last time goes first.
                    launch { outbox.flush() }
                    runCatching { repo.languages() }
                }
            }
        }
    }
}
