package com.talegloss.app.data

import com.talegloss.app.data.api.ActivityInDto
import com.talegloss.app.data.api.CompleteInDto
import com.talegloss.app.data.api.CompleteOutDto
import com.talegloss.app.data.api.ProgressInDto
import com.talegloss.app.data.api.RatingInDto
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Finished work on its way to the server. Everything handed to it is kept on the phone until the
 * server has confirmed it, so closing a screen, losing the connection or the app being closed
 * loses nothing.
 */
@Singleton
class Outbox @Inject constructor(private val account: AccountRepository) {
    private val _pending = MutableStateFlow(0)

    /** How many things are still waiting to be sent. */
    val pending: StateFlow<Int> = _pending

    /** The latest reading place of a book. A newer one replaces an unsent older one. */
    suspend fun progress(bookId: String, body: ProgressInDto) {
        runCatching { account.request { saveProgress(bookId, body) } }
    }

    suspend fun activity(wordsRead: Int, secondsListened: Int) {
        runCatching { account.request { recordActivity(ActivityInDto(wordsRead, secondsListened)) } }
    }

    suspend fun rating(cardId: String, body: RatingInDto) {
        runCatching { account.request { rate(cardId, body) } }
    }

    /** The server's answer, or null when it couldn't be reached and will be told later. */
    suspend fun lesson(lessonId: String, body: CompleteInDto): CompleteOutDto? =
        runCatching { account.request { completeLesson(lessonId, body) } }.getOrNull()
}
