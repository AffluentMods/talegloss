package com.talegloss.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talegloss.app.data.AccountRepository
import com.talegloss.app.data.SharedText
import com.talegloss.app.data.api.MeDto
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class AppViewModel @Inject constructor(
    private val repo: AccountRepository,
    shared: SharedText,
) : ViewModel() {
    /** null while the stored session is still loading. */
    val signedIn: StateFlow<Boolean?> = repo.session
        .map { it.signedIn }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val profile: StateFlow<MeDto?> = repo.profile

    val sharedText: StateFlow<String?> = shared.text

    init {
        // Load the learner as soon as there is a session.
        viewModelScope.launch {
            signedIn.collect { isSignedIn ->
                if (isSignedIn == true) {
                    runCatching { repo.me() }
                    runCatching { repo.languages() }
                }
            }
        }
    }
}
