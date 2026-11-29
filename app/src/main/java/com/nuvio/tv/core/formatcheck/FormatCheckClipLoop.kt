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
}
