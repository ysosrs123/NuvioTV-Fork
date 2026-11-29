package com.nuvio.tv.ui.screens.player

import androidx.media3.common.PlaybackException

/**
 * A live stream that fell out of its window starts again at the live point. Each stream has a small allowance of
 * restarts; it is given back only after the stream has really played for a while since the last restart. A stream
 * that keeps falling out uses it up, and the usual error handling takes over.
 */
internal class LiveWindowRecovery(
    private val allowance: Int = ALLOWANCE,
    private val healthyPlayMs: Long = HEALTHY_PLAY_MS,
) {
    private var used = 0
    private var playedMs = 0L
    private var playingSinceMs: Long? = null

    @Synchronized
    fun onPlayingChanged(isPlaying: Boolean, nowMs: Long) {
        val since = playingSinceMs
        if (isPlaying) {
            if (since == null) playingSinceMs = nowMs
        } else if (since != null) {
            playedMs += (nowMs - since).coerceAtLeast(0L)
            playingSinceMs = null
        }
    }

    @Synchronized
    fun shouldRecover(errorCode: Int, nowMs: Long): Boolean {
        if (errorCode != PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) return false
        val since = playingSinceMs
        val played = playedMs + if (since != null) (nowMs - since).coerceAtLeast(0L) else 0L
        if (played >= healthyPlayMs) used = 0
        if (used >= allowance) return false
        used++
        playedMs = 0L
        if (since != null) playingSinceMs = nowMs
        return true
    }

    @Synchronized
    fun reset() {
        used = 0
        playedMs = 0L
        playingSinceMs = null
    }

    companion object {
        const val ALLOWANCE = 3
        const val HEALTHY_PLAY_MS = 120_000L
    }
}
