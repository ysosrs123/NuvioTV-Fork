package com.nuvio.tv.ui.screens.player.iec

/**
 * Whether the box plays the IEC 61937 stream at its real rate. Some Realtek audio drivers take the 8-channel 192 kHz
 * stream at about three quarters of it: the receiver then gets TrueHD too slowly and goes quiet every second, and the
 * clock that follows the play head crawls and jumps.
 *
 * Only slow windows count, and only windows in which Arc kept the track full the whole time, so a short freeze of the
 * output (a soundbar relocking, a CEC blip) or a starved queue cannot look like a slow box. A head that does not move
 * at all is a lost output, not a slow one, and is not judged either. One warm-up window first.
 *
 * An output that keeps more inside itself than Arc may queue runs dry about once a second although Arc has sound
 * waiting. The caller marks those windows, and they count as slow from [SLOW_RATE_RAN_DRY] down. A player thread that
 * stood still longer than [MAX_NOTE_GAP_NANOS] let the output run dry itself, so a dry window with such a gap is not
 * judged.
 */
internal class IecHeadRateCheck(
    private val windowNanos: Long = WINDOW_NANOS,
    private val windowsNeeded: Int = WINDOWS_NEEDED,
) {
    private var startNanos = NOT_STARTED
    private var startHead = 0L
    private var windowFull = true
    private var windowRanDry = false
    private var windowHasGap = false
    private var lastNoteNanos = NOT_STARTED
    private var warmedUp = false

    /** Slow full windows in a row so far. */
    var offWindows = 0
        private set

    /** The last measured share of the expected rate, 1.0 before any measurement. */
    var lastRate: Double = 1.0
        private set

    /** Whether the last finished window kept the track full, so its rate was judged. */
    var lastWindowFull = false
        private set

    /** Whether the last finished window ran under the slow mark, judged or not. */
    var lastWindowSlow = false
        private set

    /** Finished windows after the warm-up; a caller logs each one when this grows. */
    var windowsMeasured = 0
        private set

    fun reset() {
        startNanos = NOT_STARTED
        windowFull = true
        windowRanDry = false
        windowHasGap = false
        lastNoteNanos = NOT_STARTED
        warmedUp = false
        offWindows = 0
    }

    /**
     * True once the head has run slow for the needed full windows in a row. Any unsteady moment starts over; a window
     * in which the track was not kept full is measured but not judged, and breaks the run.
     */
    fun note(
        nowNanos: Long,
        headFrames: Long,
        expectedFramesPerSecond: Int,
        steady: Boolean,
        full: Boolean,
        ranDry: Boolean = false
    ): Boolean {
        if (!steady || expectedFramesPerSecond <= 0) {
            reset()
            return false
        }
        val gap = lastNoteNanos != NOT_STARTED && nowNanos - lastNoteNanos > MAX_NOTE_GAP_NANOS
        lastNoteNanos = nowNanos
        if (startNanos == NOT_STARTED || headFrames < startHead) {
            startNanos = nowNanos
            startHead = headFrames
            windowFull = full
            windowRanDry = ranDry
            windowHasGap = false
            return false
        }
        windowFull = windowFull && full
        windowRanDry = windowRanDry || ranDry
        windowHasGap = windowHasGap || gap
        val elapsed = nowNanos - startNanos
        if (elapsed < windowNanos) return false
        val rate = (headFrames - startHead).toDouble() * 1_000_000_000.0 / elapsed / expectedFramesPerSecond
        val judged = windowFull && headFrames > startHead && !(windowRanDry && windowHasGap)
        val slow = rate < if (windowRanDry) SLOW_RATE_RAN_DRY else SLOW_RATE
        startNanos = nowNanos
        startHead = headFrames
        windowFull = full
        windowRanDry = false
        windowHasGap = false
        if (!warmedUp) {
            warmedUp = true
            return false
        }
        lastRate = rate
        lastWindowFull = judged
        lastWindowSlow = slow
        windowsMeasured++
        offWindows = if (judged && slow) offWindows + 1 else 0
        return offWindows >= windowsNeeded
    }

    companion object {
        const val WINDOW_NANOS = 2_500_000_000L
        const val WINDOWS_NEEDED = 3
        const val SLOW_RATE = 0.85
        const val SLOW_RATE_RAN_DRY = 0.92

        /** The play cap at its top is about this much above what a deep but healthy output (300 ms) keeps inside. */
        const val MAX_NOTE_GAP_NANOS = 150_000_000L
        private const val NOT_STARTED = Long.MIN_VALUE
    }
}
