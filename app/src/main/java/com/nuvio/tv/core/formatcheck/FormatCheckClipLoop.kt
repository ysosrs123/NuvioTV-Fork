package com.nuvio.tv.core.formatcheck

/**
 * A clip is shown again by going back to its start when it ends. A repeat mode would have the player line up
 * copy after copy of a short clip ahead of time, each with its own loading thread.
 */
object FormatCheckClipLoop {
    fun restartsAtEnd(checkRunning: Boolean, ended: Boolean, pictureShown: Boolean): Boolean =
        checkRunning && ended && pictureShown

    /** The decoder never signalled the end and the clock ran past it. */
    fun restartsPastEnd(checkRunning: Boolean, overrunMs: Long, graceMs: Long, pictureShown: Boolean): Boolean =
        checkRunning && pictureShown && overrunMs >= graceMs

    const val NEAR_END_MS = 250L
    const val HOLD_AT_END_MS = 700L

    /** The clip stands at its end and no end is reported, as with an output that keeps the last sound to itself. */
    class EndHold {
        private var sinceMs = -1L

        fun restarts(checkRunning: Boolean, playing: Boolean, remainingMs: Long, pictureShown: Boolean, nowMs: Long): Boolean {
            if (!checkRunning || !playing || !pictureShown || remainingMs > NEAR_END_MS) {
                sinceMs = -1L
                return false
            }
            if (sinceMs < 0L) sinceMs = nowMs
            if (nowMs - sinceMs < HOLD_AT_END_MS) return false
            sinceMs = -1L
            return true
        }
    }
}
