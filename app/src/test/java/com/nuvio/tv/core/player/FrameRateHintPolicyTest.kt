package com.nuvio.tv.core.player

import androidx.media3.common.C
import com.nuvio.tv.core.player.amlfel.FelFrameRateHint
import com.nuvio.tv.data.local.FrameRateMatchingMode
import org.junit.Assert.assertEquals
import org.junit.Test

class FrameRateHintPolicyTest {

    @Test fun `the film player never gives the display a rate hint, whatever the matching setting`() {
        assertEquals(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF, FrameRateHintPolicy.PLAYER_STRATEGY)
    }

    @Test fun `pause and resume with matching Off make no mode request`() {
        val calls = mutableListOf<Float>()
        val hint = FelFrameRateHint<String> { _, rate -> calls += rate }
        hint.onStrategy(FrameRateHintPolicy.PLAYER_STRATEGY)
        hint.onOutput("surface")
        hint.onFrameRate(25f)
        hint.onStarted()
        hint.onStopped()
        hint.onStarted()
        hint.onStopped()
        hint.onOutput(null)
        assertEquals(emptyList<Float>(), calls)
    }

    @Test fun `trailers follow the setting, Off or not loaded yet gives no hint, on keeps the seamless hint`() {
        assertEquals(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF, FrameRateHintPolicy.trailerStrategy(FrameRateMatchingMode.OFF))
        assertEquals(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF, FrameRateHintPolicy.trailerStrategy(null))
        assertEquals(
            C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS,
            FrameRateHintPolicy.trailerStrategy(FrameRateMatchingMode.START)
        )
        assertEquals(
            C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS,
            FrameRateHintPolicy.trailerStrategy(FrameRateMatchingMode.START_STOP)
        )
    }
}
