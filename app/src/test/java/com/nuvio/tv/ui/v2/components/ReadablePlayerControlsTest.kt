package com.nuvio.tv.ui.v2.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.nuvio.tv.domain.model.GlassPreset
import com.nuvio.tv.domain.model.V2AppearancePreferences
import com.nuvio.tv.domain.model.VisualStyle
import com.nuvio.tv.ui.screens.player.PLAYER_ENDS_AT_ALPHA
import com.nuvio.tv.ui.v2.appearance.LiquidTint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadablePlayerControlsTest {
    private val bar = ReadablePlayerControls.BAR_TOP_DP
    private val blue = Color(0xFF1E88E5)
    private val looks = GlassPreset.entries.map { V2AppearancePreferences(visualStyle = VisualStyle.CINEMATIC_GLASS, glassPreset = it) } +
        V2AppearancePreferences(visualStyle = VisualStyle.LIQUID_GLASS)
    private val tints = listOf(null, Color.White, Color(0xFFFFD54F), blue, Color.Black)

    private fun mix(under: Color, over: Color, alpha: Float) = Color(
        under.red + (over.red - under.red) * alpha,
        under.green + (over.green - under.green) * alpha,
        under.blue + (over.blue - under.blue) * alpha
    )

    private fun contrast(a: Color, b: Color): Float {
        val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
        return (light + .05f) / (dark + .05f)
    }

    private fun white(on: Color, alpha: Float) = contrast(mix(on, Color.White, alpha), on)

    private fun at(stops: List<Pair<Float, Float>>, x: Float): Float {
        val sorted = stops.sortedBy { it.first }
        if (x <= sorted.first().first) return sorted.first().second
        if (x >= sorted.last().first) return sorted.last().second
        val (from, to) = sorted.zipWithNext().first { x <= it.second.first }
        return from.second + (to.second - from.second) * (x - from.first) / (to.first - from.first)
    }

    private fun shaded(alpha: Float) = mix(Color.White, Color.Black, alpha)

    private fun surface(role: GlassRole, look: V2AppearancePreferences, under: Color, y: Float, tint: Color?): Color {
        val body = ReadablePlayerControls.body(role, look, off = false)!!
        if (look.visualStyle == VisualStyle.LIQUID_GLASS) return mix(under, LiquidTint.playerSmoke(tint, 1f), body)
        val top = if (role == GlassRole.HUD) FrostedPlayerPanel.SHEEN else ReadablePlayerControls.CONTROL_SHEEN
        val sheen = at(listOf(0f to top, .38f to .025f, .72f to 0f, 1f to .06f), y)
        return mix(mix(under, mix(FrostedPlayerPanel.Top, FrostedPlayerPanel.Bottom, y), body), Color.White, sheen)
    }

    @Test fun `the times, the title and the clock read over a white film`() {
        for (subtitles in listOf(false, true)) for (top in listOf(bar - 20f, bar, bar + 60f)) {
            val band = ReadablePlayerControls.lowerBand(top, subtitles)
            for (above in listOf(top - 22f, top - 32f, top - 42f))
                assertTrue("times $subtitles $above", white(shaded(at(band, above)), .9f) >= 4.5f)
        }
        val band = ReadablePlayerControls.lowerBand(bar, subtitles = false)
        for (above in listOf(8f, 40f, 62f)) assertTrue("title $above", white(shaded(at(band, bar + above)), 1f) >= 4.5f)
        for (y in listOf(26f, 46f, 60f)) {
            val shade = at(ReadablePlayerControls.UpperBand, y / ReadablePlayerControls.UPPER_BAND_DP)
            assertTrue("clock $y", white(shaded(shade), PLAYER_ENDS_AT_ALPHA) >= 4.5f)
        }
        for (y in listOf(.56f, .75f)) assertTrue("skip times $y", white(shaded(at(ReadablePlayerControls.SeekBand, y)), .9f) >= 4.5f)
    }

    @Test fun `subtitles right above the seek bar keep most of their brightness`() {
        val band = ReadablePlayerControls.lowerBand(bar, subtitles = true)
        for (above in listOf(20f, 50f, 100f)) {
            val subtitle = mix(Color.White, Color.Black, at(band, bar + above))
            assertTrue("$above", contrast(subtitle, Color.Black) >= 7f)
        }
    }

    @Test fun `the bands fade out towards the film and never jump`() {
        for (subtitles in listOf(false, true)) {
            val band = ReadablePlayerControls.lowerBand(bar, subtitles)
            assertEquals(0f, band.first().second, 0f)
            band.zipWithNext().forEach { (up, down) ->
                assertTrue(up.first > down.first)
                assertTrue(up.second < down.second)
            }
        }
        assertEquals(0f, ReadablePlayerControls.UpperBand.last().second, 0f)
        assertEquals(0f, ReadablePlayerControls.SeekBand.first().second, 0f)
    }

    @Test fun `button icons read over a white film, focused or not, in every Glass colour`() {
        val under = shaded(at(ReadablePlayerControls.lowerBand(bar, subtitles = true), 60f))
        for (look in looks) for (tint in tints) for (y in listOf(.25f, .5f, .75f)) {
            val body = surface(GlassRole.CONTROL, look, under, y, tint)
            assertTrue("$look $tint", white(body, 1f) >= 4.5f)
            assertTrue("$look $tint focused", white(mix(body, blue, .16f), 1f) >= 4.5f)
        }
    }

    @Test fun `stats and thumbnail labels read with no band behind them`() {
        for (look in looks) for (tint in tints) for (y in listOf(.05f, .5f, .95f)) {
            val body = surface(GlassRole.HUD, look, Color.White, y, tint)
            assertTrue("$look $tint label", white(body, ReadablePlayerControls.label(look, tint)) >= 4.5f)
            assertTrue("$look $tint value", white(body, 1f) >= 4.5f)
        }
    }

    @Test fun `the pause screen's greys and its clock read over a white film`() {
        for (grey in listOf(Color(0xFFDCE2E7), Color(0xFFBDC8D1)))
            assertTrue("$grey", contrast(grey, shaded(ReadablePlayerControls.PAUSE)) >= 4.5f)
        assertTrue(white(shaded(ReadablePlayerControls.PAUSE), .95f) >= 4.5f)
    }

    @Test fun `only Arc's two glass looks change, and the switch turns them back`() {
        assertFalse(ReadablePlayerControls.on(null, off = false))
        VisualStyle.entries.forEach { style ->
            val look = V2AppearancePreferences(visualStyle = style)
            val glass = style == VisualStyle.CINEMATIC_GLASS || style == VisualStyle.LIQUID_GLASS
            assertEquals(style.name, glass, ReadablePlayerControls.on(look, off = false))
            assertFalse(ReadablePlayerControls.on(look, off = true))
            assertNull(ReadablePlayerControls.body(GlassRole.CONTROL, look, off = true))
            if (!glass) GlassRole.entries.forEach { assertNull(ReadablePlayerControls.body(it, look, off = false)) }
        }
        listOf(GlassRole.PANEL, GlassRole.MODAL, GlassRole.NAVIGATION).forEach {
            assertNull(ReadablePlayerControls.body(it, looks.first(), off = false))
        }
    }
}
