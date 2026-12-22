package com.nuvio.tv.ui.brand

import com.nuvio.tv.domain.model.IntroStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArcOfLightTimelineTest {

    @Test
    fun `the light runs from its start to its landing without slowing and stays there`() {
        assertEquals(0f, ArcOfLightTimeline.arcProgress(ArcOfLightTimeline.ArcStart), 0.001f)
        assertTrue(ArcOfLightTimeline.arcProgress(198 / 60f) < 0.95f)
        assertEquals(1f, ArcOfLightTimeline.arcProgress(ArcOfLightTimeline.ArcLand), 0.001f)
        assertEquals(1f, ArcOfLightTimeline.arcProgress(ArcOfLightTimeline.Settled), 0f)
        var last = 0f
        for (frame in 54..204) {
            val now = ArcOfLightTimeline.arcProgress(frame / 60f)
            assertTrue("frame $frame", now >= last)
            last = now
        }
    }

    @Test
    fun `letters wait dim and light in reading order`() {
        for (i in 0 until ArcOfLightTimeline.LetterCount) {
            assertEquals(0f, ArcOfLightTimeline.letterAlpha(i, 0f), 0f)
            assertEquals(ArcOfLightTimeline.DimLetter, ArcOfLightTimeline.letterAlpha(i, 1.5f), 0.001f)
            assertEquals(1f, ArcOfLightTimeline.letterAlpha(i, ArcOfLightTimeline.Settled), 0f)
            assertEquals(0f, ArcOfLightTimeline.letterDrop(i, ArcOfLightTimeline.Settled), 0f)
        }
        val halfway = 2.2f
        for (i in 1 until ArcOfLightTimeline.LetterCount) {
            assertTrue(ArcOfLightTimeline.letterAlpha(i - 1, halfway) >= ArcOfLightTimeline.letterAlpha(i, halfway))
        }
        assertTrue(ArcOfLightTimeline.letterAlpha(0, halfway) > 0.9f)
        assertTrue(ArcOfLightTimeline.letterAlpha(7, halfway) < 0.2f)
    }

    @Test
    fun `the head and the glint are gone once the picture has settled`() {
        assertEquals(0f, ArcOfLightTimeline.headAlpha(0.5f), 0f)
        assertEquals(1f, ArcOfLightTimeline.headAlpha(2f), 0.001f)
        assertEquals(0f, ArcOfLightTimeline.headAlpha(ArcOfLightTimeline.Settled), 0f)
        assertEquals(0f, ArcOfLightTimeline.glintScale(3f), 0f)
        assertEquals(1f, ArcOfLightTimeline.glintScale(216 / 60f), 0.001f)
        assertEquals(0f, ArcOfLightTimeline.glintScale(ArcOfLightTimeline.Settled), 0f)
        assertEquals(ArcOfLightTimeline.SettledArc, ArcOfLightTimeline.arcAlpha(ArcOfLightTimeline.Settled), 0.001f)
    }

    @Test
    fun `the glows rise, ease back a little and never leave their range`() {
        assertEquals(0f, ArcOfLightTimeline.lowGlow(0f), 0f)
        assertEquals(0.62f, ArcOfLightTimeline.lowGlow(170 / 60f), 0.001f)
        assertEquals(0.50f, ArcOfLightTimeline.lowGlow(ArcOfLightTimeline.Settled), 0.001f)
        assertEquals(0.34f, ArcOfLightTimeline.sideGlow(150 / 60f), 0.001f)
        assertEquals(0.26f, ArcOfLightTimeline.sideGlow(ArcOfLightTimeline.Settled), 0.001f)
        for (frame in 0..400) {
            assertTrue(ArcOfLightTimeline.lowGlow(frame / 60f) in 0f..0.621f)
            assertTrue(ArcOfLightTimeline.sideGlow(frame / 60f) in 0f..0.341f)
        }
    }

    @Test
    fun `the easing curve meets its ends and its middle`() {
        assertEquals(0f, ArcOfLightTimeline.bezier(0.65f, 0f, 0.35f, 1f, 0f), 0f)
        assertEquals(1f, ArcOfLightTimeline.bezier(0.65f, 0f, 0.35f, 1f, 1f), 0f)
        assertEquals(0.5f, ArcOfLightTimeline.bezier(0.65f, 0f, 0.35f, 1f, 0.5f), 0.001f)
        assertEquals(0.3f, ArcOfLightTimeline.bezier(0f, 0f, 1f, 1f, 0.3f), 0.001f)
    }

    @Test
    fun `a coloured theme glows in its main and deep colour`() {
        val ocean = ArcOfLightColours.from(0x8BDEFF, 0x1E88E5, 0x1565C0)
        assertEquals(0x1E88E5, ocean.lowGlow)
        assertEquals(0x1565C0, ocean.sideGlow)
        assertEquals(0x1E88E5, ocean.arcTail)
        assertEquals(0x8BDEFF, ocean.arcMiddle)
        assertEquals(0x8BDEFF, ocean.glintHalo)
        assertTrue(ArcOfLightColours.saturation(ocean.arcHead) < ArcOfLightColours.saturation(ocean.arcMiddle))
    }

    @Test
    fun `a pale theme glows in its darkest tone`() {
        val white = ArcOfLightColours.from(0xFFFFFF, 0xE0E0E0, 0x969DA8)
        assertEquals(0x969DA8, white.arcTail)
        assertTrue((white.lowGlow and 0xFF) < 0xA8)
        assertTrue((white.sideGlow and 0xFF) < (white.lowGlow and 0xFF))
        assertEquals(0xFFFFFF, white.glintCore)
    }

    @Test
    fun `mixing meets both ends`() {
        assertEquals(0x102030, ArcOfLightColours.mix(0x102030, 0xFFFFFF, 0f))
        assertEquals(0xFFFFFF, ArcOfLightColours.mix(0x102030, 0xFFFFFF, 1f))
        assertEquals(0x808080, ArcOfLightColours.mix(0x000000, 0xFFFFFF, 0.5f))
    }

    @Test
    fun `an unknown or missing stored style is Arc of light`() {
        assertEquals(IntroStyle.ARC_OF_LIGHT, IntroStyle.decode(null))
        assertEquals(IntroStyle.ARC_OF_LIGHT, IntroStyle.decode("SOMETHING_ELSE"))
        assertEquals(IntroStyle.IGNITION, IntroStyle.decode("IGNITION"))
    }
}
