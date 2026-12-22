package com.nuvio.tv.ui.v2.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassLightLineTest {
    private val dp = 2f
    private val upperLeft = -0.70710677f

    @Test
    fun `the bevel is bright near the outer edge on the lit side and faint on the far side`() {
        val lit = GlassLightLine.bevel(depth = 2.8f, nx = upperLeft, ny = upperLeft, dp = dp)
        val far = GlassLightLine.bevel(depth = 2.8f, nx = -upperLeft, ny = -upperLeft, dp = dp)
        val deep = GlassLightLine.bevel(depth = 19f, nx = upperLeft, ny = upperLeft, dp = dp)
        assertTrue(lit.alpha > .8f)
        assertTrue(far.alpha < .2f)
        assertTrue(deep.alpha < lit.alpha / 3f)
    }

    @Test
    fun `the bevel is neutral light, not coloured`() {
        val p = GlassLightLine.bevel(depth = 2.8f, nx = 0f, ny = -1f, dp = dp)
        assertTrue(p.b >= p.g && p.g >= p.r && p.r > .85f)
    }

    @Test
    fun `the light line is lit on both sides and quiet along the sides between`() {
        val lit = GlassLightLine.lightLine(depth = 1.4f, nx = upperLeft, ny = upperLeft, dp = dp)
        val far = GlassLightLine.lightLine(depth = 1.4f, nx = -upperLeft, ny = -upperLeft, dp = dp)
        val side = GlassLightLine.lightLine(depth = 1.4f, nx = 0.5f, ny = -0.8660254f, dp = dp)
        assertTrue(lit.alpha > far.alpha && far.alpha > side.alpha)
        assertTrue(far.alpha > .3f)
        assertEquals(1f, lit.r, .001f)
        assertEquals(lit.r, lit.b, .001f)
    }

    @Test
    fun `nothing is drawn well inside the pane`() {
        assertTrue(GlassLightLine.lightLine(depth = 30f, nx = upperLeft, ny = upperLeft, dp = dp).alpha < .01f)
        assertTrue(GlassLightLine.bevel(depth = 40f, nx = 1f, ny = 0f, dp = dp).alpha < .01f)
    }

    @Test
    fun `the tile is transparent outside its band and in the middle`() {
        val (pixels, c) = ObsidianGlass.edgePixels(radius = 40f, width = 20, kind = EdgeKind.BEVEL, dp = dp)
        val t = 2 * c + 1
        assertEquals(0, pixels[(t / 2) * t + t / 2] ushr 24)
        assertEquals(0, pixels[0] ushr 24)
        assertTrue(pixels.any { (it ushr 24) > 200 })
    }

    @Test
    fun `the Liquid bevel is soft, lit from the upper left and darker on the far side`() {
        val lit = GlassLightLine.liquidBevel(depth = 2.4f, nx = upperLeft, ny = upperLeft, dp = dp)
        val far = GlassLightLine.liquidBevel(depth = 2.4f, nx = -upperLeft, ny = -upperLeft, dp = dp)
        assertTrue(lit.alpha > far.alpha)
        assertTrue(lit.alpha < .55f)
        assertTrue(far.r < lit.r)
        assertTrue(GlassLightLine.liquidBevel(depth = 22f, nx = upperLeft, ny = upperLeft, dp = dp).alpha < .01f)
    }

    @Test
    fun `the Liquid bevel's top edge carries a faint warm line`() {
        val top = GlassLightLine.liquidBevel(depth = 1.2f, nx = 0f, ny = -1f, dp = dp)
        val side = GlassLightLine.liquidBevel(depth = 1.2f, nx = -1f, ny = 0f, dp = dp)
        assertTrue(top.r >= top.g && top.g > top.b)
        assertEquals(side.r, side.b, .01f)
    }

    @Test
    fun `the Liquid bevel tile has its band and nothing in the middle`() {
        val (pixels, c) = ObsidianGlass.edgePixels(radius = 40f, width = 20, kind = EdgeKind.LIQUID_BEVEL, dp = dp)
        val t = 2 * c + 1
        assertEquals(0, pixels[(t / 2) * t + t / 2] ushr 24)
        assertTrue(pixels.any { (it ushr 24) > 60 })
        assertTrue(pixels.all { (it ushr 24) < 160 })
    }
}
