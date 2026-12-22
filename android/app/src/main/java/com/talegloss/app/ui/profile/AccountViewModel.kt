package com.talegloss.app.ui.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talegloss.app.data.HouseholdRepository
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.DeviceSessionDto
import com.talegloss.app.data.api.HouseholdDto
import com.talegloss.app.data.api.InviteDto
import com.talegloss.app.data.api.MemberDto
import com.talegloss.app.data.notOnThisServer
import com.talegloss.app.ui.auth.passwordProblem
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What is open over the profile. */
enum class AccountPanel { Password, Devices, Household }

data class AccountState(
    /** Null while unknown, and for good on a server too old to list devices. */
    val devices: List<DeviceSessionDto>? = null,
    /** Null while unknown, and for good on a server for one person only. */
    val household: HouseholdDto? = null,
    val open: AccountPanel? = null,
    val busy: Boolean = false,
    /** Why the last thing tried in the open panel didn't work. */
    val error: String? = null,
    val currentPassword: String = "",
    val newPassword: String = "",
    val newPasswordAgain: String = "",
    val passwordChanged: Boolean = false,
    /** An invite just made. The server shows it only this once. */
    val invite: InviteDto? = null,
)

/** The account itself: password, devices, and the people sharing the server. */
@HiltViewModel
class AccountViewModel @Inject constructor(private val repo: HouseholdRepository) : ViewModel() {
    private val _state = MutableStateFlow(AccountState())
    val state: StateFlow<AccountState> = _state

    init {
        load()
    }

    /** Finds out what this server can do. What it can't, or can't say right now, isn't offered. */
    fun load() {
        viewModelScope.launch { quietly { repo.devices().let { d -> _state.update { it.copy(devices = d) } } } }
        viewModelScope.launch { quietly { repo.household().let { h -> _state.update { it.copy(household = h) } } } }
    }

    private suspend fun quietly(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: UserFacingException) {
            // The rows stay hidden; the profile itself says when the server can't be reached.
        }
    }

    fun open(panel: AccountPanel) {
        _state.update { it.copy(open = panel, error = null, passwordChanged = false, invite = null) }
        if (panel != AccountPanel.Password) load()
    }

    fun close() = _state.update { it.copy(open = null, error = null, currentPassword = "", newPassword = "", newPasswordAgain = "", passwordChanged = false, invite = null) }

    fun edit(change: AccountState.() -> AccountState) = _state.update { it.change().copy(error = null) }

    fun changePassword() {
        val s = _state.value
        val problem = if (s.currentPassword.isEmpty()) "Enter your current password." else passwordProblem(s.newPassword, s.newPasswordAgain)
        if (problem != null) {
            _state.update { it.copy(error = problem) }
            return
        }
        change {
            repo.changePassword(s.currentPassword, s.newPassword)
            _state.update { it.copy(passwordChanged = true, currentPassword = "", newPassword = "", newPasswordAgain = "") }
        }
    }

    fun signOut(device: DeviceSessionDto) = change {
        repo.signOut(device.id)
        _state.update { it.copy(devices = it.devices?.filterNot { d -> d.id == device.id }) }
    }

    fun signOutOthers() = change {
        repo.signOutOthers()
        _state.update { it.copy(devices = it.devices?.filter { d -> d.current }) }
    }

    fun invite() = change { repo.invite().let { i -> _state.update { it.copy(invite = i) } } }

    fun setMemberBudget(member: MemberDto, usd: String) = change {
        repo.setMemberBudget(member.id, usd)
        repo.household().let { h -> _state.update { it.copy(household = h) } }
    }

    private fun change(block: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: UserFacingException) {
                _state.update { it.copy(error = if (e.notOnThisServer) "Your server needs an update before it can do this." else e.message) }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }
}
