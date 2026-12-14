package com.nuvio.tv.core.util

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * True once an Arc screen was created in this process. A process Android starts only for a background job (the
 * launcher row, the boot receiver, the update check) stays light: no account pull, no add-on and plug-in refresh.
 */
object AppUiStarted {
    private val _started = MutableStateFlow(false)
    val started: StateFlow<Boolean> = _started.asStateFlow()

    /** Returns true the first time only. */
    fun mark(): Boolean = _started.compareAndSet(expect = false, update = true)
}
