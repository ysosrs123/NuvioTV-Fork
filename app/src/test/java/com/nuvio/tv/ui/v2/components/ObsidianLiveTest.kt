package com.nuvio.tv.ui.v2.components

import com.nuvio.tv.ui.v2.quality.VisualQualityTier
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ObsidianLiveTest {
    @After fun reset() = ObsidianLive.resetForTest()

    @Test
    fun `live runs only on pop-ups with Android 13, live blur and the Maximum level, never during a film`() {
        assertTrue(ObsidianLive.gate(33, liveBlur = true, tier = VisualQualityTier.MAXIMUM, role = GlassRole.MODAL, playback = false))
        assertFalse(ObsidianLive.gate(32, liveBlur = true, tier = VisualQualityTier.MAXIMUM, role = GlassRole.MODAL, playback = false))
        assertFalse(ObsidianLive.gate(34, liveBlur = false, tier = VisualQualityTier.MAXIMUM, role = GlassRole.MODAL, playback = false))
        assertFalse(ObsidianLive.gate(34, liveBlur = true, tier = VisualQualityTier.ENHANCED, role = GlassRole.MODAL, playback = false))
        assertFalse(ObsidianLive.gate(34, liveBlur = true, tier = VisualQualityTier.MAXIMUM, role = GlassRole.NAVIGATION, playback = false))
        assertFalse(ObsidianLive.gate(34, liveBlur = true, tier = VisualQualityTier.MAXIMUM, role = GlassRole.MODAL, playback = true))
    }

    @Test
    fun `two slow makes turn live off for the session`() {
        ObsidianLive.recordMake(3)
        ObsidianLive.recordMake(12)
        assertTrue(ObsidianLive.allowed())
        ObsidianLive.recordMake(9)
        assertFalse(ObsidianLive.allowed())
    }

    @Test
    fun `one passing error does not end live, three do`() {
        ObsidianLive.recordFailure()
        ObsidianLive.recordFailure()
        assertTrue(ObsidianLive.allowed())
        ObsidianLive.recordFailure()
        assertFalse(ObsidianLive.allowed())
    }

    @Test
    fun `panes over half the screen keep the every-box edge`() {
        assertTrue(ObsidianLive.fits(1600, 1200, 3840, 2160))
        assertFalse(ObsidianLive.fits(3840, 2160, 3840, 2160))
        assertFalse(ObsidianLive.fits(2800, 1600, 3840, 2160))
        assertFalse(ObsidianLive.fits(0, 100, 3840, 2160))
    }

    @Test
    fun `the picture is made after the pop-up has opened and fades in briefly`() {
        assertTrue(ObsidianLive.SETTLE_MS > ObsidianGlass.GLINT_MS)
        assertTrue(ObsidianLive.SETTLE_MS <= 600L)
        assertTrue(ObsidianLive.FADE_MS in 100..250)
    }

    @Test
    fun `the shader avoids pow on values that can be negative`() {
        assertFalse(ObsidianLive.SHADER.contains("pow((u"))
    }
}
