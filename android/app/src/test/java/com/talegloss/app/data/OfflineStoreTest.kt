package com.talegloss.app.data

import com.talegloss.app.data.api.ProgressInDto
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineStoreTest {
    private val folder = Files.createTempDirectory("talegloss-store").toFile()
    private val store = OfflineStore(folder)
    private val type = ProgressInDto.serializer()

    @After fun clean() { folder.deleteRecursively() }

    @Test fun aHalfWrittenCopyNeverReplacesAGoodOne() {
        val good = ProgressInDto(1, "a", 0.5f)
        store.save("x", type, good)
        // The app was closed while writing the next one.
        File(folder, "offline/x.json.new").writeText("{\"chapter_ind")
        assertEquals(good, store.load("x", type))
    }

    @Test fun aDamagedFileIsRemovedSoItIsFetchedAgain() {
        val file = store.chapter("b", 0).apply { parentFile!!.mkdirs(); writeText("{\"chapter_ind") }
        assertNull(file.readSaved(type))
        assertFalse(file.exists())
    }

    @Test fun aServerPathCannotLeaveTheFolder() {
        assertNotNull(store.media("b", "audio/c0.mp3"))
        assertNull(store.media("b", "../../outbox.json"))
        assertNull(store.media("b", "../other/cover.webp"))
    }

    @Test fun aNewOwnerFindsNothingOfTheLast() {
        store.claim("sam")
        store.save("x", type, ProgressInDto(1, "a", 0.5f))
        store.queue.writeText("{}")
        assertFalse(store.claim("sam"))
        assertNotNull(store.load("x", type))
        assertTrue(store.claim("alex"))
        assertNull(store.load("x", type))
        assertFalse(store.queue.exists())
    }

    // ---------- importing ----------

    private class Endless(private var left: Long) : InputStream() {
        var closed = false
        override fun read(): Int = if (left-- > 0) 1 else -1
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            return minOf(len.toLong(), left).toInt().also { left -= it }
        }
        override fun close() { closed = true }
    }

    @Test fun aFileTooBigIsRefusedBeforeItIsOpened() {
        var opened = false
        val e = assertThrows(UserFacingException::class.java) { checkImport(MAX_IMPORT_BYTES + 1) { opened = true; null } }
        assertTrue(e.message!!.contains("80 MB"))
        assertFalse(opened)
    }

    @Test fun aFileThatDoesNotSayItsSizeIsCounted() {
        val big = Endless(MAX_IMPORT_BYTES + 1)
        assertThrows(UserFacingException::class.java) { checkImport(null) { big } }
        assertTrue(big.closed)
        assertEquals(3L, checkImport(null) { ByteArrayInputStream(byteArrayOf(1, 2, 3)) })
    }

    @Test fun emptyAndUnreadableFilesSaySo() {
        assertThrows(UserFacingException::class.java) { checkImport(null) { ByteArrayInputStream(ByteArray(0)) } }
        assertThrows(UserFacingException::class.java) { checkImport(10) { null } }
        assertThrows(UserFacingException::class.java) { checkImport(10) { throw SecurityException("gone") } }
    }

    @Test fun theFileIsSentWholeOnEveryAttempt() {
        val bytes = ByteArray(200_000) { it.toByte() }
        val body = StreamBody(null) { ByteArrayInputStream(bytes) }
        repeat(2) { assertTrue(bytes.contentEquals(Buffer().also(body::writeTo).readByteArray())) }
    }
}
