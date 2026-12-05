package com.nuvio.tv.ui.screens.player

import java.util.concurrent.atomic.AtomicInteger

/** The core and the file a piece of work was started for. */
internal data class MpvMediaToken(val core: Int, val media: Int)

/**
 * Sends writes to mpv through the worker's single queue, so a key press never waits on mpv's core and commands
 * still reach mpv in the order they were given.
 */
internal class MpvCommandQueue(
    private val worker: MpvWorker,
    private val coreGeneration: () -> Int,
    private val mediaGeneration: () -> Int
) {

    private val pauseRequests = AtomicInteger(0)
    private val seekRequests = AtomicInteger(0)
    private val subtitleStyleRequests = AtomicInteger(0)

    fun mediaToken(): MpvMediaToken = MpvMediaToken(coreGeneration(), mediaGeneration())

    /** False once the core was released or another file was loaded after [token] was taken. */
    fun isCurrent(token: MpvMediaToken): Boolean =
        token.core == coreGeneration() && token.media == mediaGeneration()

    /** Dropped when the core it was meant for was released before its turn came. */
    fun post(what: String, block: () -> Unit) {
        val core = coreGeneration()
        worker.post(what) {
            if (coreGeneration() == core) block()
        }
    }

    /** Also dropped when another file was loaded first, as positions and track ids belong to one file. */
    fun postForMedia(what: String, block: () -> Unit) {
        val token = mediaToken()
        worker.post(what) {
            if (isCurrent(token)) block()
        }
    }

    /** Only the newest seek is sent, so a held seek key does not line up every step behind a slow core. */
    fun postSeek(what: String, block: () -> Unit) {
        val request = seekRequests.incrementAndGet()
        postForMedia(what) {
            if (seekRequests.get() == request) block()
        }
    }

    /** Only the newest pause request is sent; older ones still waiting are dropped. */
    fun postPause(paused: Boolean, write: (Boolean) -> Unit) {
        val request = pauseRequests.incrementAndGet()
        post("pause") {
            if (pauseRequests.get() == request) write(paused)
        }
    }

    /** Only the newest subtitle style is sent, so restyles do not line up behind a slow core. */
    fun postSubtitleStyle(block: () -> Unit) {
        val request = subtitleStyleRequests.incrementAndGet()
        post("subtitle style") {
            if (subtitleStyleRequests.get() == request) block()
        }
    }

    /**
     * Gives commands already queued a short time to reach mpv before a new file is loaded on the calling thread,
     * so settings sent just before a load still apply to it. Gives up rather than freeze behind a stuck core.
     */
    fun drainBeforeLoad(timeoutMs: Long = LOAD_DRAIN_WAIT_MS): Boolean {
        if (!worker.isBusy) return true
        return worker.awaitIdle(timeoutMs)
    }

    companion object {
        const val LOAD_DRAIN_WAIT_MS = 300L
    }
}
