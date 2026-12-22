package com.talegloss.app.data

import android.content.Context
import com.talegloss.app.data.api.ApiJson
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationException
import kotlinx.serialization.SerializationStrategy

/** Writes through a second file, so being closed halfway never leaves a broken one behind. */
internal fun File.writeSafely(text: String) {
    parentFile?.mkdirs()
    val next = File(parentFile, "$name.new")
    next.writeText(text)
    next.replace(this)
}

/** Puts this file in place of [target] in one step. */
internal fun File.replace(target: File) {
    try {
        Files.move(toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } catch (_: AtomicMoveNotSupportedException) {
        Files.move(toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
}

/** The saved value, or null when there is none. A damaged file is removed, so it is fetched again. */
internal fun <T> File.readSaved(what: DeserializationStrategy<T>): T? {
    if (!isFile) return null
    return try {
        ApiJson.decodeFromString(what, readText())
    } catch (_: SerializationException) {
        delete()
        null
    } catch (_: IOException) {
        null
    }
}

/**
 * Everything kept on the phone so the app works without a connection: the learner, the book list,
 * book pages, chapters, downloaded sound and pictures. It belongs to one account and is emptied on
 * sign-out. Work that hasn't reached the server yet sits in [queue], which outlives a sign-out.
 */
@Singleton
class OfflineStore(filesDir: File) {
    @Inject constructor(@ApplicationContext context: Context) : this(context.filesDir)

    private val root = File(filesDir, "offline")
    val chapters = File(filesDir, "chapters")
    val media = File(filesDir, "media")
    val queue = File(filesDir, "outbox.json")
    private val owner = File(filesDir, "offline-owner")

    fun <T> save(name: String, what: SerializationStrategy<T>, value: T) {
        // A full disk only costs the offline copy, never the screen that asked for the data.
        runCatching { File(root, "$name.json").writeSafely(ApiJson.encodeToString(what, value)) }
    }

    fun <T> load(name: String, what: DeserializationStrategy<T>): T? = File(root, "$name.json").readSaved(what)

    fun remove(name: String) {
        File(root, "$name.json").delete()
    }

    fun chapter(bookId: String, index: Int) = File(File(chapters, bookId), "$index.json")

    /** Where a file of a book (cover, picture, sound) is kept once downloaded. Null for a path that leaves the folder. */
    fun media(bookId: String, path: String): File? {
        val dir = File(media, bookId)
        val file = File(dir, path.substringBefore('?'))
        return file.takeIf { it.canonicalPath.startsWith(dir.canonicalPath + File.separator) }
    }

    fun clear() {
        root.deleteRecursively()
        chapters.deleteRecursively()
        media.deleteRecursively()
    }

    /** Notes whose data this is. Someone else signing in never sees or sends the last person's. */
    fun claim(name: String): Boolean {
        val before = runCatching { owner.readText() }.getOrNull()
        if (before == name) return false
        val changed = before != null
        if (changed) {
            clear()
            queue.delete()
        }
        runCatching { owner.writeSafely(name) }
        return changed
    }
}
