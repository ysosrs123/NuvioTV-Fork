package com.nuvio.tv.ui.v2.components

import androidx.compose.ui.graphics.Color
import com.nuvio.tv.ui.v2.appearance.LiquidTint
import com.nuvio.tv.ui.v2.quality.VisualQualityTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.pow

class ClearGlassTest {
    private val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
    private val upperLeft = -0.70710677f

    private fun rim(sdk: Int = 34, look: ArcLook = ArcLook.LIQUID_GLASS, blur: Boolean = true,
        tier: VisualQualityTier = VisualQualityTier.MAXIMUM, playback: Boolean = false, switched: Boolean = true) =
        PanelRim.on(sdk, look, blur, tier, playback, switched)

    @Test
    fun `only Maximum in Liquid Glass on Android 13 with live blur bends the page at the rim`() {
        assertTrue(rim())
        assertTrue(rim(sdk = 33))
        assertFalse(rim(sdk = 32))
        assertFalse(rim(blur = false))
        assertFalse(rim(playback = true))
        assertFalse(rim(switched = false))
        VisualQualityTier.entries.filter { it != VisualQualityTier.MAXIMUM }.forEach { assertFalse(rim(tier = it)) }
        ArcLook.entries.filter { it != ArcLook.LIQUID_GLASS }.forEach { assertFalse(rim(look = it)) }
    }

    @Test
    fun `the strips cover the band once and leave the middle alone`() {
        val strips = PanelRim.strips(1000f, 600f, 60f)
        assertEquals(1000f * 600f - 880f * 480f, strips.map { (it[2] - it[0]) * (it[3] - it[1]) }.sum(), .5f)
        assertEquals(2, PanelRim.strips(1000f, 120f, 60f).size)
        assertEquals(60f, PanelRim.band(1000f, 600f, 2f), 0f)
        assertEquals(50f, PanelRim.band(1000f, 100f, 2f), 0f)
    }

    @Test
    fun `small cards keep their light line alone`() {
        assertFalse(PanelRim.fits(1000f, 150f, 2f))
        assertTrue(PanelRim.fits(1000f, 200f, 2f))
    }

    @Test
    fun `panels take the shade of the pop-ups, controls keep theirs`() {
        assertTrue(ClearGlass.tints(GlassRole.PANEL) && ClearGlass.tints(GlassRole.MODAL) && ClearGlass.tints(GlassRole.HUD))
        assertFalse(ClearGlass.tints(GlassRole.CONTROL) || ClearGlass.tints(GlassRole.CARD_FOCUS))
        assertEquals(LiquidLens.MIDDLE, LiquidGlass.bodyAlpha(GlassRole.PANEL, frosted = true, solid = .94f), 0f)
        assertEquals(LiquidLens.MIDDLE, LiquidGlass.bodyAlpha(GlassRole.MODAL, frosted = true, solid = .97f), 0f)
        assertEquals(.94f, LiquidGlass.bodyAlpha(GlassRole.PANEL, frosted = false, solid = .94f), 0f)
        assertTrue("half4 main" in PanelRim.SHADER && "float3(0.05, 0.055, 0.065)" in PanelRim.SHADER)
    }

    @Test
    fun `small grey text reads over a white film behind a player panel`() {
        val alpha = LiquidTint.playerAlpha(null)
        fun light(c: Float) = if (c <= .04045f) c / 12.92f else ((c + .055f) / 1.055f).pow(2.4f)
        val behind = light(1f - alpha + ClearGlass.Shade.blue * alpha)
        assertTrue((light(209 / 255f) + .05f) / (behind + .05f) > 4.5f)
        assertEquals(LiquidTint.PLAYER_ALPHA, LiquidTint.playerAlpha(Color.Red), 0f)
    }

    @Test
    fun `the edge is the lens's own light`() {
        val lit = GlassLightLine.clearLine(depth = 1.8f, nx = upperLeft, ny = upperLeft, dp = 2f)
        val far = GlassLightLine.clearLine(depth = 1.8f, nx = -upperLeft, ny = -upperLeft, dp = 2f)
        val between = GlassLightLine.clearLine(depth = 1.8f, nx = upperLeft, ny = -upperLeft, dp = 2f)
        assertTrue(lit.alpha > far.alpha && far.alpha > between.alpha)
        assertTrue(GlassLightLine.clearLine(depth = 24f, nx = upperLeft, ny = upperLeft, dp = 2f).alpha < .02f)
        val shader = File(root, "com/nuvio/tv/ui/v2/components/LiquidGlass.kt").readText()
        assertTrue(shader.contains("bell(e, 0.9 * dp, 0.75 * dp) * (0.16 + 0.72 * (lit + far)) + 0.12 * lit * exp(-e / (5.0 * dp))"))
    }

    @Test
    fun `a pop-up never looks through the page's rim still, and a leaving page keeps the next one's`() {
        assertTrue(File(root, "com/nuvio/tv/ui/components/NuvioDialog.kt").readText().contains("LocalPageRimStill provides null"))
        assertTrue(File(root, "com/nuvio/tv/ui/v2/appearance/GlassStillBaker.kt").readText().contains("if (still != null || target.value === mine)"))
    }
}
