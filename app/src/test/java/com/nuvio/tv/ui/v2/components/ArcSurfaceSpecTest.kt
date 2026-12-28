package com.nuvio.tv.ui.v2.components

import androidx.compose.ui.graphics.Color
import com.nuvio.tv.domain.model.OriginalLook
import com.nuvio.tv.domain.model.VisualStyle
import com.nuvio.tv.ui.v2.appearance.LiquidTint
import com.nuvio.tv.ui.v2.appearance.ObsidianBody
import com.nuvio.tv.ui.v2.appearance.PureBlackLook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArcSurfaceSpecTest {
    private companion object {
        const val STEP = 1f / 255f
    }

    private val own = Color(0xFF202225).copy(alpha = .7f)

    private fun spec(look: ArcLook, kind: SurfaceKind, arc: Boolean = true, inPlayer: Boolean = false) =
        ArcSurfaceSpec(look, kind, arc, inPlayer)

    @Test
    fun `every Arc style and every Original Look has its look`() {
        assertEquals(ArcLook.FROSTED_GLASS, ArcLook.of(VisualStyle.CINEMATIC_GLASS))
        assertEquals(ArcLook.LIQUID_GLASS, ArcLook.of(VisualStyle.LIQUID_GLASS))
        assertEquals(ArcLook.PURE_BLACK, ArcLook.of(VisualStyle.PURE_BLACK))
        assertEquals(ArcLook.OBSIDIAN, ArcLook.of(VisualStyle.OBSIDIAN))
        assertEquals(ArcLook.STANDARD, ArcLook.of(OriginalLook.of(amoled = false, obsidian = false)))
        assertEquals(ArcLook.PURE_BLACK, ArcLook.of(OriginalLook.of(amoled = true, obsidian = false)))
        assertEquals(ArcLook.OBSIDIAN, ArcLook.of(OriginalLook.of(amoled = true, obsidian = true)))
        assertEquals(ArcLook.LIQUID_GLASS, ArcLook.of(OriginalLook.of(amoled = false, obsidian = false, liquidGlass = true)))
        assertEquals(ArcLook.OBSIDIAN, ArcLook.of(OriginalLook.of(amoled = false, obsidian = true, liquidGlass = true)))
        OriginalLook.entries.forEach { ArcLook.of(it) }
    }

    @Test
    fun `player panels are black at 92 percent in Pure Black and smoked stone in Obsidian`() {
        assertEquals(Color.Black.copy(alpha = PureBlackLook.PLAYER_ALPHA), spec(ArcLook.PURE_BLACK, SurfaceKind.PLAYER_PANEL, arc = false).fill(own))
        assertEquals(ObsidianBody.copy(alpha = ObsidianGlass.SMOKED_ALPHA), spec(ArcLook.OBSIDIAN, SurfaceKind.PLAYER_PANEL, arc = false).fill(own))
        assertEquals(PureBlackLook.Line, spec(ArcLook.PURE_BLACK, SurfaceKind.PLAYER_PANEL, arc = false).line)
    }

    @Test
    fun `pop-ups are solid outside the player and smoked over it`() {
        assertEquals(1f, spec(ArcLook.PURE_BLACK, SurfaceKind.POPUP, arc = false).fill(own).alpha, STEP)
        assertEquals(PureBlackLook.PLAYER_ALPHA, spec(ArcLook.PURE_BLACK, SurfaceKind.POPUP, arc = false, inPlayer = true).fill(own).alpha, STEP)
        assertEquals(1f, spec(ArcLook.OBSIDIAN, SurfaceKind.POPUP, arc = false).fill(own).alpha, STEP)
        assertEquals(ObsidianGlass.SMOKED_ALPHA, spec(ArcLook.OBSIDIAN, SurfaceKind.POPUP, arc = false, inPlayer = true).fill(own).alpha, STEP)
    }

    @Test
    fun `plain surfaces keep their strength and take the look's colour and line`() {
        assertEquals(Color.Black.copy(alpha = own.alpha), spec(ArcLook.PURE_BLACK, SurfaceKind.PLAIN).fill(own))
        assertEquals(ObsidianBody.copy(alpha = own.alpha), spec(ArcLook.OBSIDIAN, SurfaceKind.PLAIN).fill(own))
        assertEquals(PureBlackLook.Line, spec(ArcLook.PURE_BLACK, SurfaceKind.PLAIN).line)
        assertEquals(ObsidianGlass.PLAIN_LINE, spec(ArcLook.OBSIDIAN, SurfaceKind.PLAIN).line)
        for (look in listOf(ArcLook.FROSTED_GLASS, ArcLook.STANDARD)) {
            assertEquals(own, spec(look, SurfaceKind.PLAIN).fill(own))
            assertNull(spec(look, SurfaceKind.PLAIN).line)
        }
    }

    @Test
    fun `Arc draws panels through its shared glass, Original only Obsidian through its pane`() {
        for (look in listOf(ArcLook.FROSTED_GLASS, ArcLook.LIQUID_GLASS, ArcLook.PURE_BLACK, ArcLook.OBSIDIAN)) {
            for (kind in listOf(SurfaceKind.POPUP, SurfaceKind.PANEL, SurfaceKind.PLAYER_PANEL)) assertTrue(spec(look, kind).material)
            assertFalse(spec(look, SurfaceKind.PLAIN).material)
        }
        assertTrue(spec(ArcLook.OBSIDIAN, SurfaceKind.PLAYER_PANEL, arc = false).material)
        assertFalse(spec(ArcLook.PURE_BLACK, SurfaceKind.PLAYER_PANEL, arc = false).material)
        assertFalse(spec(ArcLook.STANDARD, SurfaceKind.POPUP, arc = false).material)
        assertEquals("a dark pop-up over a dark page needs an edge", StandardPopupLine, spec(ArcLook.STANDARD, SurfaceKind.POPUP, arc = false).line)
        assertTrue(spec(ArcLook.LIQUID_GLASS, SurfaceKind.POPUP, arc = false).material)
        assertFalse(spec(ArcLook.LIQUID_GLASS, SurfaceKind.POPUP, arc = false, inPlayer = true).material)
        assertFalse(spec(ArcLook.LIQUID_GLASS, SurfaceKind.PLAYER_PANEL, arc = false).material)
    }

    @Test
    fun `Liquid Glass gives plain surfaces and player panels its smoked glass, in the Glass colour`() {
        val midnight = Color(0xFF3A5478)
        assertEquals(LiquidTint.playerSmoke(null, own.alpha), spec(ArcLook.LIQUID_GLASS, SurfaceKind.PLAIN).fill(own))
        assertEquals(LiquidTint.playerSmoke(midnight, own.alpha), ArcSurfaceSpec(ArcLook.LIQUID_GLASS, SurfaceKind.PLAIN, true, false, midnight).fill(own))
        assertEquals(ClearGlass.PLAYER_ALPHA, spec(ArcLook.LIQUID_GLASS, SurfaceKind.PLAYER_PANEL).fill(own).alpha, STEP)
        assertEquals(LiquidTint.PLAYER_ALPHA, ArcSurfaceSpec(ArcLook.LIQUID_GLASS, SurfaceKind.PLAYER_PANEL, true, false, midnight).fill(own).alpha, STEP)
        assertNull(spec(ArcLook.LIQUID_GLASS, SurfaceKind.PLAIN).line)
        assertTrue(ArcLook.LIQUID_GLASS.isGlass)
    }

    @Test
    fun `scrims behind player panels have a value for every look`() {
        assertEquals(ArcSurfaceSpec.SCRIM_FROSTED, spec(ArcLook.FROSTED_GLASS, SurfaceKind.PLAYER_PANEL).scrim(.45f).alpha, STEP)
        assertEquals(.45f, spec(ArcLook.STANDARD, SurfaceKind.PLAYER_PANEL, arc = false).scrim(.45f).alpha, STEP)
        val values = ArcLook.entries.map { spec(it, SurfaceKind.PLAYER_PANEL).scrim(.45f).alpha }
        assertTrue(values.all { it in 0f..1f })
        assertEquals(values.size, values.distinct().size)
    }

    @Test
    fun `a pop-up in Nuvio Original turns near solid while a trailer plays behind it, and only then`() {
        assertEquals(.96f, overTrailerAlpha(.85f, popup = true, inPlayer = false, trailers = 1), 0f)
        assertEquals(.96f, overTrailerAlpha(ORIGINAL_LIQUID_ALPHA, popup = true, inPlayer = false, trailers = 1), 0f)
        assertEquals(1f, overTrailerAlpha(1f, popup = true, inPlayer = false, trailers = 1), 0f)
        assertEquals(.85f, overTrailerAlpha(.85f, popup = true, inPlayer = false, trailers = 0), 0f)
        assertEquals(.85f, overTrailerAlpha(.85f, popup = true, inPlayer = true, trailers = 1), 0f)
        assertEquals(.85f, overTrailerAlpha(.85f, popup = false, inPlayer = false, trailers = 1), 0f)
    }
}
