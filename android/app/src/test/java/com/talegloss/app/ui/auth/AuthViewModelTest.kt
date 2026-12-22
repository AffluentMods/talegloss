package com.talegloss.app.ui.auth

import com.talegloss.app.data.HouseholdRepository
import com.talegloss.app.data.api.plainHttpProblem
import com.talegloss.app.ui.learn.MainThread
import com.talegloss.app.ui.learn.TestServer
import com.talegloss.app.ui.learn.eventually
import com.talegloss.app.ui.learn.onMain
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AuthViewModelTest {
    @get:Rule(order = 0) val main = MainThread()
    @get:Rule(order = 1) val server = TestServer()
    private val tokens = """{"access_token":"a2","refresh_token":"r2","expires_in":900}"""

    private fun screen(): AuthViewModel {
        runBlocking { server.store.clearTokens() }
        return onMain { AuthViewModel(server.account, HouseholdRepository(server.account, server.store)) }
    }

    private fun AuthViewModel.settle() = eventually { !state.value.busy }

    private fun AuthViewModel.fillJoin(code: String = "ABCD-EFGH-JKMN") = onMain {
        join()
        edit { copy(username = "robin", password = "a long password", passwordAgain = "a long password", inviteCode = code) }
        submit()
    }

    @Test fun `an address without encryption is refused with a reason`() {
        assertNotNull(plainHttpProblem("http://talegloss.example"))
        assertNull(plainHttpProblem("https://talegloss.example"))
        assertNull(plainHttpProblem("talegloss.example"))
        assertNull(plainHttpProblem("http://10.0.2.2:8000"))
        val vm = screen()
        onMain { vm.edit { copy(serverUrl = "http://talegloss.example") }; vm.connect() }
        vm.settle()
        assertTrue("https://" in vm.state.value.error!!)
        assertEquals(AuthStep.Server, vm.state.value.step)
    }

    @Test fun `two different passwords are caught before anything is sent`() {
        val vm = screen()
        onMain {
            vm.join()
            vm.edit { copy(username = "robin", password = "a long password", passwordAgain = "a long passwort", inviteCode = "X") }
            vm.submit()
        }
        vm.settle()
        assertEquals(AuthStep.Join, vm.state.value.step)
        assertEquals("The two passwords aren't the same.", vm.state.value.error)
    }

    @Test fun `an invite creates an account and signs in`() {
        server.on("POST /api/auth/join", tokens, 201)
        val vm = screen()
        vm.fillJoin()
        eventually { vm.state.value.step == AuthStep.Languages && !vm.state.value.busy }
        onMain { vm.toggleLanguage("es-MX"); vm.submit() }
        eventually { runBlocking { server.store.current() }.refreshToken == "r2" }
        val sent = server.bodies("POST /api/auth/join").single()
        assertTrue("\"invite_code\":\"ABCD-EFGH-JKMN\"" in sent && "\"es-MX\":\"A1\"" in sent)
        vm.settle()
        assertEquals("", vm.state.value.password)
    }

    @Test fun `a wrong invite goes back to where it was typed`() {
        server.on("POST /api/auth/join", """{"detail":"This invite code is wrong, used or expired. Ask for a new one."}""", 403)
        val vm = screen()
        vm.fillJoin()
        eventually { vm.state.value.step == AuthStep.Languages && !vm.state.value.busy }
        onMain { vm.toggleLanguage("es-MX"); vm.submit() }
        eventually { vm.state.value.error != null }
        assertEquals(AuthStep.Join, vm.state.value.step)
        assertEquals("a long password", vm.state.value.password)
        onMain { vm.back() }
        assertEquals(AuthStep.Login, vm.state.value.step)
        assertEquals("", vm.state.value.password)
    }
}
