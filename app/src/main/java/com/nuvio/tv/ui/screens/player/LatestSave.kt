package com.nuvio.tv.ui.screens.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Quick repeated saves of one value write only the last, once the presses pause. The pending write is not tied to
 * the player, so closing it straight after the last press still saves.
 */
internal class LatestSave(private val scope: CoroutineScope, private val waitMs: Long) {
    private var job: Job? = null

    fun submit(write: suspend () -> Unit) {
        job?.cancel()
        job = scope.launch(NonCancellable) {
            delay(waitMs)
            write()
        }
    }
}

internal const val SUBTITLE_DELAY_SAVE_WAIT_MS = 1_000L
