package com.nuvio.tv.ui.brand

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ObsidianMarkTest {
    @Test
    fun `the stone mark follows the Obsidian style with any accent, and the Obsidian accent`() {
        val obsidian = com.nuvio.tv.domain.model.VisualStyle.OBSIDIAN
        assertTrue(ObsidianMark.stoneFor(obsidian, ArcPalette.Amber))
        assertTrue(ObsidianMark.stoneFor(obsidian, ArcPalette.Emerald))
        assertTrue(ObsidianMark.stoneFor(com.nuvio.tv.domain.model.VisualStyle.CINEMATIC_GLASS, ArcPalette.Obsidian))
        assertFalse(ObsidianMark.stoneFor(com.nuvio.tv.domain.model.VisualStyle.CINEMATIC_GLASS, ArcPalette.Amber))
        assertFalse(ObsidianMark.stoneFor(null, ArcPalette.ArcticBlue))
    }

    @Test
    fun `a hole inside the mark counts as the mark, the border does not`() {
        val w = 5
        val lit = BooleanArray(25) { val x = it % w; val y = it / w; x in 1..3 && y in 1..3 && !(x == 2 && y == 2) }
        val filled = ObsidianMark.filledShape(lit, w, 5)
        assertTrue(filled[2 * w + 2])
        assertFalse(filled[0])
    }

    @Test
    fun `depth grows towards the middle of the mark`() {
        val w = 7
        val inside = BooleanArray(49) { val x = it % w; val y = it / w; x in 1..5 && y in 1..5 }
        val depth = ObsidianMark.depthInside(inside, w, 7)
        assertEquals(0f, depth[0])
        assertTrue(depth[3 * w + 3] > depth[1 * w + 1])
    }

    @Test
    fun `the stone stays black below the brightest folds`() {
        val dark = ObsidianMark.body(0.3f)
        assertTrue(((dark shr 16) and 0xFF) < 16)
        val fold = ObsidianMark.body(1f)
        assertTrue(((fold shr 16) and 0xFF) > 150)
    }

    @Test
    fun `the brightness reference ignores everything outside the mark`() {
        val values = FloatArray(100) { if (it < 50) 0.4f else 1f }
        val mask = BooleanArray(100) { it < 50 }
        assertTrue(ObsidianMark.percentile99(values, mask) < 0.45f)
    }

    @Test
    fun `stone bands repeat across the mark and stay faint`() {
        val bands = ObsidianMark.Bands(intArrayOf(0, 255 shl 24, 128 shl 24, 0), 2, 2)
        assertEquals(0f, bands.at(0, 0), 1e-4f)
        assertEquals(1f, bands.at(1, 0), 1e-4f)
        assertEquals(1f, bands.at(3, 2), 1e-4f)
        assertTrue(ObsidianMark.BAND < .1f)
    }
}
