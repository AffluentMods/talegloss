package com.talegloss.app.ui.home

import com.talegloss.app.TestApp
import com.talegloss.app.data.api.RatingInDto
import com.talegloss.app.until
import com.talegloss.app.widget.TodayWidgetUpdater
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HomeViewModelTest {
    private val t = TestApp()

    @Before fun answers() {
        t.on("GET /api/me") { TestApp.me("es-MX") }
        t.on("GET /api/books") { "[${TestApp.book("es", progress = TestApp.place(0, "s", 0.2))},${TestApp.book("de", language = "de-DE", progress = TestApp.place(0, "s", 0.2))}]" }
        t.on("GET /api/progress") { a -> """{"today_xp":${if ("es-MX" in a.path) 10 else 20}}""" }
        t.on("GET /api/course") { a -> """{"language":"${a.path.substringAfter("language=").take(5)}","level":"A1","units":[]}""" }
        t.on("GET /api/review") { """{"cards":[{"id":"c","language":"es-MX","term":"gato","state":"new"}],"due_total":1,"new_available":0}""" }
        t.on("GET /api/tutor/conversations") { "[]" }
        t.on("GET /api/books/es/excerpt") { """{"text":"Hola"}""" }
        t.on("GET /api/books/de/excerpt") { """{"text":"Hallo"}""" }
    }

    @After fun close() = t.close()

    private suspend fun <T> ui(block: () -> T): T = withContext(Dispatchers.Main) { block() }
    private suspend fun home() = ui {
        HomeViewModel(t.account, t.books, t.learning, t.store, t.outbox) { TodayWidgetUpdater(t.context, t.account, t.books, t.app) }.also { it.shown() }
    }

    @Test fun todayIsLoadedOnceAtLaunch() = runBlocking {
        home().state.until { it.loaded && it.excerptOf == "es" }
        delay(200)
        assertEquals(1, t.sent("GET /api/books").size)
        assertEquals(1, t.sent("GET /api/course").size)
    }

    @Test fun aSlowAnswerForTheLastLanguageNeverLandsUnderTheNewOne() = runBlocking {
        val late = CountDownLatch(1)
        t.onRaw("GET /api/progress") { a ->
            if ("es-MX" in a.path) { late.await(5, TimeUnit.SECONDS); t.json("""{"today_xp":10}""") } else t.json("""{"today_xp":20}""")
        }
        val vm = home()
        vm.state.until { it.language == "es-MX" }
        delay(200)
        t.on("GET /api/me") { TestApp.me("de-DE") }
        t.account.me()
        vm.state.until { it.language == "de-DE" && it.progress?.todayXp == 20 }
        late.countDown()
        delay(300)
        val s = vm.state.value
        assertEquals(20, s.progress?.todayXp)
        assertEquals("de-DE", s.course?.language)
        assertEquals("de", s.featured?.id)
    }

    @Test fun todayOpensWithoutAConnection() = runBlocking {
        home().state.until { it.loaded && it.excerptOf == "es" }
        delay(200)
        t.down = true
        t.outbox.rating("c", RatingInDto(3))
        val vm = home()
        val s = vm.state.until { it.loaded && it.offline && it.waiting == 1 && it.excerptOf != null }
        assertEquals("es", s.featured?.id)
        assertEquals(10, s.progress?.todayXp)
        assertEquals(listOf("gato"), s.dueWords)
        assertEquals("es-MX", s.course?.language)
        assertTrue(!s.booksFailed)
    }
}
