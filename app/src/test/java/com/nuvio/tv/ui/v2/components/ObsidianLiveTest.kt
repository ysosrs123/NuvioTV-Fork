package com.nuvio.tv.ui.v2.components

import com.nuvio.tv.ui.v2.quality.VisualQualityTier
import org.junit.After
import java.io.File
import org.junit.Assert.assertArrayEquals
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
    fun `two slow fades turn live off for the session`() {
        ObsidianLive.recordOpen(false)
        ObsidianLive.recordOpen(true)
        assertTrue(ObsidianLive.allowed())
        ObsidianLive.recordOpen(true)
        assertFalse(ObsidianLive.allowed())
    }

    @Test
    fun `the debug switch turns live on only where the gate allows it`() {
        assertFalse(ObsidianLive.on(34, liveBlur = true, tier = VisualQualityTier.MAXIMUM, role = GlassRole.MODAL, playback = false, debug = false))
        assertTrue(ObsidianLive.on(34, liveBlur = true, tier = VisualQualityTier.MAXIMUM, role = GlassRole.MODAL, playback = false, debug = true))
        assertFalse(ObsidianLive.on(34, liveBlur = true, tier = VisualQualityTier.ENHANCED, role = GlassRole.MODAL, playback = false, debug = true))
        assertFalse(ObsidianLive.on(32, liveBlur = true, tier = VisualQualityTier.MAXIMUM, role = GlassRole.MODAL, playback = false, debug = true))
    }

    @Test
    fun `the still is scaled up to the page and shifted to the pane's corner`() {
        val m = ObsidianLive.stillMatrix(0f, 0f, 3840, 2160, 480, 270, 1140f, 495f)
        assertArrayEquals(floatArrayOf(8f, 8f, -1140f, -495f), m, 0.0001f)
        val shifted = ObsidianLive.stillMatrix(20f, 10f, 1920, 1080, 480, 270, 600f, 300f)
        assertArrayEquals(floatArrayOf(4f, 4f, -580f, -290f), shifted, 0.0001f)
    }

    @Test
    fun `live attaches only with a still, a pane that fits and a pane in its own window`() {
        assertTrue(ObsidianLive.canAttach(true, 1600, 900, 3840, 2160, ownWindow = true))
        assertFalse(ObsidianLive.canAttach(false, 1600, 900, 3840, 2160, ownWindow = true))
        assertFalse(ObsidianLive.canAttach(true, 3000, 2000, 3840, 2160, ownWindow = true))
        assertFalse(ObsidianLive.canAttach(true, 1600, 900, 3840, 2160, ownWindow = false))
    }

    @Test
    fun `a fade is slow only when two of its frames run well over the frames before it`() {
        val before = List(12) { 36L }
        assertFalse(ObsidianLive.slowFade(before, listOf(36L, 40L, 38L, 36L, 40L)))
        assertTrue(ObsidianLive.slowFade(before, listOf(36L, 60L, 36L, 60L)))
        assertFalse(ObsidianLive.slowFade(before, listOf(36L, 60L, 36L, 36L)))
        assertFalse(ObsidianLive.slowFade(List(12) { 16L }, listOf(30L, 30L, 30L)))
        assertTrue(ObsidianLive.slowFade(emptyList(), listOf(34L, 34L)))
    }

    @Test
    fun `nothing is copied or rendered off screen while a pop-up opens`() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val text = File(root, "com/nuvio/tv/ui/v2/components/ObsidianLive.kt").readText()
        listOf("PixelCopy", "HardwareRenderer", "ImageReader").forEach { assertFalse(it, text.contains(it)) }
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
    fun `the edge fades in briefly after the pop-up has opened`() {
        assertTrue(ObsidianLive.SETTLE_MS > ObsidianGlass.GLINT_MS)
        assertTrue(ObsidianLive.SETTLE_MS <= 600L)
        assertTrue(ObsidianLive.FADE_MS in 100..250)
    }

    @Test
    fun `the shader avoids pow on values that can be negative`() {
        assertFalse(ObsidianLive.SHADER.contains("pow((u"))
    }
}
