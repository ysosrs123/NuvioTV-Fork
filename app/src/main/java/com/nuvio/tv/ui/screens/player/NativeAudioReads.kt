package com.nuvio.tv.ui.screens.player

import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The output track's own figures for the stats panel, read on a thread of their own: while the track is rebuilt
 * (a passthrough fallback, a route change) these native calls can block for many seconds, and the panel samples
 * every second on the screen thread. One read runs at a time; a tick while it still runs starts none.
 */
internal class NativeAudioReads(
    private val trackKey: () -> Int?,
    private val read: () -> Pair<Int?, AudioRouteSnapshot?>,
    private val run: (Runnable) -> Unit = { work -> reader.execute(work) }
) {
    data class Reading(val trackKey: Int?, val underruns: Int?, val route: AudioRouteSnapshot?)

    private val busy = AtomicBoolean(false)

    @Volatile
    private var last: Reading? = null

    /** The last finished reading when it came from the track playing now; starts the next read unless one runs. */
    fun latest(): Reading? {
        if (busy.compareAndSet(false, true)) {
            try {
                run(Runnable {
                    try {
                        val key = runCatching(trackKey).getOrNull()
                        val (underruns, route) = runCatching(read).getOrDefault(null to null)
                        last = Reading(key, underruns, route)
                    } finally {
                        busy.set(false)
                    }
                })
            } catch (error: Throwable) {
                busy.set(false)
            }
        }
        val now = runCatching(trackKey).getOrNull() ?: return null
        return last?.takeIf { it.trackKey == now }
    }

    private companion object {
        val reader = Executors.newSingleThreadExecutor { work ->
            Thread(work, "arc-stats-audio").apply { isDaemon = true }
        }
    }
}
