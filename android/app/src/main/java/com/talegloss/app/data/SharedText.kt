package com.talegloss.app.data

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Text shared into the app from other apps (Android share sheet), waiting to be translated. */
@Singleton
class SharedText @Inject constructor() {
    private val _text = MutableStateFlow<String?>(null)
    val text: StateFlow<String?> = _text

    fun offer(value: String) {
        val trimmed = value.trim().take(2000)
        if (trimmed.isNotEmpty()) _text.value = trimmed
    }

    fun consume() {
        _text.value = null
    }
}
