package com.nuvio.tv.ui.v2.components

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ObsidianGlassTest {
    @Test
    fun `the focus light stays on the straight edge and never reaches into the corners`() {
        assertEquals(410f..590f, ObsidianGlass.lightSpan(500f, 90f, 1000f, 40f))
        assertEquals(40f..120f, ObsidianGlass.lightSpan(30f, 90f, 1000f, 40f))
        assertEquals(870f..960f, ObsidianGlass.lightSpan(960f, 90f, 1000f, 40f))
        assertEquals(null, ObsidianGlass.lightSpan(20f, 10f, 100f, 40f))
    }

    @Test
    fun `the opening glint crosses the whole top edge once and is dark at both ends`() {
        assertEquals(-60f, ObsidianGlass.glintCenter(0f, 800f, 60f))
        assertEquals(860f, ObsidianGlass.glintCenter(1f, 800f, 60f))
        assertEquals(400f, ObsidianGlass.glintCenter(.5f, 800f, 60f))
        assertEquals(0f, ObsidianGlass.glintStrength(0f))
        assertEquals(0f, ObsidianGlass.glintStrength(1f))
        assertEquals(1f, ObsidianGlass.glintStrength(.5f), 1e-6f)
    }

    @Test
    fun `every focus light and glint ends within the 320 ms the smoothness contract allows`() {
        assertTrue(ObsidianGlass.MOVE_MS <= 320)
        assertTrue(ObsidianGlass.FADE_MS <= 320)
        assertTrue(ObsidianGlass.GLINT_MS <= 320)
        assertTrue(ObsidianGlass.LEAD_LIGHT > ObsidianGlass.TRAIL_LIGHT)
    }

    @Test
    fun `only pop-ups and menus carry the cut edge, never cards, rows or the player`() {
        assertTrue(ObsidianGlass.carriesEdge(GlassRole.MODAL, playback = false, trailingEdgeOnly = false))
        assertTrue(ObsidianGlass.carriesEdge(GlassRole.NAVIGATION, playback = false, trailingEdgeOnly = false))
        listOf(GlassRole.CONTROL, GlassRole.PANEL, GlassRole.HUD, GlassRole.CARD_FOCUS, GlassRole.TOOLTIP).forEach {
            assertFalse(it.name, ObsidianGlass.carriesEdge(it, playback = false, trailingEdgeOnly = false))
        }
        assertFalse(ObsidianGlass.carriesEdge(GlassRole.MODAL, playback = true, trailingEdgeOnly = false))
        assertFalse(ObsidianGlass.carriesEdge(GlassRole.NAVIGATION, playback = false, trailingEdgeOnly = true))
    }

    @Test
    fun `the cut edge is three one-pixel strokes stepping inwards, 2 dp in all`() {
        assertEquals(listOf(.5f, 1.5f, 2.5f), ObsidianGlass.edgeInsets(3f))
        assertEquals(listOf(1f, 3f, 5f), ObsidianGlass.edgeInsets(6f))
        assertEquals(listOf(.5f, 1.5f, 2.5f), ObsidianGlass.edgeInsets(1f))
    }

    @Test
    fun `cool outside, white core, warm inside, the core brightest`() {
        val (outer, core, inner) = ObsidianGlass.EdgeLayers
        assertTrue(outer.color.blue > outer.color.red)
        assertEquals(Color.White, core.color)
        assertTrue(inner.color.red > inner.color.blue)
        assertTrue(core.alpha > outer.alpha && core.alpha > inner.alpha)
        assertTrue(ObsidianGlass.FAR_LIGHT in .1f..(.5f))
    }

    @Test
    fun `inner strokes follow the corner, drawn in and rounded less by the same amount`() {
        val outer = androidx.compose.ui.geometry.RoundRect(0f, 0f, 100f, 60f, androidx.compose.ui.geometry.CornerRadius(30f))
        val inner = ObsidianGlass.inset(outer, 2f)
        assertEquals(2f, inner.left); assertEquals(2f, inner.top); assertEquals(98f, inner.right); assertEquals(58f, inner.bottom)
        assertEquals(28f, inner.topLeftCornerRadius.x)
        assertEquals(28f, inner.bottomRightCornerRadius.y)
        assertEquals(0f, ObsidianGlass.inset(outer, 40f).topLeftCornerRadius.x)
    }

    @Test
    fun `side panels are left out because PANEL is shared with settings cards and lists`() {
        assertFalse(ObsidianGlass.carriesEdge(GlassRole.PANEL, playback = false, trailingEdgeOnly = false))
    }

    @Test
    fun `Obsidian Live stays off until its first-open stall is fixed`() {
        assertFalse(ObsidianLive.on(34, liveBlur = true, tier = com.nuvio.tv.ui.v2.quality.VisualQualityTier.MAXIMUM,
            role = GlassRole.MODAL, playback = false))
    }

    @Test
    fun `player panels and pop-ups get smoked stone in the player`() {
        assertTrue(ObsidianGlass.smokedStone(GlassRole.PANEL, inPlayer = true, playerPanel = true, trailingEdgeOnly = false))
        assertTrue(ObsidianGlass.smokedStone(GlassRole.MODAL, inPlayer = true, playerPanel = false, trailingEdgeOnly = false))
        assertFalse(ObsidianGlass.smokedStone(GlassRole.PANEL, inPlayer = true, playerPanel = false, trailingEdgeOnly = false))
        assertFalse(ObsidianGlass.smokedStone(GlassRole.CONTROL, inPlayer = true, playerPanel = false, trailingEdgeOnly = false))
        assertFalse(ObsidianGlass.smokedStone(GlassRole.PANEL, inPlayer = false, playerPanel = true, trailingEdgeOnly = false))
        assertEquals(.86f, ObsidianGlass.SMOKED_ALPHA)
    }

    @Test
    fun `Original Obsidian pop-ups never move in the player, playing or paused`() {
        assertTrue(ObsidianGlass.originalPaneMoves(inPlayer = false, playing = false))
        assertFalse(ObsidianGlass.originalPaneMoves(inPlayer = true, playing = false))
        assertFalse(ObsidianGlass.originalPaneMoves(inPlayer = true, playing = true))
        assertFalse(ObsidianGlass.originalPaneMoves(inPlayer = false, playing = true))
    }

    @Test
    fun `the stone's strength is baked into the tile, never left to the paint`() {
        assertEquals(10, ObsidianGlass.stonePixel(255) ushr 24)
        assertEquals(0, ObsidianGlass.stonePixel(0) ushr 24)
        assertEquals(5, ObsidianGlass.stonePixel(128) ushr 24)
        assertEquals(0xE8E4DE, ObsidianGlass.stonePixel(255) and 0xFFFFFF)
    }

    @Test
    fun `the stone laid on the body is opaque and matches the stone drawn over it`() {
        val body = 0xFF050506.toInt()
        assertEquals(body, ObsidianGlass.stoneOver(body, ObsidianGlass.stonePixel(0)))
        val stone = ObsidianGlass.stonePixel(255)
        val laid = ObsidianGlass.stoneOver(body, stone)
        assertEquals(0xFF, laid ushr 24)
        for (shift in listOf(16, 8, 0)) {
            val s = (stone ushr shift) and 0xFF
            val b = (body ushr shift) and 0xFF
            val over = s * 10 / 255f + b * (1f - 10 / 255f)
            assertEquals(over, ((laid ushr shift) and 0xFF).toFloat(), 1f)
        }
        assertEquals(0xFFFFFFFF.toInt(), ObsidianGlass.stoneOver(body, 0xFFFFFFFF.toInt()))
    }

    @Test
    fun `settings cards drop their stone first, at the Performance level`() {
        assertFalse(ObsidianGlass.cardStoneOn(com.nuvio.tv.ui.v2.quality.VisualQualityTier.PERFORMANCE))
        assertTrue(ObsidianGlass.cardStoneOn(com.nuvio.tv.ui.v2.quality.VisualQualityTier.ENHANCED))
        assertTrue(ObsidianGlass.cardStoneOn(com.nuvio.tv.ui.v2.quality.VisualQualityTier.MAXIMUM))
        assertTrue(ObsidianGlass.RAIL_ALPHA < 1f)
    }

    @Test
    fun `the settings column fades out instead of ending on a line`() {
        assertTrue(ObsidianGlass.RAIL_FADE_DP in 100..110)
    }

    @Test
    fun `the stone stays subtle`() {
        assertEquals(10, ObsidianGlass.STONE_ALPHA)
    }

    @Test
    fun `the edge is lit from the upper left and faint where it faces away`() {
        assertEquals(ObsidianGlass.EDGE_PEAK, ObsidianGlass.edgeLight(-.70710677f, -.70710677f), 1e-4f)
        assertEquals(ObsidianGlass.EDGE_FLOOR, ObsidianGlass.edgeLight(1f, 0f), 1e-4f)
        assertEquals(ObsidianGlass.EDGE_FLOOR, ObsidianGlass.edgeLight(0f, 1f), 1e-4f)
        assertTrue(ObsidianGlass.edgeLight(0f, -1f) > .6f)
    }

    @Test
    fun `the baked edge is a band of whole pixels, bright at the upper left corner and clear inside`() {
        val (pixels, c) = ObsidianGlass.edgePixels(12f, 3)
        val t = 2 * c + 1
        fun alpha(x: Int, y: Int) = pixels[y * t + x] ushr 24
        assertEquals(0, alpha(c, c))
        assertEquals(0, alpha(0, 0))
        val topRun = (0 until c).maxOf { alpha(c, it) }
        val bottomRun = (0 until c).maxOf { alpha(c, t - 1 - it) }
        assertTrue(topRun > 140)
        assertTrue(bottomRun < 40)
        assertEquals(3, (0 until c).count { alpha(c, it) > 0 })
        assertEquals(3, ObsidianGlass.edgeWidthPx(2f))
        assertEquals(6, ObsidianGlass.edgeWidthPx(6f))
    }

    @Test
    fun `the pop-up shadow is darkest at the outline and gone at its reach`() {
        val near = ObsidianGlass.shadowAlpha(1f, 3f, 84f)
        val mid = ObsidianGlass.shadowAlpha(30f, 3f, 84f)
        assertTrue(near > mid)
        assertTrue(mid > 0f)
        assertEquals(0f, ObsidianGlass.shadowAlpha(84f, 3f, 84f), 1e-4f)
    }

    @Test
    fun `Original's ring follows its Look and never touches the Arc interface`() {
        val prism = com.nuvio.tv.domain.model.GlintRing.PRISM
        val streak = com.nuvio.tv.domain.model.GlintRing.STREAK
        assertEquals(prism, ObsidianGlass.originalRingFor(arcInterface = false, obsidianLook = true, pureBlack = true))
        assertEquals(streak, ObsidianGlass.originalRingFor(arcInterface = false, obsidianLook = false, pureBlack = true))
        assertEquals(null, ObsidianGlass.originalRingFor(arcInterface = false, obsidianLook = false, pureBlack = false))
        assertEquals(null, ObsidianGlass.originalRingFor(arcInterface = true, obsidianLook = true, pureBlack = true))
    }

    @Test
    fun `a card's ring lays its outer line on the card's edge`() {
        for (kind in com.nuvio.tv.domain.model.GlintRing.values()) {
            val outerEdge = ObsidianGlass.cardEdgeOffsetDp(kind) + ObsidianGlass.ringOuterReachDp(kind)
            assertEquals(ObsidianGlass.CARD_EDGE_OVERLAP_DP, outerEdge, 1e-4f)
        }
        assertEquals(-1.3f, ObsidianGlass.cardEdgeOffsetDp(com.nuvio.tv.domain.model.GlintRing.PRISM), 1e-4f)
        assertEquals(-.5f, ObsidianGlass.cardEdgeOffsetDp(com.nuvio.tv.domain.model.GlintRing.STREAK), 1e-4f)
    }

    @Test
    fun `a card's ring never leaves artwork showing outside it and stays a hair past the edge`() {
        assertTrue(ObsidianGlass.CARD_EDGE_OVERLAP_DP >= 0f)
        assertTrue(ObsidianGlass.CARD_EDGE_OVERLAP_DP <= 1f)
        for (kind in com.nuvio.tv.domain.model.GlintRing.values()) {
            assertTrue(ObsidianGlass.cardEdgeOffsetDp(kind) > -3f)
            assertTrue(ObsidianGlass.cardEdgeOffsetDp(kind) < 0f)
        }
    }

    @Test
    fun `an Original surface that gives up its focused border for the cut ring draws the ring`() {
        val root = listOf(java.io.File("src/main/java"), java.io.File("app/src/main/java")).first { it.isDirectory }
        val givesUp = Regex("""focusedBorder = if \([^\n]*(originalCutRing\(\)|\bcutRing\b)""")
        val draws = Regex("""\b(originalCutRing|originalCardRing|originalButtonRing|arcControlSurface|nuvioControlSurface)\((?!\))""")
        val bare = root.walkTopDown().filter { it.extension == "kt" }.mapNotNull { file ->
            val code = file.readText()
            val given = givesUp.findAll(code).count()
            if (given > draws.findAll(code).count()) file.name else null
        }.toList()
        assertEquals(emptyList<String>(), bare)
    }
}
