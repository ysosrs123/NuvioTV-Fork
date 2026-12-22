package com.nuvio.tv.ui.v2.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ObsidianPrismRingTest {
    @Test
    fun `points along the ring stay on the outline and wrap round`() {
        val ring = ObsidianPrismRing.Perimeter(0f, 0f, 200f, 100f, 0f)
        assertEquals(600f, ring.length, 1f)
        val p = FloatArray(2)
        ring.at(0f, p)
        assertEquals(200f, p[0], .5f)
        assertEquals(0f, p[1], .5f)
        ring.at(.5f, p)
        assertEquals(0f, p[0], .5f)
        assertEquals(100f, p[1], .5f)
        val q = FloatArray(2)
        ring.at(1.5f, q)
        assertEquals(p[0], q[0], .01f)
        assertEquals(p[1], q[1], .01f)
    }

    @Test
    fun `rounded corners make the ring shorter than the rectangle`() {
        val square = ObsidianPrismRing.Perimeter(0f, 0f, 100f, 100f, 0f).length
        val round = ObsidianPrismRing.Perimeter(0f, 0f, 100f, 100f, 20f).length
        assertTrue(round < square)
        assertEquals(400f - 8f * 20f + 2f * Math.PI.toFloat() * 20f, round, 1.5f)
    }

    @Test
    fun `glints sweep a third of the way round while arriving, then rest at their resting size`() {
        assertEquals(.44f, ObsidianPrismRing.phase(.1f, 0f), 1e-5f)
        assertEquals(.1f, ObsidianPrismRing.phase(.1f, 1f), 1e-5f)
        assertEquals(1.9f, ObsidianPrismRing.flash(0f), 1e-5f)
        assertEquals(1f, ObsidianPrismRing.flash(1f), 1e-5f)
        assertEquals(1.8f, ObsidianPrismRing.grow(0f), 1e-5f)
        assertEquals(1f, ObsidianPrismRing.grow(1f), 1e-5f)
        assertEquals(0f, ObsidianPrismRing.ease(0f), 1e-5f)
        assertEquals(1f, ObsidianPrismRing.ease(1f), 1e-5f)
        assertTrue(ObsidianPrismRing.ARRIVE_MS in 800..900)
        assertTrue(ObsidianPrismRing.HELD_MS <= 300L)
    }

    @Test
    fun `the sweep runs at every quality level, only a low-memory box keeps still white glints`() {
        assertTrue(ObsidianPrismRing.sweeps(rich = true))
        assertTrue(!ObsidianPrismRing.sweeps(rich = false))
        assertTrue(ObsidianPrismRing.richRingFor(lowRamDevice = false))
        assertTrue(!ObsidianPrismRing.richRingFor(lowRamDevice = true))
    }

    @Test
    fun `glint size follows the item but stays between 18 and 52 dp`() {
        assertEquals(36f, ObsidianPrismRing.glintRadius(100f, 100f, 2f), 1e-4f)
        assertEquals(54f, ObsidianPrismRing.glintRadius(1000f, 200f, 2f), 1e-4f)
        assertEquals(104f, ObsidianPrismRing.glintRadius(1000f, 1000f, 2f), 1e-4f)
    }

    @Test
    fun `an item with no size yet still gives a ring`() {
        val ring = ObsidianPrismRing.Perimeter(6f, 6f, -6f, -6f, 12f)
        val p = FloatArray(2)
        ring.at(.3f, p)
        assertTrue(p[0].isFinite() && p[1].isFinite())
    }

    @Test
    fun `a sweeping ring copies no paths per frame and redraws without the card under it`() {
        val root = listOf(java.io.File("src/main/java"), java.io.File("app/src/main/java")).first { it.isDirectory }
        val ring = java.io.File(root, "com/nuvio/tv/ui/v2/components/ObsidianPrismRing.kt").readText()
        val draw = ring.substringAfter("class Drawing").substringBefore("private fun grown(")
        org.junit.Assert.assertFalse(draw.contains(".offset("))
        org.junit.Assert.assertFalse(draw.contains("c.save()"))
        org.junit.Assert.assertTrue(draw.contains("spots[slot].setLocalMatrix(placed[slot])"))
        val focus = java.io.File(root, "com/nuvio/tv/ui/v2/components/NuvioFocusSurface.kt").readText()
        org.junit.Assert.assertTrue(focus.contains("return if (focused && glint?.slide == true) decorated.graphicsLayer() else decorated"))
    }
}
