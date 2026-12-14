package com.nuvio.tv.ui.v2.components

import androidx.compose.ui.graphics.Color
import com.nuvio.tv.ui.v2.quality.VisualQualityTier
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiquidLensTest {
    @After fun reset() = LiquidLens.resetForTest()

    @Test
    fun `the lens runs only on pop-ups with Android 13, live blur and the Maximum level, never in playback`() {
        assertTrue(LiquidLens.gate(33, liveBlur = true, tier = VisualQualityTier.MAXIMUM, role = GlassRole.MODAL, playback = false))
        assertFalse(LiquidLens.gate(32, liveBlur = true, tier = VisualQualityTier.MAXIMUM, role = GlassRole.MODAL, playback = false))
        assertFalse(LiquidLens.gate(34, liveBlur = false, tier = VisualQualityTier.MAXIMUM, role = GlassRole.MODAL, playback = false))
        assertFalse(LiquidLens.gate(34, liveBlur = true, tier = VisualQualityTier.ENHANCED, role = GlassRole.MODAL, playback = false))
        assertFalse(LiquidLens.gate(34, liveBlur = true, tier = VisualQualityTier.PERFORMANCE, role = GlassRole.MODAL, playback = false))
        assertFalse(LiquidLens.gate(34, liveBlur = true, tier = VisualQualityTier.MAXIMUM, role = GlassRole.PANEL, playback = false))
        assertFalse(LiquidLens.gate(34, liveBlur = true, tier = VisualQualityTier.MAXIMUM, role = GlassRole.NAVIGATION, playback = false))
        assertFalse(LiquidLens.gate(34, liveBlur = true, tier = VisualQualityTier.MAXIMUM, role = GlassRole.MODAL, playback = true))
        assertTrue(LiquidLens.on(34, liveBlur = true, tier = VisualQualityTier.MAXIMUM, role = GlassRole.MODAL, playback = false))
    }

    @Test
    fun `a frame counts as slow only past 8 ms over its budget`() {
        val budget = 16_666_667L
        assertFalse(LiquidLens.slowFrame(budget, budget))
        assertFalse(LiquidLens.slowFrame(budget + 8_000_000L, budget))
        assertTrue(LiquidLens.slowFrame(budget + 8_000_001L, budget))
        assertTrue(LiquidLens.slowFrame(budget * 2, budget))
    }

    @Test
    fun `an opening is slow with two late frames, and two slow openings turn the lens off`() {
        val budget = 16_666_667L
        assertFalse(LiquidLens.slowOpen(listOf(budget, budget * 2, budget), budget))
        assertTrue(LiquidLens.slowOpen(listOf(budget * 2, budget, budget * 3), budget))
        LiquidLens.recordOpen(false)
        LiquidLens.recordOpen(true)
        assertTrue(LiquidLens.allowed())
        LiquidLens.recordOpen(true)
        assertFalse(LiquidLens.allowed())
        assertFalse(LiquidLens.on(34, liveBlur = true, tier = VisualQualityTier.MAXIMUM, role = GlassRole.MODAL, playback = false))
    }

    @Test
    fun `three failures turn the lens off`() {
        LiquidLens.recordFailure()
        LiquidLens.recordFailure()
        assertTrue(LiquidLens.allowed())
        LiquidLens.recordFailure()
        assertFalse(LiquidLens.allowed())
    }

    @Test
    fun `panes over half the screen keep the panel`() {
        assertTrue(LiquidLens.fits(1560, 1120, 3840, 2160))
        assertFalse(LiquidLens.fits(3840, 2160, 3840, 2160))
        assertFalse(LiquidLens.fits(2800, 1600, 3840, 2160))
        assertFalse(LiquidLens.fits(0, 100, 3840, 2160))
    }

    @Test
    fun `the bend stays in a 30 dp band and never reaches past the middle`() {
        assertEquals(90f, LiquidLens.band(400f, 3f, capsule = false), 0f)
        assertEquals(60f, LiquidLens.band(60f, 3f, capsule = false), 0f)
        assertEquals(90f, LiquidLens.reach(400f, 3f, capsule = false), 0f)
        assertEquals(45f, LiquidLens.reach(60f, 3f, capsule = false), 0f)
        assertEquals(48f, LiquidLens.band(48f, 3f, capsule = true), 0f)
        assertTrue(LiquidLens.ZOOM in 1.02f..1.07f)
        assertTrue(LiquidLens.CAPSULE_ZOOM in 1.04f..1.12f)
    }

    @Test
    fun `picture behind has no cast, Black is smoked and every other tint a colour cast`() {
        assertEquals(0f, LiquidLens.castMode(null), 0f)
        assertEquals(2f, LiquidLens.castMode(Color(0xFF0E0F12)), 0f)
        assertEquals(1f, LiquidLens.castMode(Color(0xFF3A5478)), 0f)
        assertEquals(1f, LiquidLens.castMode(Color(0xFF5E646C)), 0f)
    }

    @Test
    fun `the panel waiting for its lens has the darkening of the lens's middle`() {
        assertEquals(LiquidLens.MIDDLE, LiquidLens.standIn(null).alpha, .01f)
        assertTrue(LiquidLens.standIn(Color(0xFF0E0F12)).alpha > LiquidLens.standIn(null).alpha)
        assertTrue(LiquidLens.FADE_MS in 200..250)
        assertEquals(null, LiquidLens.standInCast(null))
        assertEquals(null, LiquidLens.standInCast(Color(0xFF0E0F12)))
        val cast = LiquidLens.standInCast(Color(0xFF3A5478))!!
        assertTrue(cast.blue > cast.red && cast.blue <= .86f + .01f)
    }

    @Test
    fun `the shader declares every value the lens sets`() {
        listOf("shader face", "float2 size", "float radius", "float dp", "float band", "float reach", "float split",
            "float lift", "float zoom", "float middle", "float rim", "float3 hue", "float tintMode",
            "float reveal", "float rimOnly").forEach {
            assertTrue(it, "uniform $it;" in LiquidLens.SHADER)
        }
    }
}
