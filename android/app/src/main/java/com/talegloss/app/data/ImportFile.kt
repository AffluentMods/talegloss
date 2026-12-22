package com.talegloss.app.data

import java.io.IOException
import java.io.InputStream
import okhttp3.MediaType
import okhttp3.RequestBody
import okio.BufferedSink
import okio.source

internal const val MAX_IMPORT_BYTES = 80L * 1024 * 1024
private const val TOO_BIG = "Files up to 80 MB are supported."
private const val UNREADABLE = "Couldn't read that file."

/**
 * Checks a chosen file before anything is sent, without loading it into memory. [known] is the size
 * its app reports; a file that doesn't say is counted by reading it through once.
 */
internal fun checkImport(known: Long?, open: () -> InputStream?): Long {
    if (known != null && known > MAX_IMPORT_BYTES) throw UserFacingException(TOO_BIG)
    try {
        val stream = open() ?: throw UserFacingException(UNREADABLE)
        return stream.use { s ->
            if (known != null && known > 0) return@use known
            val buffer = ByteArray(64 * 1024)
            var size = 0L
            while (true) {
                val n = s.read(buffer)
                if (n < 0) break
                size += n
                if (size > MAX_IMPORT_BYTES) throw UserFacingException(TOO_BIG)
            }
            if (size == 0L) throw UserFacingException("That file is empty.")
            size
        }
    } catch (e: IOException) {
        throw UserFacingException(UNREADABLE, null)
    } catch (e: SecurityException) {
        throw UserFacingException(UNREADABLE, null)
    }
}

/** Sends a file straight from where it is. Opened anew for each attempt, so a retry sends all of it. */
internal class StreamBody(private val type: MediaType?, private val open: () -> InputStream?) : RequestBody() {
    override fun contentType() = type

    // The size a file app reports can be wrong, so the length is left open and the limit kept here.
    override fun writeTo(sink: BufferedSink) {
        val source = (open() ?: throw IOException(UNREADABLE)).source()
        source.use {
            var left = MAX_IMPORT_BYTES
            while (true) {
                val n = it.read(sink.buffer, 64 * 1024L)
                if (n < 0) break
                left -= n
                if (left < 0) throw IOException(TOO_BIG)
                sink.emitCompleteSegments()
            }
        }
    }
}
