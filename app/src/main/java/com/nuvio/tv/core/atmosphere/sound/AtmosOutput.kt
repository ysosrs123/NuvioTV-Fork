package com.nuvio.tv.core.atmosphere.sound

import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.LockSupport

/** One open sound output. */
interface AtmosLine {
    /** Sets the output going. A line whose start fails is closed and never counted as open. */
    fun start() = Unit

    /** Takes what fits right now and returns how many values that was, never waiting; negative when the output is gone. */
    fun write(data: ShortArray, offset: Int, count: Int): Int

    /** Stops and lets go of the output. Safe from any thread and more than once; a write under way comes back. */
    fun close()
}

/**
 * The one output the themes may have open, kept where every thread can reach it. The sound thread opens and closes
 * it; anything that needs it gone (a player taking the gate, a deep silence, the engine's end) can close it too
 * when the sound thread does not, because that thread may be held inside the output itself.
 */
class AtmosOutput(
    private val opener: () -> AtmosLine?,
    private val log: (String) -> Unit = {},
    private val closer: ScheduledExecutorService = sharedCloser
) {
    private val current = AtomicReference<AtmosLine?>(null)

    val line: AtmosLine? get() = current.get()

    /** The open line, or a new one when the gate allows it. Sound thread only. */
    fun open(): AtmosLine? {
        current.get()?.let { return it }
        if (!AtmosSoundGate.mayOpen()) return null
        val made = runCatching(opener).onFailure { log("no sound output: $it") }.getOrNull() ?: return null
        val started = runCatching { made.start() }.onFailure { log("the sound output did not start: $it") }
        if (started.isFailure) {
            runCatching { made.close() }
            return null
        }
        AtmosSoundGate.opened()
        current.set(made)
        if (!AtmosSoundGate.mayOpen()) {
            close()
            return null
        }
        return made
    }

    fun close(): Boolean {
        val line = current.getAndSet(null) ?: return false
        runCatching { line.close() }
        AtmosSoundGate.closed()
        return true
    }

    /**
     * For the moment the sound thread has been told to close: if the same line is still open after [waitMs], it is
     * closed from here. [wait] holds the caller for that long at most; without it the check runs on its own thread.
     */
    fun closeWithin(waitMs: Long, wait: Boolean) {
        val line = current.get() ?: return
        if (!wait) {
            runCatching { closer.schedule({ force(line) }, waitMs, TimeUnit.MILLISECONDS) }.onFailure { force(line) }
            return
        }
        val until = System.nanoTime() + waitMs * 1_000_000L
        while (current.get() === line && System.nanoTime() < until) LockSupport.parkNanos(2_000_000L)
        force(line)
    }

    private fun force(line: AtmosLine) {
        if (!current.compareAndSet(line, null)) return
        runCatching { line.close() }
        AtmosSoundGate.closed()
        log("close forced from another thread, the sound thread did not answer")
    }

    private companion object {
        val sharedCloser: ScheduledExecutorService by lazy {
            Executors.newSingleThreadScheduledExecutor { work -> Thread(work, "AtmosphereSoundClose").apply { isDaemon = true } }
        }
    }
}
