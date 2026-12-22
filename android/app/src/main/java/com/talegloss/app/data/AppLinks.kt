package com.talegloss.app.data

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Where a tap outside the app wants to go: on the widget, the reminder or the player's notification. */
sealed interface AppLink {
    data class Book(val id: String) : AppLink
    data object Review : AppLink
    data object Playing : AppLink
}

/** Holds a link until the app is ready to follow it. */
@Singleton
class AppLinks @Inject constructor() {
    private val _link = MutableStateFlow<AppLink?>(null)
    val link: StateFlow<AppLink?> = _link

    fun offer(link: AppLink) {
        _link.value = link
    }

    fun consume() {
        _link.value = null
    }
}
