package com.nuvio.tv.ui.brand

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArcIgnitionFlashTest {

    private fun level(post: Float, calm: Boolean) = ArcIgnitionScene.flashLevel(post, calm)

    @Test
    fun `normal flash is unchanged`() {
        assertEquals(0f, level(-0.1f, calm = false), 0f)
        assertEquals(1f, level(0f, calm = false), 1e-6f)
        assertEquals(kotlin.math.exp(-0.5f), level(0.08f, calm = false), 1e-6f)
    }

    @Test
    fun `less flashing never jumps and stays low`() {
        assertEquals(0f, level(0f, calm = true), 1e-6f)
        var previous = 0f
        var peak = 0f
        var t = 0f
        while (t < 3f) {
            val v = level(t, calm = true)
            assertTrue("step at $t", kotlin.math.abs(v - previous) < 0.06f)
            peak = maxOf(peak, v)
            previous = v
            t += 1f / 60f
        }
        assertTrue(peak <= ArcIgnitionScene.CalmFlashPeak + 1e-6f)
        assertTrue(peak > 0.2f)
    }

    @Test
    fun `less flashing is below the normal flash at its sharpest`() {
        for (t in listOf(0f, 0.03f, 0.08f, 0.16f)) {
            assertTrue("at $t", level(t, calm = true) < level(t, calm = false))
        }
    }
}
