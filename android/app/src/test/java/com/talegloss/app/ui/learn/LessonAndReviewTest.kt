package com.talegloss.app.ui.learn

import com.talegloss.app.data.LearningRepository
import com.talegloss.app.ui.LessonRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LessonAndReviewTest {
    @get:Rule(order = 0) val main = MainThread()
    @get:Rule(order = 1) val server = TestServer()
    private val repo get() = LearningRepository(server.account, server.offline)
    private val lessonPath = "GET /api/lessons/es-MX/A1/0/0"

    private fun exercise(type: String, answer: String) = """{"type":"$type","instruction":"i","target":"$answer","english":"e","answer":"$answer"}"""
    private fun lessonJson(vararg exercises: String) =
        """{"id":"l1","language":"es-MX","level":"A1","unit_index":0,"lesson_index":0,"content":{"title":"T","exercises":[${exercises.joinToString()}]}}"""

    private fun open() = onMain { LessonViewModel(LessonRoute("es-MX", "A1", 0, 0), repo, server.outbox(), SilentSpeaker()) }

    private fun lesson(vararg exercises: String): LessonViewModel {
        server.on(lessonPath, lessonJson(*exercises))
        val vm = open()
        eventually { vm.state.value.lesson != null }
        onMain { vm.start() }
        return vm
    }

    @Test fun `an answer that cannot be checked is not counted as wrong`() {
        server.on("POST /api/lessons/l1/check", """{"detail":"Down"}""", 503)
        val vm = lesson(exercise("type_translation", "Hola"))
        onMain { vm.submit("Buenas") }
        eventually { vm.state.value.unchecked == "Buenas" }
        assertNull(vm.state.value.feedback)
        server.on("POST /api/lessons/l1/check", """{"correct":true,"feedback":"Fine too"}""")
        onMain { vm.recheck() }
        eventually { vm.state.value.feedback?.correct == true }
        assertEquals(1, vm.state.value.correct)
    }

    @Test fun `listening exercises left out do not count`() {
        server.on("POST /api/lessons/l1/complete", """{"xp":10,"best_score":1.0}""")
        val vm = lesson(exercise("listen_type", "Sol"), exercise("multiple_choice", "Luna"), exercise("listen_type", "Mar"))
        onMain { vm.cantListen() }
        assertEquals(1, vm.state.value.index)
        onMain { vm.submit("Luna"); vm.next() }
        eventually { vm.state.value.xp == 10 }
        assertEquals(2, vm.state.value.skipped)
        assertEquals("""{"correct":1,"total":1}""", server.bodies("POST /api/lessons/l1/complete").single())
    }

    @Test fun `a finished lesson the server did not get says so`() {
        server.on("POST /api/lessons/l1/complete", "{}", 503)
        val vm = lesson(exercise("multiple_choice", "Luna"))
        onMain { vm.submit("Luna"); vm.next() }
        eventually { vm.state.value.notSaved }
        assertTrue(vm.state.value.finished)
    }

    @Test fun `a lesson that failed to load can be loaded again`() {
        server.on(lessonPath, "{}", 500)
        val vm = open()
        eventually { vm.state.value.error != null && !vm.state.value.loading }
        server.on(lessonPath, lessonJson())
        onMain { vm.load() }
        eventually { vm.state.value.lesson != null }
        assertNull(vm.state.value.error)
    }

    @Test fun `an older server hides writing a lesson again`() {
        val vm = lesson(exercise("multiple_choice", "Luna"))
        onMain { vm.regenerate() }
        eventually { !vm.state.value.canRegenerate }
        assertTrue(vm.state.value.lesson != null)
    }

    private fun card(id: String) = """{"id":"$id","language":"es-MX","term":"$id","state":"review"}"""
    private fun queue(ahead: Boolean, vararg ids: String) = """{"cards":[${ids.joinToString { card(it) }}],"due_total":0,"new_available":0,"ahead":$ahead}"""
    private fun review(): ReviewViewModel {
        val vm = onMain { ReviewViewModel(repo, server.outbox(), SilentSpeaker(), server.account) }
        eventually { !vm.state.value.loading }
        return vm
    }

    @Test fun `every rating carries an id, and undo takes that one back`() {
        server.on("GET /api/review", queue(false, "uno", "dos"))
        server.on("POST /api/review/uno", """{"due_at":"2026-01-01T00:00:00Z","state":"review"}""")
        server.on("POST /api/review/undo", card("uno"))
        val vm = review()
        onMain { vm.reveal(); vm.rate(1) }
        assertEquals("dos", vm.state.value.current?.id)
        eventually { server.count("POST /api/review/uno") == 1 }
        val id = Regex("\"client_id\":\"([^\"]+)\"").find(server.bodies("POST /api/review/uno").single())!!.groupValues[1]
        onMain { vm.undo() }
        eventually { vm.state.value.current?.id == "uno" }
        assertTrue(id in server.bodies("POST /api/review/undo").single())
        assertEquals(2, vm.state.value.cards.size)
        assertEquals(0, vm.state.value.reviewed)
        assertTrue(vm.state.value.revealed)
    }

    @Test fun `with nothing due the next cards are offered`() {
        server.answer("GET /api/review") { TestServer.json(if ("ahead=true" in it.target) queue(true, "tres") else queue(false)) }
        val vm = review()
        assertTrue(vm.state.value.ahead)
        assertEquals("tres", vm.state.value.current?.id)
    }

    @Test fun `an older server that ignores practising ahead shows an empty queue`() {
        server.on("GET /api/review", queue(false))
        val vm = review()
        assertTrue(vm.state.value.done)
        assertFalse(vm.state.value.ahead)
    }

    @Test fun `without a connection the cards from last time are there, and undo still works`() {
        server.on("GET /api/review", queue(false, "uno", "dos"))
        review()
        server.on("GET /api/review", "{}", 503)
        server.on("POST /api/review/uno", "{}", 503)
        server.on("POST /api/review/undo", "{}", 503)
        val vm = review()
        assertEquals("uno", vm.state.value.current?.id)
        onMain { vm.reveal(); vm.rate(3) }
        eventually { vm.pending.value == 1 && server.count("POST /api/review/uno") > 0 }
        assertEquals(listOf("dos"), review().state.value.cards.map { it.id })
        onMain { vm.undo() }
        eventually { vm.state.value.current?.id == "uno" }
        assertEquals(0, vm.pending.value)
        assertEquals(listOf("uno", "dos"), review().state.value.cards.map { it.id })
    }
}
