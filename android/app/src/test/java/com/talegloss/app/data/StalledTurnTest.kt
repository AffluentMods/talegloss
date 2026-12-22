package com.talegloss.app.data

import com.talegloss.app.ui.learn.TestServer
import com.talegloss.app.ui.learn.eventually
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** A server that starts answering and then says nothing more, as a sleeping or overloaded one does. */
class StalledTurnTest {
    @get:Rule val backend = TestServer()

    private fun cancelWhileStalled(answer: String, expected: Int) = ServerSocket(0, 5, InetAddress.getLoopbackAddress()).use { socket ->
        val connected = AtomicBoolean()
        val closed = AtomicBoolean()
        thread(isDaemon = true) {
            socket.accept().use { s ->
                val input = s.getInputStream()
                input.read()
                s.getOutputStream().apply { write(answer.toByteArray()); flush() }
                connected.set(true)
                try {
                    while (input.read() != -1) Unit
                } catch (e: IOException) {
                    // Closed hard, which counts just as well.
                }
                closed.set(true)
            }
        }
        val events = CopyOnWriteArrayList<VoiceEvent>()
        runBlocking {
            backend.store.setServer("http://127.0.0.1:${socket.localPort}/")
            val turn = launch(Dispatchers.Default) { VoiceTurns(backend.account).turn("c1", "Hola").collect { events += it } }
            eventually("Never connected") { connected.get() && events.size == expected }
            withTimeout(3000) { turn.cancelAndJoin() }
        }
        eventually("The connection stayed open") { closed.get() }
        assertEquals(expected, events.size)
    }

    @Test fun `cancelling while the server is silent closes the connection at once`() =
        cancelWhileStalled("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\n\r\nevent: delta\ndata: {\"text\":\"Hola\"}\n\n", 1)

    @Test fun `cancelling before the server answers closes the connection at once`() = cancelWhileStalled("", 0)
}
