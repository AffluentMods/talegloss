package com.talegloss.app.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talegloss.app.data.AccountRepository
import com.talegloss.app.data.HouseholdRepository
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.normalizeServerUrl
import com.talegloss.app.data.httpCode
import com.talegloss.app.data.notOnThisServer
import com.talegloss.app.ui.theme.Languages
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

enum class AuthStep {
    Server,

    /** The first account on a new server. */
    Setup,

    /** Another account on a server someone else runs, with their invite. */
    Join,
    Languages,
    Login,
}

data class AuthState(
    val step: AuthStep = AuthStep.Server,
    val serverUrl: String = "",
    val clientCertAlias: String? = null,
    val username: String = "",
    val displayName: String = "",
    val password: String = "",
    /** The new password a second time. */
    val passwordAgain: String = "",
    val inviteCode: String = "",
    /** Creating an account with an invite, rather than the server's first one. */
    val joining: Boolean = false,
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
class AuthViewModel @Inject constructor(private val repo: AccountRepository, private val household: HouseholdRepository) : ViewModel() {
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
        when (it.step) {
            AuthStep.Languages -> it.copy(step = if (it.joining) AuthStep.Join else AuthStep.Setup, error = null)
            AuthStep.Join -> it.copy(step = AuthStep.Login, joining = false, password = "", passwordAgain = "", error = null)
            else -> it.copy(step = AuthStep.Server, password = "", passwordAgain = "", error = null)
        }
    }

    /** From signing in to creating an account with an invite. */
    fun join() = _state.update { it.copy(step = AuthStep.Join, joining = true, password = "", passwordAgain = "", error = null) }

    fun toggleLanguage(code: String) = _state.update {
        it.copy(languages = if (code in it.languages) it.languages - code else it.languages + code, error = null)
    }

    fun setLevel(code: String, level: String) = _state.update { it.copy(levels = it.levels + (code to level), error = null) }

    fun connect() = run {
        plainHttpProblem(_state.value.serverUrl)?.let { throw UserFacingException(it) }
        val needsSetup = repo.connect(_state.value.serverUrl)
        _state.update { it.copy(step = if (needsSetup) AuthStep.Setup else AuthStep.Login) }
    }

    fun submit() = run {
        val s = _state.value
        when (s.step) {
            AuthStep.Setup, AuthStep.Join -> {
                if (!Regex("[A-Za-z0-9_.-]{3,64}").matches(s.username.trim())) {
                    throw UserFacingException("Use at least 3 characters for the username: letters, digits, dots, dashes or underscores.")
                }
                passwordProblem(s.password, s.passwordAgain)?.let { throw UserFacingException(it) }
                if (s.joining && s.inviteCode.isBlank()) throw UserFacingException("Enter the invite code you were given.")
                if (!s.joining && s.setupCode.isBlank()) throw UserFacingException("Enter the setup code from the server log.")
                _state.update { it.copy(step = AuthStep.Languages) }
                return@run
            }
            AuthStep.Languages -> {
                if (s.languages.isEmpty()) throw UserFacingException("Pick at least one language to learn.")
                createAccount(s)
            }
            AuthStep.Login -> repo.login(s.username.trim(), s.password)
            AuthStep.Server -> Unit
        }
        _state.update { it.copy(password = "", passwordAgain = "") }
    }

    private suspend fun createAccount(s: AuthState) {
        val username = s.username.trim()
        val name = s.displayName.trim().ifEmpty { username }
        val levels = s.languages.associateWith { s.levels[it] ?: "A1" }
        try {
            if (s.joining) household.join(s.inviteCode, username, name, s.password, s.languages, levels)
            else repo.setup(username, name, s.password, s.languages, levels, s.setupCode)
        } catch (e: UserFacingException) {
            if (s.joining && e.notOnThisServer) throw UserFacingException("This server needs an update before it can take invites.", e)
            // A wrong code or a taken username is put right on the account step, so go back there with the message.
            if (e.httpCode in setOf(403, 409, 422)) _state.update { it.copy(step = if (s.joining) AuthStep.Join else AuthStep.Setup) }
            throw e
        }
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

/** Android only lets the app talk to a server over https; the emulator's own computer is the exception. */
internal fun plainHttpProblem(address: String): String? {
    val url = normalizeServerUrl(address).toHttpUrlOrNull() ?: return null
    if (url.isHttps || url.host in setOf("10.0.2.2", "localhost")) return null
    return "The address has to start with https://, so nobody on the way can read your password."
}
