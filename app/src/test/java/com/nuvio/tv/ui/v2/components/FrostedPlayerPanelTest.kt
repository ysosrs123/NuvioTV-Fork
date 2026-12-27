package com.nuvio.tv.ui.v2.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.nuvio.tv.domain.model.GlassPreset
import com.nuvio.tv.domain.model.V2AppearancePreferences
import com.nuvio.tv.domain.model.VisualStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FrostedPlayerPanelTest {
    private val heights = (3..39).map { it / 40f }
    private val blue = Color(0xFF1E88E5)

    private fun mix(under: Color, over: Color, alpha: Float) = Color(
        under.red + (over.red - under.red) * alpha,
        under.green + (over.green - under.green) * alpha,
        under.blue + (over.blue - under.blue) * alpha
    )

    private fun contrast(a: Color, b: Color): Float {
        val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
        return (light + .05f) / (dark + .05f)
    }

    private fun sheen(y: Float): Float {
        val stops = listOf(0f to FrostedPlayerPanel.SHEEN, .38f to .025f, .72f to 0f, 1f to .06f)
        val (from, to) = stops.zipWithNext().first { y <= it.second.first }
        return from.second + (to.second - from.second) * (y - from.first) / (to.first - from.first)
    }

    /** The panel [y] of the way down over a white film, with the player's scrim between them. */
    private fun panel(preset: GlassPreset, y: Float): Color {
        val film = mix(Color.White, Color.Black, ArcSurfaceSpec.SCRIM_FROSTED)
        val body = mix(film, mix(FrostedPlayerPanel.Top, FrostedPlayerPanel.Bottom, y), FrostedPlayerPanel.bodyAlpha(preset))
        return mix(body, Color.White, sheen(y))
    }

    private fun weakest(preset: GlassPreset, textAlpha: Float, from: Float = 0f, fill: (Color) -> Color = { it }): Float =
        heights.filter { it >= from }.minOf { y ->
            val row = fill(panel(preset, y))
            contrast(mix(row, Color.White, textAlpha), row)
        }

    @Test fun `titles and small text read over a white film at every Frost step`() {
        GlassPreset.entries.forEach { preset ->
            assertTrue("$preset title", weakest(preset, 1f) >= 4.5f)
            assertTrue("$preset small text", weakest(preset, FrostedPlayerPanel.smallText(preset)) >= 4.5f)
        }
    }

    @Test fun `the chosen row reads with the focus elsewhere and with it`() {
        GlassPreset.entries.forEach { preset ->
            val small = FrostedPlayerPanel.smallText(preset, onFill = true)
            assertTrue("$preset chosen", weakest(preset, small, .2f) { mix(it, Color.White, FrostedPlayerPanel.CHOSEN_FILL) } >= 4.5f)
            assertTrue("$preset focused", weakest(preset, small, .2f) { mix(it, blue, .20f) } >= 4.5f)
        }
    }

    @Test fun `each Frost step stays clearer than the next and its small text quieter than its titles`() {
        val steps = listOf(GlassPreset.CLEAR, GlassPreset.LIGHT_FROST, GlassPreset.BALANCED, GlassPreset.FROSTED)
        assertEquals(GlassPreset.entries.toSet(), steps.toSet())
        steps.zipWithNext().forEach { (clearer, denser) ->
            assertTrue(FrostedPlayerPanel.bodyAlpha(clearer) < FrostedPlayerPanel.bodyAlpha(denser))
        }
        steps.forEach { assertTrue(FrostedPlayerPanel.smallText(it) < 1f) }
    }

    @Test fun `a grey is never made weaker`() {
        val greys = listOf(Color.White.copy(alpha = .55f), Color.White.copy(alpha = .9f), Color(0xFFDCE2E7), Color(0xFFBDC8D1))
        GlassPreset.entries.forEach { preset ->
            greys.forEach { grey ->
                val panel = panel(preset, .5f)
                val before = if (grey.alpha < 1f) mix(panel, Color.White, grey.alpha) else grey
                val after = mix(panel, Color.White, FrostedPlayerPanel.grey(grey, preset).alpha)
                assertTrue("$preset $grey", after.luminance() >= before.luminance() - .005f)
            }
        }
    }

    @Test fun `only Arc's Frosted Glass takes this body`() {
        assertNull(FrostedPlayerPanel.preset(null, off = false))
        VisualStyle.entries.filter { it != VisualStyle.CINEMATIC_GLASS }.forEach {
            assertNull(it.name, FrostedPlayerPanel.preset(V2AppearancePreferences(visualStyle = it), off = false))
        }
        GlassPreset.entries.forEach {
            val frosted = V2AppearancePreferences(visualStyle = VisualStyle.CINEMATIC_GLASS, glassPreset = it)
            assertEquals(it, FrostedPlayerPanel.preset(frosted, off = false))
            assertNull(FrostedPlayerPanel.preset(frosted, off = true))
        }
    }

    @Test fun `every player panel tells its content which body it sits on`() {
        val withoutSmallText = setOf("PlayerControlMorePopup.kt", "PlayerScreen.kt")
        val folder = listOf("src/main/java", "app/src/main/java").map { File(it, "com/nuvio/tv/ui") }.first { it.isDirectory }
        val hosts = folder.walkTopDown().filter { it.extension == "kt" }.filter { file ->
            val text = file.readText()
            Regex("""\.v2PlayerPanel\(|arcSurface\(\s*SurfaceKind\.PLAYER_PANEL,|playerPanel = true\) \{""").containsMatchIn(text)
        }.filter { it.name !in setOf("ArcSurface.kt", "ObsidianGlass.kt", "V2PlayerPanel.kt") }.toList()
        assertTrue(hosts.size >= 8)
        val missing = hosts.filter { it.name !in withoutSmallText && it.readText().let { text -> "PlayerPanelContent {" !in text && "PickerPanelContent {" !in text } }.map { it.name }
        assertEquals(emptyList<String>(), missing)
    }
}
