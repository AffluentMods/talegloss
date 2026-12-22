package com.talegloss.app.ui.profile

import com.talegloss.app.data.HouseholdRepository
import com.talegloss.app.ui.learn.MainThread
import com.talegloss.app.ui.learn.TestServer
import com.talegloss.app.ui.learn.eventually
import com.talegloss.app.ui.learn.onMain
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AccountViewModelTest {
    @get:Rule(order = 0) val main = MainThread()
    @get:Rule(order = 1) val server = TestServer()
    private val repo get() = HouseholdRepository(server.account, server.store)

    private fun device(id: String, current: Boolean) = """{"id":"$id","device_name":"$id","created_at":"2026-01-01T00:00:00Z","last_used_at":"2026-01-01T00:00:00Z","current":$current}"""

    private fun account() = onMain { AccountViewModel(repo) }

    @Test fun `an older server offers none of it`() {
        val vm = account()
        eventually { server.count("GET /api/household") == 1 && server.count("GET /api/auth/sessions") == 1 }
        Thread.sleep(100)
        assertNull(vm.state.value.devices)
        assertNull(vm.state.value.household)
        assertNull(vm.state.value.error)
    }

    @Test fun `a new password keeps this phone signed in with its new keys`() {
        server.on("POST /api/auth/password", """{"access_token":"a2","refresh_token":"r2","expires_in":900}""")
        val vm = account()
        onMain {
            vm.open(AccountPanel.Password)
            vm.edit { copy(currentPassword = "the old password", newPassword = "the new password", newPasswordAgain = "the new password") }
            vm.changePassword()
        }
        eventually { vm.state.value.passwordChanged }
        assertEquals("r2", runBlocking { server.store.current() }.refreshToken)
        assertEquals("", vm.state.value.newPassword)
    }

    @Test fun `a wrong current password says so and keeps what was typed`() {
        server.on("POST /api/auth/password", """{"detail":"The current password is wrong."}""", 403)
        val vm = account()
        onMain {
            vm.edit { copy(currentPassword = "nope", newPassword = "the new password", newPasswordAgain = "the new password") }
            vm.changePassword()
        }
        eventually { vm.state.value.error == "The current password is wrong." }
        assertEquals("the new password", vm.state.value.newPassword)
        assertEquals("refresh", runBlocking { server.store.current() }.refreshToken)
    }

    @Test fun `signing out a device takes it off the list`() {
        server.on("GET /api/auth/sessions", "[${device("phone", true)},${device("tablet", false)}]")
        server.answer("DELETE /api/auth/sessions/tablet") { mockwebserver3.MockResponse.Builder().code(204).build() }
        val vm = account()
        eventually { vm.state.value.devices?.size == 2 }
        onMain { vm.signOut(vm.state.value.devices!![1]) }
        eventually { vm.state.value.devices?.size == 1 }
        assertTrue(vm.state.value.devices!!.single().current)
    }

    @Test fun `the owner invites and sets a budget`() {
        val member = """{"id":"m1","username":"robin","display_name":"Robin","is_owner":false,"monthly_budget_usd":"20","month_cost_usd":"1.5"}"""
        server.on("GET /api/household", """{"members":[$member],"server_budget_usd":null,"server_month_cost_usd":"1.5"}""")
        server.on("POST /api/household/invites", """{"code":"ABCD-EFGH-JKMN","expires_at":"2026-01-08T00:00:00Z"}""", 201)
        server.on("PUT /api/household/members/m1", member)
        val vm = account()
        eventually { vm.state.value.household != null }
        onMain { vm.open(AccountPanel.Household); vm.invite() }
        eventually { vm.state.value.invite?.code == "ABCD-EFGH-JKMN" && !vm.state.value.busy }
        onMain { vm.setMemberBudget(vm.state.value.household!!.members.single(), "35") }
        eventually { server.count("PUT /api/household/members/m1") == 1 && !vm.state.value.busy }
        assertEquals("""{"monthly_budget_usd":"35"}""", server.bodies("PUT /api/household/members/m1").single())
        assertNull(vm.state.value.error)
        onMain { vm.close() }
        assertNull(vm.state.value.invite)
    }

    @Test fun `a daily goal reaches the server and the profile`() {
        server.on("PUT /api/me/preferences", TestServer.me("es-MX", ""","daily_goal":50"""))
        server.on("GET /api/me", TestServer.me("es-MX", ""","daily_goal":50"""))
        assertEquals(50, onMain { repo.setDailyGoal(50) }.dailyGoal)
        assertEquals("""{"daily_goal":50}""", server.bodies("PUT /api/me/preferences").single())
        assertEquals(50, server.account.profile.value?.dailyGoal)
    }

    @Test fun `only whole dollar amounts the server takes are accepted`() {
        assertEquals("25", budgetAmount(" 25 "))
        listOf("", "-1", "2.5", "10001", "ten").forEach { assertNull(budgetAmount(it)) }
    }
}
