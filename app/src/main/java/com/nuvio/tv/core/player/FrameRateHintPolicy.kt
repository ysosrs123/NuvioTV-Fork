package com.nuvio.tv.core.player

import androidx.media3.common.C
import com.nuvio.tv.data.local.FrameRateMatchingMode

/**
 * The frame-rate hint Media3 gives the display. With matching Off Arc asks for no rate at all: a TV that calls 50 and
 * 60 Hz seamless would otherwise switch at every play and pause. With matching on, Arc's own switch does the work and
 * the film player gives no hint either, so the two never fight. Trailers have no switch of their own, so they keep the
 * seamless hint while matching is on.
 */
object FrameRateHintPolicy {
    const val PLAYER_STRATEGY: Int = C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF

    fun trailerStrategy(mode: FrameRateMatchingMode?): Int =
        if (mode == null || mode == FrameRateMatchingMode.OFF) C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
        else C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS
}
