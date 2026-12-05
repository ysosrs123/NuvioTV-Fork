package com.nuvio.tv.ui.v2.atmosphere

import com.nuvio.tv.core.atmosphere.AtmosphereBudget
import com.nuvio.tv.core.atmosphere.AtmosphereReadout
import com.nuvio.tv.core.atmosphere.AtmosphereResolver
import com.nuvio.tv.core.atmosphere.AtmosphereSurroundings
import com.nuvio.tv.core.image.HomeLoadLevel
import com.nuvio.tv.core.image.homeLoadLevel
import com.nuvio.tv.domain.model.AtmosphereMode
import com.nuvio.tv.domain.model.AtmosphereSettings
import com.nuvio.tv.domain.model.AtmosphereTheme
import com.nuvio.tv.ui.v2.quality.VisualQualityTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class AtmosphereTvPanelTest {
    private fun stepsDownAt(refreshRate: Float, everyOther: Boolean, frameSeconds: Float, seconds: Float = 30f): Boolean {
        val steps = AtmosStepDown(atmosFrameSeconds(refreshRate, everyOther))
        var changed = false
        var t = 0f
        while (t < seconds) {
            if (steps.frame(frameSeconds)) changed = true
            t += frameSeconds
        }
        return changed
    }

    @Test
    fun `a fast panel is held to 60 Hz, a slower one keeps its own rate`() {
        assertEquals(1f / 60f, atmosFrameSeconds(60f, false), 1e-6f)
        assertEquals(1f / 60f, atmosFrameSeconds(120f, false), 1e-6f)
        assertEquals(1f / 60f, atmosFrameSeconds(144f, false), 1e-6f)
        assertEquals(1f / 50f, atmosFrameSeconds(50f, false), 1e-6f)
        assertEquals(1f / 24f, atmosFrameSeconds(24f, false), 1e-6f)
        assertEquals(2f / 60f, atmosFrameSeconds(60f, true), 1e-6f)
        assertEquals(2f / 60f, atmosFrameSeconds(144f, true), 1e-6f)
    }

    @Test
    fun `60 frames a second on a 120 or 144 Hz panel is not late`() {
        assertFalse(stepsDownAt(60f, false, 1f / 60f))
        assertFalse(stepsDownAt(120f, false, 1f / 60f))
        assertFalse(stepsDownAt(144f, false, 1f / 60f))
        assertFalse(stepsDownAt(144f, false, 1f / 48f))
        // What 1672 did on a 144 Hz panel: 60 frames a second counted as late.
        val old = AtmosStepDown(1f / 144f)
        var changed = false
        repeat(60 * 30) { if (old.frame(1f / 60f)) changed = true }
        assertTrue(changed)
    }

    @Test
    fun `frames really late at 60 Hz still step down on every panel`() {
        assertTrue(stepsDownAt(60f, false, 0.033f))
        assertTrue(stepsDownAt(120f, false, 0.033f))
        assertTrue(stepsDownAt(144f, false, 0.033f))
    }

    @Test
    fun `every other frame doubles the allowance`() {
        assertFalse(stepsDownAt(60f, true, 1f / 30f))
        assertFalse(stepsDownAt(144f, true, 1f / 30f))
        assertFalse(stepsDownAt(144f, true, 2f / 144f))
        assertTrue(stepsDownAt(60f, true, 0.066f))
        assertTrue(stepsDownAt(144f, true, 0.066f))
    }

    private val around = AtmosphereSurroundings(
        v2Interface = true,
        budget = AtmosphereBudget.ENHANCED,
        reducedMotion = false,
        calmDisplay = false,
        introAnimation = true,
        introSound = true,
        southern = true
    )
    private val always = AtmosphereSettings(mode = AtmosphereMode.ALWAYS, alwaysTheme = AtmosphereTheme.STORM)
    private val day = LocalDateTime.of(2026, 7, 9, 20, 0)

    @Test
    fun `the settings page says why nothing moves`() {
        val moving = AtmosphereResolver.resolve(always, day, around)
        assertNull(atmosphereQuiet(moving, hot = false, offAfterSlowFrames = false))
        assertEquals(AtmosphereQuiet.SLOW_FRAMES, atmosphereQuiet(moving, hot = false, offAfterSlowFrames = true))
        assertEquals(AtmosphereQuiet.HOT, atmosphereQuiet(moving, hot = true, offAfterSlowFrames = false))
        assertEquals(AtmosphereQuiet.HOT, atmosphereQuiet(moving, hot = true, offAfterSlowFrames = true))

        val noAnimations = AtmosphereResolver.resolve(always, day, around.copy(reducedMotion = true))
        assertFalse(noAnimations!!.moving)
        assertEquals(AtmosphereQuiet.ANIMATIONS_OFF, atmosphereQuiet(noAnimations, hot = false, offAfterSlowFrames = false))
        assertEquals(AtmosphereQuiet.ANIMATIONS_OFF, atmosphereQuiet(noAnimations, hot = true, offAfterSlowFrames = true))

        val small = AtmosphereResolver.resolve(always, day, around.copy(budget = AtmosphereBudget.STATIC, reducedMotion = true))
        assertEquals(AtmosphereQuiet.SMALL_DEVICE, atmosphereQuiet(small, hot = true, offAfterSlowFrames = true))

        assertNull(atmosphereQuiet(null, hot = true, offAfterSlowFrames = true))
        assertEquals(
            AtmosphereQuiet.ANIMATIONS_OFF,
            atmosphereQuiet(AtmosphereBudget.PERFORMANCE, reducedMotion = true, hot = false, offAfterSlowFrames = false)
        )
    }

    @Test
    fun `a 3 GB quad-core TV is not a small box, only the low-RAM flag or missing cores make it one`() {
        val threeGb = 3L * 1024 * 1024 * 1024
        assertEquals(HomeLoadLevel.Full, homeLoadLevel(threeGb, lowRamDevice = false, cores = 4))
        assertEquals(HomeLoadLevel.Small, homeLoadLevel(threeGb, lowRamDevice = true, cores = 4))
        assertEquals(HomeLoadLevel.Small, homeLoadLevel(threeGb, lowRamDevice = false, cores = 2))
        VisualQualityTier.entries.forEach {
            assertTrue(atmosphereBudget(it, HomeLoadLevel.Full) != AtmosphereBudget.STATIC)
            assertEquals(AtmosphereBudget.STATIC, atmosphereBudget(it, HomeLoadLevel.Small))
        }
    }

    @Test
    fun `the report line says what Atmosphere decided`() {
        assertEquals(
            "screen 144 Hz, animator 0, budget enhanced, moving no (animations off)",
            AtmosphereReadout.line(144f, 0f, AtmosphereBudget.ENHANCED, true, false, null, false, 1f, false, false)
        )
        assertEquals(
            "screen 59.94 Hz, animator 1, budget maximum, moving yes, drawn at 59.94 Hz, effects 0.5, off until restart",
            AtmosphereReadout.line(59.94f, 1f, AtmosphereBudget.MAXIMUM, false, true, 59.94f, false, 0.5f, false, true)
        )
        assertEquals(
            "screen ?, animator 0.5, budget static, moving no, drawn at 120 Hz every other frame, effects 1, resting while hot",
            AtmosphereReadout.line(null, 0.5f, AtmosphereBudget.STATIC, false, false, 120f, true, 1f, true, false)
        )
        assertEquals(
            "screen 60 Hz, animator ?, budget performance, moving no theme",
            AtmosphereReadout.line(60f, null, AtmosphereBudget.PERFORMANCE, false, null, null, false, 1f, false, false)
        )
        assertEquals(
            "screen 60 Hz, animator 1, budget enhanced, moving not V2",
            AtmosphereReadout.line(60f, 1f, AtmosphereBudget.ENHANCED, false, null, null, false, 1f, false, false, v2 = false)
        )
    }

    @Test
    fun `what Home's layer measured is cleared when it no longer applies`() {
        AtmosphereReadout.offForSession = false
        AtmosphereReadout.scene(AtmosphereBudget.ENHANCED, reducedMotion = false, moving = true, v2 = true)
        AtmosphereReadout.layer(144f, everyOther = true)
        AtmosphereReadout.stepScale = 0.5f
        AtmosphereReadout.hot = true
        assertEquals(
            "screen 144 Hz, animator 1, budget enhanced, moving yes, drawn at 144 Hz every other frame, effects 0.5, resting while hot",
            AtmosphereReadout.line(144f, 1f)
        )
        AtmosphereReadout.layerGone()
        assertEquals("screen 144 Hz, animator 1, budget enhanced, moving yes", AtmosphereReadout.line(144f, 1f))
        AtmosphereReadout.layer(60f, everyOther = false)
        AtmosphereReadout.hot = true
        AtmosphereReadout.scene(AtmosphereBudget.ENHANCED, reducedMotion = true, moving = false, v2 = true)
        assertEquals("screen 60 Hz, animator 0, budget enhanced, moving no (animations off)", AtmosphereReadout.line(60f, 0f))
    }

    @Test
    fun `a forecast stuck near the limit does not rest the effects unless the system says it is hot`() {
        assertFalse(atmosTooHot(0.97f, 0))
        assertFalse(atmosTooHot(1.2f, 1))
        assertFalse(atmosTooHot(0.97f, -1))
        assertTrue(atmosTooHot(0.95f, 2))
        assertTrue(atmosTooHot(1.1f, 3))
        assertFalse(atmosTooHot(0.9f, 4))
        assertFalse(atmosTooHot(Float.NaN, 4))
    }

    @Test
    fun `the report line carries the heat reading, cleared with Home's layer`() {
        assertEquals(
            "screen 144 Hz, animator 1, budget enhanced, moving yes, drawn at 144 Hz, effects 1, heat 0.97 status none",
            AtmosphereReadout.line(144f, 1f, AtmosphereBudget.ENHANCED, false, true, 144f, false, 1f, false, false,
                heatHeadroom = 0.97f, thermalStatus = 0)
        )
        assertEquals(
            "screen 60 Hz, animator 1, budget enhanced, moving yes, heat ? status moderate",
            AtmosphereReadout.line(60f, 1f, AtmosphereBudget.ENHANCED, false, true, null, false, 1f, false, false,
                thermalStatus = 2)
        )
        AtmosphereReadout.offForSession = false
        AtmosphereReadout.scene(AtmosphereBudget.ENHANCED, reducedMotion = false, moving = true, v2 = true)
        AtmosphereReadout.heat(1.02f, 3)
        assertTrue(AtmosphereReadout.line(60f, 1f).endsWith("heat 1.02 status severe"))
        AtmosphereReadout.layerGone()
        assertEquals("screen 60 Hz, animator 1, budget enhanced, moving yes", AtmosphereReadout.line(60f, 1f))
    }
}
