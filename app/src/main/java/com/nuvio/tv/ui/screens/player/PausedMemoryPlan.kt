package com.nuvio.tv.ui.screens.player

/**
 * Small boxes, a film paused while the box is short of memory (the buffer keeper's box-pressure signal): what Arc
 * lets go of, each at most once a pause. Play starts the count again. Only the decisions; the player does the work.
 */
internal class PausedMemoryPlan {
    private var pausedSinceMs: Long? = null
    private var pressureThisPause = false
    var liveBufferDropped = false
        private set
    private var cachesDropped = false
    private var speechModelReleased = false
    /** Counts pauses, so work that finishes late can tell whether play came in between. */
    private var pauseNumber = 0L

    @Synchronized
    fun onPaused(nowMs: Long) {
        if (pausedSinceMs == null) {
            pausedSinceMs = nowMs
            pauseNumber++
        }
    }

    /** The pause now under way, for [stillThePause]. */
    @Synchronized
    fun currentPause(): Long = pauseNumber

    /** False once play came after pause [number], even if a new pause has started since. */
    @Synchronized
    fun stillThePause(number: Long): Boolean = pausedSinceMs != null && pauseNumber == number

    /** The box-pressure signal; counts only while paused. */
    @Synchronized
    fun onBoxPressure() {
        if (pausedSinceMs != null) pressureThisPause = true
    }

    /** True when the speech model was released in the pause that just ended, so it loads again. */
    @Synchronized
    fun onPlaying(): Boolean {
        val reload = speechModelReleased
        pausedSinceMs = null
        pressureThisPause = false
        liveBufferDropped = false
        cachesDropped = false
        speechModelReleased = false
        return reload
    }

    @Synchronized
    fun reset() {
        onPlaying()
    }

    @Synchronized
    fun pausedForMs(nowMs: Long): Long = pausedSinceMs?.let { (nowMs - it).coerceAtLeast(0L) } ?: 0L

    /** [liveWindowMs]: the stream's window, null when unknown; read only once the rest agrees. */
    @Synchronized
    fun wantsLiveDrop(nowMs: Long, live: Boolean, dynamic: Boolean, liveWindowMs: () -> Long?): Boolean {
        if (!pressureThisPause || liveBufferDropped || !live || !dynamic) return false
        val windowMs = liveWindowMs() ?: return false
        return liveBufferStale(live, dynamic, windowMs, pausedForMs(nowMs))
    }

    @Synchronized
    fun markLiveDropped() {
        liveBufferDropped = true
    }

    /** Arc's stale memory caches and one GC, a minute into the pause at the earliest. */
    @Synchronized
    fun wantsCacheDrop(nowMs: Long): Boolean = pressureThisPause && !cachesDropped && pausedForMs(nowMs) >= LONG_PAUSE_MS

    @Synchronized
    fun markCachesDropped() {
        cachesDropped = true
    }

    /** The subtitle speech model, when loaded, a minute into the pause at the earliest (it takes seconds to load again). */
    @Synchronized
    fun wantsSpeechRelease(nowMs: Long, modelLoaded: Boolean): Boolean =
        pressureThisPause && modelLoaded && !speechModelReleased && pausedForMs(nowMs) >= LONG_PAUSE_MS

    @Synchronized
    fun markSpeechReleased() {
        speechModelReleased = true
    }

    companion object {
        /**
         * Paused with nothing open over the film: no scrub being held or gliding, no seek bar and no thumbnail seek
         * waiting to land. While the viewer scrubs, nothing jumps and nothing is cleared under them.
         */
        fun plainPause(scrubHold: Boolean, scrubGliding: Boolean, seekOverlay: Boolean, previewSeekPending: Boolean): Boolean =
            !scrubHold && !scrubGliding && !seekOverlay && !previewSeekPending

        /**
         * A short pause is not worth a GC: with swap full a GC first reads the swapped-out heap back in, so it runs
         * only once a pause has lasted this long under pressure.
         */
        const val LONG_PAUSE_MS = 60_000L

        /** A window this long is a timeshift or catch-up playlist: the viewer resumes where they paused. */
        const val TIMESHIFT_WINDOW_MS = 15 * 60_000L

        /** The live point sits a few segments inside the window; this covers it. */
        const val LIVE_EDGE_SLACK_MS = 10_000L

        /**
         * Paused longer than the whole live window: everything buffered has left the playlist, and play starts again
         * at the live point anyway. An event playlist grows with the pause, so it never qualifies.
         */
        fun liveBufferStale(live: Boolean, dynamic: Boolean, windowMs: Long, pausedMs: Long): Boolean =
            live && dynamic && windowMs > 0L && windowMs < TIMESHIFT_WINDOW_MS && pausedMs >= windowMs + LIVE_EDGE_SLACK_MS
    }
}
