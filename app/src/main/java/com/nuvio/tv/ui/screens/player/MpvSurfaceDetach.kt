package com.nuvio.tv.ui.screens.player

import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Surface hand-offs to a live mpv core run on the mpv worker, so a core that stopped answering never holds the main
 * thread. A detach that is not done in time stays queued; later surface work waits behind it on the worker, so a
 * new surface is never attached before the old one is let go.
 */
internal class MpvSurfaceDetach(private val worker: MpvWorker) {

    private val inFlight = AtomicInteger(0)

    /** True while a detach or surface work queued behind it has not run yet. */
    val pending: Boolean get() = inFlight.get() > 0

    /**
     * Runs [block] on the worker and waits at most [timeoutMs]. False when it did not finish in time: the worker is
     * then marked hung, so the next MPV start does not wait on it.
     */
    fun detach(timeoutMs: Long, block: () -> Unit): Boolean {
        val finished = AtomicBoolean(false)
        inFlight.incrementAndGet()
        val result = worker.callOrNull(timeoutMs) {
            try {
                runCatching(block).onFailure { Log.w(TAG, "libmpv surface detach failed: ${it.message}") }
            } finally {
                if (finished.compareAndSet(false, true)) inFlight.decrementAndGet()
            }
            true
        }
        if (result != null || finished.get()) return true
        worker.noteHungRelease()
        return false
    }

    /** Runs [block] now, or on the worker behind a detach that is still waiting. */
    fun afterDetach(what: String, block: () -> Unit) {
        if (!pending) {
            block()
            return
        }
        inFlight.incrementAndGet()
        try {
            worker.post(what) {
                try {
                    block()
                } finally {
                    inFlight.decrementAndGet()
                }
            }
        } catch (error: Throwable) {
            inFlight.decrementAndGet()
            throw error
        }
    }

    private companion object {
        const val TAG = "MpvSurfaceDetach"
    }
}
