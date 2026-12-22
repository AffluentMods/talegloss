package com.talegloss.app.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talegloss.app.data.AccountRepository
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.ui.theme.Languages
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import retrofit2.HttpException

enum class AuthStep { Server, Setup, Languages, Login }

data class AuthState(
    val step: AuthStep = AuthStep.Server,
    val serverUrl: String = "",
    val clientCertAlias: String? = null,
    val username: String = "",
    val displayName: String = "",
    val password: String = "",
    /** One-time code from the server log, needed only to create the first account. */
    val setupCode: String = "",
    /** Languages to learn, in the order picked; the first becomes the current one. */
    val languages: List<String> = emptyList(),
    /** The starting level of each picked language. */
    val levels: Map<String, String> = emptyMap(),
    val busy: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class AuthViewModel @Inject constructor(private val repo: AccountRepository) : ViewModel() {
    private val _state = MutableStateFlow(AuthState())
    val state: StateFlow<AuthState> = _state

    private var wasSignedIn: Boolean? = null

    init {
        viewModelScope.launch {
            repo.session.collect { s ->
                val signedOutTransition = wasSignedIn == true && !s.signedIn
                wasSignedIn = s.signedIn
                _state.update {
                    if (signedOutTransition) {
                        AuthState(
                            serverUrl = s.serverUrl?.trimEnd('/') ?: it.serverUrl,
                            clientCertAlias = s.clientCertAlias,
                        )
                    } else {
                        it.copy(
                            serverUrl = if (it.serverUrl.isBlank() && s.serverUrl != null) s.serverUrl.trimEnd('/') else it.serverUrl,
                            clientCertAlias = s.clientCertAlias,
                        )
                    }
                }
            }
        }
    }

    fun edit(transform: AuthState.() -> AuthState) = _state.update { it.transform().copy(error = null) }

    fun setClientCertAlias(alias: String?) {
        viewModelScope.launch {
            repo.setClientCertAlias(alias)
            _state.update { it.copy(clientCertAlias = alias, error = null) }
        }
    }

    fun back() = _state.update {
        if (it.step == AuthStep.Languages) it.copy(step = AuthStep.Setup, error = null)
        else it.copy(step = AuthStep.Server, password = "", error = null)
    }

    fun toggleLanguage(code: String) = _state.update {
        it.copy(languages = if (code in it.languages) it.languages - code else it.languages + code, error = null)
    }

    fun setLevel(code: String, level: String) = _state.update { it.copy(levels = it.levels + (code to level), error = null) }

    fun connect() = run {
        val needsSetup = repo.connect(_state.value.serverUrl)
        _state.update { it.copy(step = if (needsSetup) AuthStep.Setup else AuthStep.Login) }
    }

    fun submit() = run {
        val s = _state.value
        when (s.step) {
            AuthStep.Setup -> {
                if (s.username.trim().length < 3) throw UserFacingException("Use at least 3 characters for the username.")
                if (s.password.length < 12) throw UserFacingException("Use at least 12 characters for the password.")
                if (s.setupCode.isBlank()) throw UserFacingException("Enter the setup code from the server log.")
                _state.update { it.copy(step = AuthStep.Languages) }
                return@run
            }
            AuthStep.Languages -> {
                if (s.languages.isEmpty()) throw UserFacingException("Pick at least one language to learn.")
                try {
                    repo.setup(s.username.trim(), s.displayName.trim().ifEmpty { s.username.trim() }, s.password, s.languages, s.languages.associateWith { s.levels[it] ?: "A1" }, s.setupCode)
                } catch (e: UserFacingException) {
                    // A wrong code is fixed on the account step, so go back there with the message.
                    if ((e.cause as? HttpException)?.code() == 403) _state.update { it.copy(step = AuthStep.Setup) }
                    throw e
                }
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
