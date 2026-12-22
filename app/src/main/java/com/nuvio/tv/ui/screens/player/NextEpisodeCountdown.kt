package com.nuvio.tv.ui.screens.player

import kotlinx.coroutines.delay

/**
 * The auto-play card's clock. It starts when the card appears and the source is found and prepared while it runs, so
 * the viewer still gets [SECONDS] to cancel and the search no longer adds to them.
 */
internal object NextEpisodeCountdown {
    const val SECONDS = 3
    private const val SECOND_MS = 1_000L

    suspend fun run(seconds: Int = SECONDS, onSecond: (Int) -> Unit, onRunOut: () -> Unit) {
        for (remaining in seconds downTo 1) {
            onSecond(remaining)
            delay(SECOND_MS)
        }
        onRunOut()
    }

    fun tick(mode: PostPlayMode?, remaining: Int): PostPlayMode? =
        (mode as? PostPlayMode.AutoPlay)?.copy(countdownSec = remaining, gettingReady = false) ?: mode

    /** Out of time with the source not ready: the card says so. A ready source keeps its last second until the switch. */
    fun runOut(mode: PostPlayMode?): PostPlayMode? {
        val autoPlay = mode as? PostPlayMode.AutoPlay ?: return mode
        return if (autoPlay.searching) autoPlay.copy(countdownSec = null, gettingReady = true) else autoPlay
    }

    fun sourceReady(mode: PostPlayMode?, sourceName: String): PostPlayMode? =
        (mode as? PostPlayMode.AutoPlay)?.copy(searching = false, sourceName = sourceName, gettingReady = false) ?: mode
}
