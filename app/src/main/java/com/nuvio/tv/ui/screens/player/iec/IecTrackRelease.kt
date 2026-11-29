package com.nuvio.tv.ui.screens.player.iec

/**
 * Closes bitstream tracks when the player stops. AudioTrack.release() on an HDMI bitstream output returns only once
 * the audio server has closed that output, about a tenth of a second, and the screen waits for the player's thread
 * while the player is released. Media3's own sink releases its tracks on a background thread for the same reason.
 *
 * The output takes one bitstream track at a time, so a new track waits in [awaitPending] until the old one is closed
 * instead of being refused and taken for an output that cannot carry the stream.
 */
internal class IecTrackRelease(
    private val onLongWait: (waitedMs: Long, closed: Boolean) -> Unit = { _, _ -> },
    private val background: ((Runnable) -> Unit)? = null
) {
    private val lock = Object()
    private var pending = 0

    fun release(track: IecAudioTrack, onClosed: () -> Unit) {
        val run = background
        if (run == null) {
            closeNow(track, onClosed)
            return
        }
        synchronized(lock) { pending++ }
        try {
            run(Runnable {
                try {
                    closeNow(track, onClosed)
                } finally {
                    done()
                }
            })
        } catch (error: Throwable) {
            done()
            closeNow(track, onClosed)
        }
    }

    /** True when nothing is left to close; false when [timeoutMs] ran out first. */
    fun awaitPending(timeoutMs: Long = WAIT_MS): Boolean {
        val startedAt = System.nanoTime()
        val closed = waitForPending(startedAt + timeoutMs * 1_000_000L)
        val waitedMs = (System.nanoTime() - startedAt) / 1_000_000L
        if (waitedMs >= LONG_WAIT_MS) onLongWait(waitedMs, closed)
        return closed
    }

    private fun waitForPending(deadline: Long): Boolean {
        synchronized(lock) {
            while (pending > 0) {
                val leftMs = (deadline - System.nanoTime()) / 1_000_000L
                if (leftMs <= 0L) return false
                try {
                    lock.wait(leftMs)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return pending == 0
                }
            }
            return true
        }
    }

    fun pendingCount(): Int = synchronized(lock) { pending }

    private fun done() {
        synchronized(lock) {
            pending--
            lock.notifyAll()
        }
    }

    private fun closeNow(track: IecAudioTrack, onClosed: () -> Unit) {
        try {
            track.release()
        } catch (_: Exception) {
        } finally {
            onClosed()
        }
    }

    companion object {
        private const val WAIT_MS = 1_000L
        internal const val LONG_WAIT_MS = 50L

        private val executor = java.util.concurrent.Executors.newSingleThreadExecutor { work ->
            Thread(work, "IecTrackRelease").apply { isDaemon = true }
        }

        val shared = IecTrackRelease(
            background = { work -> executor.execute(work) },
            onLongWait = { waitedMs, closed ->
                android.util.Log.i("IecPassthrough", "iec_old_track_wait ms=$waitedMs closed=$closed")
            }
        )
    }
}
