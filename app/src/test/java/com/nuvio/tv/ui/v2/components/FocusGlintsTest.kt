package com.nuvio.tv.ui.v2.components

import android.view.KeyEvent
import com.nuvio.tv.domain.model.GlintRing
import com.nuvio.tv.domain.model.VisualStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusGlintsTest {
    @Test
    fun `each look has its own ring and a picked ring wins`() {
        assertEquals(GlintRing.FROST, glintRingFor(VisualStyle.CINEMATIC_GLASS, null))
        VisualStyle.entries.filter { it !in setOf(VisualStyle.CINEMATIC_GLASS, VisualStyle.PURE_BLACK, VisualStyle.OBSIDIAN) }
            .forEach { assertEquals(GlintRing.LIQUID, glintRingFor(it, null)) }
        assertEquals(GlintRing.STREAK, glintRingFor(VisualStyle.PURE_BLACK, null))
        assertEquals(GlintRing.PRISM, glintRingFor(VisualStyle.OBSIDIAN, null))
        assertEquals(GlintRing.PRISM, glintRingFor(VisualStyle.CINEMATIC_GLASS, GlintRing.PRISM))
    }

    @Test
    fun `every ring stays within the prism ring's time`() {
        GlintRing.entries.forEach { ring ->
            assertTrue(ring.name, glintTravelMs(ring) <= ObsidianPrismRing.ARRIVE_MS)
            assertTrue(ring.name, glintTravelMs(ring) + glintFadeMs(ring) <= 1000)
        }
    }

    @Test
    fun `the light enters from the side the move came from`() {
        assertEquals(1, FocusArrival.sideFor(KeyEvent.KEYCODE_DPAD_RIGHT))
        assertEquals(-1, FocusArrival.sideFor(KeyEvent.KEYCODE_DPAD_LEFT))
        assertEquals(1, FocusArrival.sideFor(KeyEvent.KEYCODE_DPAD_DOWN))
        assertEquals(0, FocusArrival.sideFor(KeyEvent.KEYCODE_ENTER))
        val track = GlintDrawing.Track(0f, 0f, 200f, 100f, 10f)
        val p = FloatArray(2)
        track.at(track.start(1), p)
        assertEquals(0f, p[0], .5f)
        assertEquals(50f, p[1], .5f)
        track.at(track.start(-1), p)
        assertEquals(200f, p[0], .5f)
        assertEquals(50f, p[1], .5f)
    }

    @Test
    fun `the prism ring's side middles sit on the sides`() {
        val perimeter = ObsidianPrismRing.Perimeter(0f, 0f, 200f, 100f, 10f)
        val p = FloatArray(2)
        perimeter.at(perimeter.sideMiddle(1), p)
        assertEquals(0f, p[0], 1f)
        assertEquals(50f, p[1], 2f)
        perimeter.at(perimeter.sideMiddle(-1), p)
        assertEquals(200f, p[0], 1f)
        assertEquals(50f, p[1], 2f)
    }

    @Test
    fun `the Frost glint is as long as the prism ring`() {
        assertEquals(ObsidianPrismRing.ARRIVE_MS, glintTravelMs(GlintRing.FROST) + glintFadeMs(GlintRing.FROST))
    }

    @Test
    fun `the liquid light rolls from the side the move came from and settles at the upper left`() {
        assertEquals(180f, GlintDrawing.liquidLight(1, 0f), .01f)
        assertEquals(0f, GlintDrawing.liquidLight(-1, 0f), .01f)
        assertEquals(GlintDrawing.LIGHT_AT_REST, GlintDrawing.liquidLight(1, 1f), .01f)
        assertEquals(GlintDrawing.LIGHT_AT_REST + 360f, GlintDrawing.liquidLight(-1, 1f), .01f)
    }

    @Test
    fun `the liquid swell is about two percent and settles`() {
        assertEquals(0f, GlintDrawing.swell(0f), 1e-4f)
        assertTrue(GlintDrawing.swell(210f) in .015f..0.021f)
        assertEquals(0f, GlintDrawing.swell(420f), 1e-3f)
        assertEquals(0f, GlintDrawing.swell(5000f), 1e-3f)
    }

    @Test
    fun `an item with no size yet still gives a track`() {
        val track = GlintDrawing.Track(6f, 6f, -6f, -6f, 12f)
        val p = FloatArray(2)
        track.at(track.upperLeft, p)
        assertTrue(p[0].isFinite() && p[1].isFinite())
    }
}
