package com.talegloss.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talegloss.app.data.AccountRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** null while the stored session is still loading. */
@HiltViewModel
class AppViewModel @Inject constructor(repo: AccountRepository) : ViewModel() {
    val signedIn: StateFlow<Boolean?> = repo.session
        .map { it.signedIn }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
}
