package com.nuvio.tv.ui.screens.player

/**
 * Write errors soon after the HDMI output came back usually mean the output was still settling, so passthrough gets one
 * more try before the film is decoded.
 */
internal object ReplugPassthroughRetry {
    /**
     * Errors in the first 8 s after a change are left alone ([AudioSinkStuckDetector.OUTPUT_CHANGE_SETTLE_MS]). The rest
     * of the window is time for the TV and receiver to link up again and for the viewer to press play.
     */
    const val WINDOW_MS = 30_000L

    /** One recovery for the try itself and one for decoding if it fails; these errors never end playback by themselves. */
    const val RECOVERIES_NEEDED = 2

    fun allowed(
        reason: AudioSinkStuckDetector.Reason,
        nowMs: Long,
        hdmiReturnedAtMs: Long,
        retriedReturnAtMs: Long,
        recoveriesLeft: Int
    ): Boolean = reason == AudioSinkStuckDetector.Reason.RECOVERABLE_WRITE_ERRORS &&
        recoveriesLeft >= RECOVERIES_NEEDED &&
        hdmiReturnedAtMs > 0L &&
        hdmiReturnedAtMs != retriedReturnAtMs &&
        nowMs - hdmiReturnedAtMs in 0L..WINDOW_MS
}
