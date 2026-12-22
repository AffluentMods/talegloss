package com.talegloss.app.data

import android.os.Build
import com.talegloss.app.data.api.DeviceSessionDto
import com.talegloss.app.data.api.HouseholdDto
import com.talegloss.app.data.api.InviteDto
import com.talegloss.app.data.api.JoinRequestDto
import com.talegloss.app.data.api.MeDto
import com.talegloss.app.data.api.MemberBudgetDto
import com.talegloss.app.data.api.PasswordChangeDto
import com.talegloss.app.data.api.PreferencesUpdateDto
import com.talegloss.app.data.session.SessionStore
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** The learner's own account on the server and the people it is shared with. */
@Singleton
class HouseholdRepository @Inject constructor(private val account: AccountRepository, private val store: SessionStore) {

    suspend fun devices(): List<DeviceSessionDto> = account.request { deviceSessions() }
    suspend fun signOut(deviceId: String) = account.request { endDeviceSession(deviceId) }
    suspend fun signOutOthers() = account.request { endOtherSessions() }

    /** Every other device is signed out. This one gets new keys, which mustn't be lost on the way. */
    suspend fun changePassword(current: String, new: String) = withContext(NonCancellable) {
        val t = account.request { changePassword(PasswordChangeDto(current, new)) }
        store.setTokens(t.accessToken, t.refreshToken)
    }

    /** Creates an account with an invite from the server's owner, and signs in to it. */
    suspend fun join(code: String, username: String, displayName: String, password: String, languages: List<String>, levels: Map<String, String>) {
        val device = "${Build.MANUFACTURER} ${Build.MODEL}".take(100)
        val t = account.request { join(JoinRequestDto(code.trim(), username, password, displayName, device, languages, levels)) }
        store.setTokens(t.accessToken, t.refreshToken)
    }

    suspend fun household(): HouseholdDto = account.request { household() }
    suspend fun invite(): InviteDto = account.request { invite() }
    suspend fun setMemberBudget(memberId: String, usd: String) = account.request { updateMember(memberId, MemberBudgetDto(usd)) }

    suspend fun setDailyGoal(points: Int): MeDto {
        account.request { updatePreferences(PreferencesUpdateDto(dailyGoal = points)) }
        return account.me()
    }
}
