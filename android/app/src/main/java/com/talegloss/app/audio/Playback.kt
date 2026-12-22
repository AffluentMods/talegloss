package com.talegloss.app.audio

import com.talegloss.app.data.api.BookDetailDto
import com.talegloss.app.data.api.ChapterDto
import com.talegloss.app.data.api.ChapterInfoDto
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.StateFlow

/** When the narration stops by itself. */
sealed interface Sleep {
    data object Off : Sleep
    data class After(val minutes: Int) : Sleep
    data object EndOfChapter : Sleep
}

/** The book being narrated, with what the player needs to go on without the reader being open. */
data class NowPlaying(
    val bookId: String,
    val title: String,
    val language: String,
    val coverUrl: String?,
    val chapters: List<ChapterInfoDto>,
    /** Chapters that have sound. Empty when that isn't known. */
    val narrated: Set<Int> = emptySet(),
) {
    fun canPlay(index: Int) = chapters.any { it.index == index } && (narrated.isEmpty() || index in narrated)
}

data class PlayerState(
    val itemId: String? = null, // "<bookId>/<chapter>"
    val playing: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val speed: Float = 1f,
    val ended: Boolean = false,
    val error: String? = null,
    val book: NowPlaying? = null,
    val chapterIndex: Int = -1,
    val chapterTitle: String = "",
    val loading: Boolean = false,
    val sleep: Sleep = Sleep.Off,
)

/** The narration, for the reader, the mini player and the lock screen alike. */
interface Playback {
    val state: StateFlow<PlayerState>

    /** Plays [chapter] from [startMs] and carries on into the chapters after it. */
    fun play(book: BookDetailDto, chapter: ChapterDto, startMs: Long = 0)

    /** Another chapter of the book that is playing. */
    fun playChapter(index: Int)
    fun pause()

    /** Goes on, also after an error. */
    fun resume()
    fun seekTo(ms: Long)
    fun setSpeed(speed: Float)
    fun setSleep(sleep: Sleep)

    /** Ends the narration and forgets the book. */
    fun stop()
}

fun itemIdOf(bookId: String, chapter: Int) = "$bookId/$chapter"

@Module
@InstallIn(SingletonComponent::class)
abstract class PlaybackModule {
    @Binds
    abstract fun playback(impl: Player): Playback
}
