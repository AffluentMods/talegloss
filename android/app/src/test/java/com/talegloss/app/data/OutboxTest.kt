package com.talegloss.app.data

import com.talegloss.app.TestApp
import com.talegloss.app.data.api.CompleteInDto
import com.talegloss.app.data.api.ProgressInDto
import com.talegloss.app.data.api.RatingInDto
import com.talegloss.app.eventually
import com.talegloss.app.until
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OutboxTest {
    private val t = TestApp()

    @After fun close() = t.close()

    @Test fun workDoneOfflineSurvivesTheAppBeingClosed() = runBlocking {
        t.down = true
        val process = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val first = t.newOutbox(process)
        first.rating("card", RatingInDto(3))
        first.activity(40, 60)
        first.progress("b", ProgressInDto(1, "s", 0.4f))
        assertFalse(first.flush())
        assertEquals(3, first.pending.value)
        process.coroutineContext.job.cancelAndJoin()
        assertTrue("Android was asked to finish it", t.scheduled > 0)

        t.down = false
        t.on("POST /api/review/card") { """{"state":"review","due_at":"","interval_days":1.0}""" }
        t.on("POST /api/activity") { "{}" }
        t.on("PUT /api/books/b/progress") { TestApp.place(1, "s", 0.4) }
        val reopened = t.newOutbox()
        assertTrue(reopened.flush())
        assertEquals(1, t.sent("POST /api/review/card").size)
        assertEquals("""{"words_read":40,"seconds_listened":60}""", t.sent("POST /api/activity").single().body)
        assertEquals(1, t.sent("PUT /api/books/b/progress").size)
        assertEquals(0, t.newOutbox().pending.until { it == 0 })
    }

    @Test fun whatTheServerRefusesForGoodIsNotSentForever() = runBlocking {
        t.on("POST /api/review/gone", 404) { """{"detail":"No such card"}""" }
        t.outbox.rating("gone", RatingInDto(3))
        assertTrue(t.outbox.flush())
        assertEquals(0, t.outbox.pending.value)
        assertEquals(1, t.sent("POST /api/review/gone").size)
    }

    @Test fun aServerErrorIsTriedAgain() = runBlocking {
        t.on("POST /api/review/c", 503) { """{"detail":"busy"}""" }
        t.outbox.rating("c", RatingInDto(3))
        assertFalse(t.outbox.flush())
        t.on("POST /api/review/c") { """{"state":"review","due_at":"","interval_days":1.0}""" }
        assertTrue(t.outbox.flush())
    }

    @Test fun aLessonGivesTheServersAnswerOrNullWithoutAConnection() = runBlocking {
        t.on("POST /api/lessons/l/complete") { """{"xp":12,"best_score":0.9}""" }
        assertEquals(12, t.outbox.lesson("l", CompleteInDto(9, 10))?.xp)
        t.down = true
        assertNull(t.outbox.lesson("l", CompleteInDto(8, 10)))
        assertEquals(1, t.outbox.pending.value)
    }

    @Test fun scrollingSendsOnlyTheLastPlace() = runBlocking {
        t.on("PUT /api/books/b/progress") { TestApp.place(0, "s", 0.3) }
        for (i in 1..5) t.outbox.progress("b", ProgressInDto(0, "s$i", i / 100f))
        eventually { t.sent("PUT /api/books/b/progress").isNotEmpty() }
        t.outbox.pending.until { it == 0 }
        val sent = t.sent("PUT /api/books/b/progress")
        assertEquals(1, sent.size)
        assertTrue(sent.single().body.contains("s5"))
    }

    @Test fun nothingIsSentSignedOutAndNothingIsLost() = runBlocking {
        t.on("POST /api/review/c", 503) { "{}" }
        t.outbox.rating("c", RatingInDto(2))
        assertFalse(t.outbox.flush())
        t.session.clearTokens()
        t.outbox.flush() // lets the attempt already on its way finish
        t.asked.clear()
        assertTrue(t.outbox.flush())
        assertEquals(1, t.outbox.pending.value)
        assertTrue(t.sent("POST /api/review/c").isEmpty())
    }

    @Test fun anotherPersonNeverSendsTheLastPersonsWork() = runBlocking {
        t.on("POST /api/review/c", 503) { "{}" }
        t.account.me()
        t.outbox.rating("c", RatingInDto(2))
        eventually { t.sent("POST /api/review/c").isNotEmpty() }
        assertFalse(t.outbox.flush())
        // Alex signs in, and the queue is sent before anything else has asked who that is.
        t.on("GET /api/me") { TestApp.me(username = "alex") }
        t.on("POST /api/auth/login") { """{"access_token":"a2","refresh_token":"r2","expires_in":900}""" }
        val before = t.sent("POST /api/review/c").size
        t.account.login("alex", "made-up")
        assertTrue(t.outbox.flush())
        assertEquals(0, t.outbox.pending.value)
        assertEquals(before, t.sent("POST /api/review/c").size)
    }

    @Test fun lookingBackNeverReplacesAPlaceFurtherOn() {
        val far = ProgressInDto(2, "x", 0.8f)
        val near = ProgressInDto(0, "a", 0.1f)
        assertEquals(far, laterPlace(far, near))
        assertEquals(near.copy(reread = true), laterPlace(far, near.copy(reread = true)))
        assertEquals("still a chosen reread after reading on", true, laterPlace(near.copy(reread = true), far).reread)
        assertEquals(near, laterPlace(null, near))
    }
}
