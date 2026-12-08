package com.nuvio.tv.ui.screens.player.iec

internal class IecPlaybackHeadTracker {
    private var wrappedFrames = 0L
    private var lastRaw = 0L
    private var baseline = 0L
    private var awaitingPlay = false

    fun onFlush() {
        wrappedFrames = 0L
        lastRaw = 0L
        baseline = 0L
        awaitingPlay = true
    }

    fun onPlay(rawHead: Int) {
        if (!awaitingPlay) return
        baseline = unsigned(rawHead)
        lastRaw = baseline
        awaitingPlay = false
    }

    fun frames(rawHead: Int): Long {
        if (awaitingPlay) return 0L
        val raw = unsigned(rawHead)
        if (raw < lastRaw) {
            if (lastRaw >= WRAP_FROM && raw < WRAP_TO) {
                wrappedFrames += 1L shl 32
            } else {
                wrappedFrames = 0L
                baseline = 0L
            }
        }
        lastRaw = raw
        return (wrappedFrames + raw - baseline).coerceAtLeast(0L)
    }

    private fun unsigned(rawHead: Int): Long = rawHead.toLong() and 0xFFFFFFFFL

    private companion object {
        const val WRAP_FROM = 0xC0000000L
        const val WRAP_TO = 0x40000000L
    }
}

/**
 * After a flush in place some outputs keep reporting the old play head: it stays pinned at the old value until the
 * new stream passes it, or counts on from it. A head past what was written is not real, so it is either measured
 * from where it stood after the flush or left out until it is.
 */
internal class IecFlushedHeadGuard {
    private var armed = false
    private var pinnedHead = NOT_SEEN
    private var lastPinnedHead = NOT_SEEN
    private var offset = 0L

    @Synchronized
    fun onFlush() {
        armed = true
        pinnedHead = NOT_SEEN
        lastPinnedHead = NOT_SEEN
        offset = 0L
    }

    @Synchronized
    fun clear() {
        armed = false
        pinnedHead = NOT_SEEN
        lastPinnedHead = NOT_SEEN
        offset = 0L
    }

    /** The head on the new timeline, or null while the output still reports the old one. */
    @Synchronized
    fun headFrames(rawHead: Long, writtenFrames: Long): Long? {
        if (!armed) return (rawHead - offset).coerceAtLeast(0L)
        if (rawHead <= writtenFrames) {
            if (rawHead == lastPinnedHead) return null
            if (rawHead > 0L) armed = false
            return rawHead
        }
        lastPinnedHead = rawHead
        if (pinnedHead == NOT_SEEN || rawHead < pinnedHead) {
            pinnedHead = rawHead
            return null
        }
        if (rawHead - pinnedHead < COUNTING_ON_FRAMES) return null
        offset = pinnedHead
        armed = false
        return (rawHead - offset).coerceAtLeast(0L)
    }

    private companion object {
        const val NOT_SEEN = -1L
        const val COUNTING_ON_FRAMES = 48_000L
    }
}
