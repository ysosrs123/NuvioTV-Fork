package com.nuvio.tv.ui.brand

import kotlin.math.max

/**
 * Where the entrance's picture is, in seconds, when it has a sound to keep up with. The sound is the clock: its
 * player reports what has reached the speakers, so a slow cold start and the delay of the TV or soundbar both land
 * on the picture instead of leaving the sound behind it. Until the sound is heard the picture holds its first frame,
 * dark anyway; a sound that never comes is let go after [waitLimit], and one that fails is let go at once. From then
 * on the picture runs on its own from where it was.
 */
internal class IntroPace(private val waitLimit: Float = WaitLimitSeconds) {
    private var following = false
    private var holding = false
    private var ownFrom = Float.NaN
    private var last = 0f

    /**
     * [own] is the time since the first frame. [heard] is the sound's position: null for an entrance without sound or
     * a sound that failed, NaN while the sound is not heard yet.
     */
    fun clock(own: Float, heard: Float?): Float {
        val next = when {
            !ownFrom.isNaN() -> own - ownFrom
            heard == null && !following && !holding -> own
            heard == null -> { ownFrom = own - last; last }
            !heard.isNaN() -> { following = true; max(last, heard) }
            following -> last
            own >= waitLimit -> { ownFrom = own - last; last }
            else -> { holding = true; 0f }
        }
        last = max(last, next)
        return last
    }

    companion object {
        const val WaitLimitSeconds = 1.5f
    }
}
