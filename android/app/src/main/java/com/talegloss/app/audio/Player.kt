package com.talegloss.app.audio

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player as Media3Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.talegloss.app.data.AccountRepository
import com.talegloss.app.data.AppScope
import com.talegloss.app.data.BooksRepository
import com.talegloss.app.data.Outbox
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.ui.library.coverArt
import com.talegloss.app.data.api.BookDetailDto
import com.talegloss.app.data.api.ChapterDto
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Talks to [PlaybackService] through a MediaController. It lines up the next chapter while one is
 * playing, so narration goes on with the reader closed and the screen off, and notes the place and
 * the time listened as it goes.
 */
@Singleton
class Player @Inject constructor(
    @ApplicationContext private val context: Context,
    private val account: AccountRepository,
    private val books: BooksRepository,
    private val outbox: Outbox,
    private val app: AppScope,
) : Playback {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val controllerMutex = Mutex()
    private var controller: MediaController? = null
    private var ticker: Job? = null
    private var loadJob: Job? = null
    private var nextJob: Job? = null
    private var sleepJob: Job? = null
    private val clock = ListeningClock(SystemClock::elapsedRealtime)
    private var lastNoted = 0L

    /** The chapters in the playlist, for the sentence being read and the place in the book. */
    private val loaded = mutableMapOf<String, ChapterDto>()

    private val _state = MutableStateFlow(PlayerState())
    override val state: StateFlow<PlayerState> = _state

    init {
        account.onSignOut { withContext(Dispatchers.Main) { clear() } }
    }

    private suspend fun controller(): MediaController = controllerMutex.withLock {
        controller?.takeIf { it.isConnected }?.let { return@withLock it }
        controller = null
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val c = MediaController.Builder(context, token)
            .setListener(object : MediaController.Listener {
                override fun onDisconnected(c: MediaController) {
                    if (controller === c) {
                        controller = null
                        ticker?.cancel()
                        clock.run(false)
                        _state.update { it.copy(playing = false) }
                    }
                }
            })
            .buildAsync()
            .await()
        c.addListener(Events(c))
        controller = c
        c
    }

    private inner class Events(private val c: MediaController) : Media3Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            clock.run(isPlaying)
            _state.update { it.copy(playing = isPlaying, error = if (isPlaying) null else it.error) }
            if (isPlaying) startTicker() else {
                publish()
                note()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val ended = playbackState == Media3Player.STATE_ENDED
            _state.update { it.copy(ended = ended, loading = playbackState == Media3Player.STATE_BUFFERING) }
            publish()
            if (ended) {
                note()
                // The next chapter wasn't lined up in time (no connection, or it was still being narrated).
                if (_state.value.sleep == Sleep.EndOfChapter) setSleep(Sleep.Off) else lineUpNext(goOn = true)
            }
        }

        override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
            val chapter = loaded[item?.mediaId] ?: return
            val auto = reason == Media3Player.MEDIA_ITEM_TRANSITION_REASON_AUTO
            _state.update {
                it.copy(itemId = item?.mediaId, chapterIndex = chapter.index, chapterTitle = chapter.title, ended = false, positionMs = 0)
            }
            publish()
            if (auto && _state.value.sleep == Sleep.EndOfChapter) {
                c.pause()
                c.seekTo(0)
                setSleep(Sleep.Off)
            }
            lineUpNext()
        }

        override fun onPlayerError(error: PlaybackException) {
            _state.update { it.copy(playing = false, loading = false, error = "Couldn't play the narration. Check your connection and try again.") }
        }
    }

    private fun publish() {
        val c = controller ?: return
        _state.update { it.copy(positionMs = c.currentPosition.coerceAtLeast(0), durationMs = c.duration.coerceAtLeast(0)) }
    }

    private fun startTicker() {
        if (ticker?.isActive == true) return
        ticker = scope.launch {
            while (isActive) {
                publish()
                if (controller?.isPlaying != true) break
                if (SystemClock.elapsedRealtime() - lastNoted > NOTE_EVERY_MS) {
                    clock.run(true)
                    note()
                }
                delay(100)
            }
        }
    }

    /** Keeps the place and the time listened. Both survive the app being closed. */
    private fun note() {
        lastNoted = SystemClock.elapsedRealtime()
        val s = _state.value
        val book = s.book ?: return
        val place = loaded[s.itemId]?.let { placeWhileListening(it, s.positionMs, book.chapters.size, s.ended) }
        val seconds = clock.take()
        app.launch {
            if (place != null) books.saveProgress(book.bookId, place)
            if (seconds > 0) outbox.activity(0, seconds)
        }
    }

    private fun item(book: NowPlaying, chapter: ChapterDto): MediaItem? {
        val url = books.audioUrl(book.bookId, chapter) ?: return null
        val id = itemIdOf(book.bookId, chapter.index)
        loaded[id] = chapter
        return MediaItem.Builder()
            .setUri(url)
            .setMediaId(id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(chapter.title)
                    .setArtist(book.title)
                    .apply {
                        if (book.coverUrl != null) setArtworkUri(Uri.parse(book.coverUrl))
                        else setArtworkData(coverArt(book.title), MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                    }
                    .build(),
            )
            .build()
    }

    override fun play(book: BookDetailDto, chapter: ChapterDto, startMs: Long) {
        val done = book.narration.chaptersDone.toSet()
        start(
            NowPlaying(book.id, book.title, book.language, books.coverUrl(book.id, book.hasCover, book.coverPath), book.chapters, done + chapter.index),
            chapter,
            startMs,
        )
    }

    private fun start(book: NowPlaying, chapter: ChapterDto, startMs: Long) {
        loadJob?.cancel()
        loadJob = scope.launch {
            val c = try {
                controller()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _state.update { it.copy(error = "The player couldn't start. Try again.") }
                return@launch
            }
            val id = itemIdOf(book.bookId, chapter.index)
            if (c.currentMediaItem?.mediaId == id && c.playerError == null && loaded[id]?.audio?.url == chapter.audio.url) {
                c.seekTo(startMs)
                _state.update { it.copy(book = book, error = null) }
            } else {
                note()
                nextJob?.cancel()
                loaded.clear()
                val item = item(book, chapter) ?: return@launch
                _state.update {
                    it.copy(itemId = id, book = book, chapterIndex = chapter.index, chapterTitle = chapter.title, ended = false, error = null, loading = true, positionMs = startMs)
                }
                c.setMediaItem(item, startMs)
                c.prepare()
                lineUpNext()
            }
            c.playbackParameters = PlaybackParameters(_state.value.speed)
            c.play()
        }
    }

    override fun playChapter(index: Int) {
        val book = _state.value.book ?: return
        loadJob?.cancel()
        loadJob = scope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                val chapter = books.chapter(book.bookId, index)
                if (chapter.audio.available) start(book, chapter, 0)
                else _state.update { it.copy(error = "That chapter isn't narrated yet.", loading = false) }
            } catch (e: UserFacingException) {
                _state.update { it.copy(error = e.message, loading = false) }
            }
        }
    }

    /** Adds the chapter after the one playing. With [goOn], starts it, because the last one has already ended. */
    private fun lineUpNext(goOn: Boolean = false) {
        val s = _state.value
        val book = s.book ?: return
        val now = loaded[s.itemId] ?: return
        if (!now.hasNext) return
        nextJob?.cancel()
        nextJob = scope.launch {
            val c = controller ?: return@launch
            if (c.nextMediaItemIndex == androidx.media3.common.C.INDEX_UNSET) {
                val next = try {
                    books.chapter(book.bookId, now.index + 1)
                } catch (e: UserFacingException) {
                    if (goOn) _state.update { it.copy(error = "Couldn't load the next chapter. ${e.message}") }
                    return@launch
                }
                if (_state.value.itemId != itemIdOf(book.bookId, now.index)) return@launch
                c.addMediaItem(item(book, next) ?: return@launch)
            }
            if (goOn) {
                c.seekToNextMediaItem()
                c.play()
            }
        }
    }

    override fun pause() {
        scope.launch { controller?.pause() }
    }

    override fun resume() {
        scope.launch {
            val c = controller
            val s = _state.value
            if (c == null || c.currentMediaItem == null) {
                // The service was closed meanwhile: open the same chapter where it stopped.
                val book = s.book ?: return@launch
                val chapter = loaded[s.itemId] ?: return@launch
                start(book, chapter, s.positionMs)
                return@launch
            }
            _state.update { it.copy(error = null) }
            if (c.playerError != null || c.playbackState == Media3Player.STATE_IDLE) c.prepare()
            if (s.ended) lineUpNext(goOn = true) else c.play()
        }
    }

    override fun seekTo(ms: Long) {
        scope.launch {
            controller?.seekTo(ms.coerceAtLeast(0))
            publish()
            if (controller?.isPlaying != true) note()
        }
    }

    override fun setSpeed(speed: Float) {
        _state.update { it.copy(speed = speed) }
        scope.launch { controller?.playbackParameters = PlaybackParameters(speed) }
    }

    override fun setSleep(sleep: Sleep) {
        sleepJob?.cancel()
        _state.update { it.copy(sleep = sleep) }
        if (sleep is Sleep.After) {
            sleepJob = scope.launch {
                delay(sleep.minutes * 60_000L)
                controller?.pause()
                _state.update { it.copy(sleep = Sleep.Off) }
            }
        }
    }

    override fun stop() {
        scope.launch { clear() }
    }

    private fun clear() {
        note()
        loadJob?.cancel()
        nextJob?.cancel()
        sleepJob?.cancel()
        controller?.stop()
        controller?.clearMediaItems()
        loaded.clear()
        _state.update { PlayerState(speed = it.speed) }
    }

    private companion object {
        const val NOTE_EVERY_MS = 15_000L
    }
}
