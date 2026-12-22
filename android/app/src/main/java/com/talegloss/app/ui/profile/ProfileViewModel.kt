package com.talegloss.app.ui.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talegloss.app.data.AccountRepository
import com.talegloss.app.data.HouseholdRepository
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.LanguageInfoDto
import com.talegloss.app.data.api.MeDto
import com.talegloss.app.data.api.UsageDto
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ProfileState(
    val loading: Boolean = true,
    val me: MeDto? = null,
    val languages: List<LanguageInfoDto> = emptyList(),
    val usage: UsageDto? = null,
    val serverUrl: String? = null,
    val clientCertAlias: String? = null,
    val error: String? = null,
    /** The language just removed and whether it was current, while Undo is offered. */
    val removed: Pair<String, Boolean>? = null,
)

@HiltViewModel
class ProfileViewModel @Inject constructor(private val repo: AccountRepository, private val household: HouseholdRepository) : ViewModel() {
    private val _state = MutableStateFlow(ProfileState())
    val state: StateFlow<ProfileState> = _state

    init {
        viewModelScope.launch {
            repo.session.collect { s ->
                _state.update { it.copy(serverUrl = s.serverUrl, clientCertAlias = s.clientCertAlias) }
            }
        }
        viewModelScope.launch {
            repo.profile.collect { me ->
                if (me != null) _state.update { it.copy(me = me) }
            }
        }
        refresh()
    }

    fun refresh() = launch {
        coroutineScope {
            val me = async { repo.me() }
            val langs = async { runCatching { repo.languages() }.getOrNull() }
            val usage = async { runCatching { repo.usage() }.getOrNull() }
            val m = me.await()
            val l = langs.await()
            val u = usage.await()
            _state.update { it.copy(me = m, languages = l ?: it.languages, usage = u ?: it.usage) }
        }
    }

    fun setLevel(code: String, level: String) = launch {
        val me = repo.setLevel(code, level)
        _state.update { it.copy(me = me) }
    }

    fun setCurrent(code: String) = launch {
        val me = repo.setCurrentLanguage(code)
        _state.update { it.copy(me = me) }
    }

    fun setDailyGoal(points: Int) = launch { household.setDailyGoal(points) }

    fun setBudget(usd: String) = launch {
        repo.setBudget(usd)
        val usage = repo.usage()
        _state.update { it.copy(usage = usage) }
    }

    fun remove(code: String) = launch {
        val wasCurrent = _state.value.me?.currentLanguage == code
        val me = repo.removeLanguage(code)
        _state.update { it.copy(me = me, removed = code to wasCurrent) }
    }

    fun undoRemove() {
        val (code, wasCurrent) = _state.value.removed ?: return
        _state.update { it.copy(removed = null) }
        launch { _state.update { it.copy(me = repo.restoreLanguage(code, wasCurrent)) } }
    }

    fun clearRemoved() = _state.update { it.copy(removed = null) }

    fun setClientCertAlias(alias: String?) {
        viewModelScope.launch {
            repo.setClientCertAlias(alias)
            _state.update { it.copy(clientCertAlias = alias) }
            refresh()
        }
    }

    fun signOut() = viewModelScope.launch { repo.logout() }

    private fun launch(block: suspend () -> Unit) {
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: UserFacingException) {
                _state.update { it.copy(error = e.message) }
            } finally {
                _state.update { it.copy(loading = false) }
            }
        }
    }
}
