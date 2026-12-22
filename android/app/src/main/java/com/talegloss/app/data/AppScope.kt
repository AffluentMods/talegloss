package com.talegloss.app.data

import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** For short work that must finish although the screen that asked for it has closed. */
@Singleton
class AppScope(override val coroutineContext: CoroutineContext) : CoroutineScope {
    @Inject constructor() : this(SupervisorJob() + Dispatchers.IO)
}
