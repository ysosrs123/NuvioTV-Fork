package com.nuvio.tv.ui.v2.appearance

import com.nuvio.tv.domain.model.AppTheme
import com.nuvio.tv.domain.model.V2AppearancePreferences
import com.nuvio.tv.domain.model.VisualStyle
import com.nuvio.tv.ui.theme.ThemeColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class V2PaletteTest {
    @Test
    fun `every existing theme remains an accent while style owns neutral surfaces`() {
        for (style in VisualStyle.entries) {
            val appearance = V2AppearancePreferences(visualStyle = style)
            val reference = v2Palette(ThemeColors.getColorPalette(AppTheme.WHITE), appearance)
            for (theme in AppTheme.entries) {
                val original = ThemeColors.getColorPalette(theme)
                val result = v2Palette(original, appearance)
                assertEquals(original.secondary, result.secondary)
                assertEquals(original.focusRing, result.focusRing)
                assertEquals(original.focusRingGradient, result.focusRingGradient)
                assertEquals(reference.background, result.background)
                assertEquals(reference.surface, result.surface)
                assertEquals(reference.modal, result.modal)
                assertEquals(original, ThemeColors.getColorPalette(theme))
            }
        }
    }

    @Test
    fun `style selection changes the background without replacing the selected accent`() {
        val accent = ThemeColors.getColorPalette(AppTheme.WHITE)
        val cinema = v2Palette(accent, V2AppearancePreferences(visualStyle = VisualStyle.OBSIDIAN))
        val dark = v2Palette(accent, V2AppearancePreferences(visualStyle = VisualStyle.LIQUID_GLASS))
        assertNotEquals(cinema.background, dark.background)
        assertNotEquals(cinema.surface, dark.surface)
        assertNotEquals(cinema.panel, dark.panel)
        assertNotEquals(cinema.modal, dark.modal)
        assertEquals(cinema.secondary, dark.secondary)
    }

    @Test
    fun `pure black keeps the accent and turns page, panels and pop-ups black`() {
        val black = androidx.compose.ui.graphics.Color.Black
        for (theme in AppTheme.entries) {
            val accent = ThemeColors.getColorPalette(theme)
            val result = v2Palette(accent, V2AppearancePreferences(visualStyle = VisualStyle.PURE_BLACK), theme)
            assertEquals(black, result.background)
            assertEquals(black, result.surface)
            assertEquals(black, result.panel)
            assertEquals(black, result.menu)
            assertEquals(black, result.modal)
            assertNotEquals(black, result.backgroundCard)
            assertEquals(accent.secondary, result.secondary)
            assertEquals(accent.focusRing, result.focusRing)
        }
    }

    @Test
    fun `obsidian keeps the accent, a black page and its own black glass`() {
        for (theme in AppTheme.entries) {
            val accent = ThemeColors.getColorPalette(theme)
            val result = v2Palette(accent, V2AppearancePreferences(visualStyle = VisualStyle.OBSIDIAN), theme)
            assertEquals(androidx.compose.ui.graphics.Color.Black, result.background)
            assertEquals(ObsidianBody, result.modal)
            assertEquals(ObsidianBody, result.menu)
            assertEquals(accent.secondary, result.secondary)
        }
    }

    @Test
    fun `only the see-through glass looks are glass styles`() {
        assertEquals(false, VisualStyle.CINEMATIC_GLASS.isSolidDark)
        assertEquals(false, VisualStyle.LIQUID_GLASS.isSolidDark)
        assertEquals(true, VisualStyle.LIQUID_GLASS.blursPage)
        assertEquals(true, VisualStyle.LIQUID_GLASS.isGlass)
        assertEquals(true, VisualStyle.PURE_BLACK.isSolidDark)
        assertEquals(true, VisualStyle.OBSIDIAN.isSolidDark)
    }
}
