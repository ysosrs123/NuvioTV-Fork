package com.nuvio.tv.ui.screens.player

/**
 * Decides whether a playback freeze (READY and playing, position not moving) gets one re-seek to the same position.
 * At most [maxPerStream] per stream, never two within [minGapMs].
 */
internal class PositionStallRecovery(
    private val maxPerStream: Int = 3,
    private val minGapMs: Long = 10_000L
) {
    private var streamKey: String? = null
    private var count = 0
    private var lastAtMs = Long.MIN_VALUE

    val reseekCount: Int get() = count

    fun shouldReseek(
        nowMs: Long,
        streamKey: String,
        seekable: Boolean,
        userSeeking: Boolean
    ): Boolean {
        if (streamKey != this.streamKey) {
            this.streamKey = streamKey
            count = 0
            lastAtMs = Long.MIN_VALUE
        }
        if (!seekable || userSeeking) return false
        if (count >= maxPerStream) return false
        if (lastAtMs != Long.MIN_VALUE && nowMs - lastAtMs < minGapMs) return false
        count++
        lastAtMs = nowMs
        return true
    }
}
