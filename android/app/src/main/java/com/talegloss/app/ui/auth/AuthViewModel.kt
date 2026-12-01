package com.talegloss.app.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talegloss.app.data.AccountRepository
import com.talegloss.app.data.UserFacingException
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AuthStep { Server, Setup, Login }

data class AuthState(
    val step: AuthStep = AuthStep.Server,
    val serverUrl: String = "https://talegloss.home.lan",
    val username: String = "",
    val displayName: String = "",
    val password: String = "",
    val busy: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class AuthViewModel @Inject constructor(private val repo: AccountRepository) : ViewModel() {
    private val _state = MutableStateFlow(AuthState())
    val state: StateFlow<AuthState> = _state

    init {
        viewModelScope.launch {
            repo.session.collect { s ->
                if (s.serverUrl != null && _state.value.step == AuthStep.Server) {
                    _state.update { it.copy(serverUrl = s.serverUrl.trimEnd('/')) }
                }
            }
        }
    }

    fun edit(transform: AuthState.() -> AuthState) = _state.update { it.transform().copy(error = null) }

    fun back() = _state.update { it.copy(step = AuthStep.Server, password = "", error = null) }

    fun connect() = run {
        val needsSetup = repo.connect(_state.value.serverUrl)
        _state.update { it.copy(step = if (needsSetup) AuthStep.Setup else AuthStep.Login) }
    }

    fun submit() = run {
        val s = _state.value
        when (s.step) {
            AuthStep.Setup -> {
                if (s.password.length < 12) throw UserFacingException("Use at least 12 characters for the password.")
                repo.setup(s.username.trim(), s.displayName.trim().ifEmpty { s.username.trim() }, s.password)
            }
            AuthStep.Login -> repo.login(s.username.trim(), s.password)
            AuthStep.Server -> Unit
        }
        _state.update { it.copy(password = "") }
    }

    private fun run(block: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: UserFacingException) {
                _state.update { it.copy(error = e.message) }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }
}
