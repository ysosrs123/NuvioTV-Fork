package com.nuvio.tv.ui.brand

import com.nuvio.tv.domain.model.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IntroPaletteForTest {
    @Test
    fun `a saved theme gives its own entrance palette`() {
        assertEquals(ArcPalette.Silver, introPaletteFor(AppTheme.SILVER))
        assertEquals(ArcPalette.Ocean, introPaletteFor(AppTheme.OCEAN))
    }

    @Test
    fun `the old Glass and Obsidian themes get the Silver entrance, the same palette the intro itself shows`() {
        for (stored in listOf("GLASS", "OBSIDIAN")) {
            val theme = AppTheme.decode(stored)
            assertEquals(ArcPalette.Silver, introPaletteFor(theme))
            assertEquals(ArcPalette.forTheme(theme!!), introPaletteFor(theme))
        }
    }

    @Test
    fun `no saved theme or custom colours leave the palette to the screen`() {
        assertNull(introPaletteFor(null))
        assertNull(introPaletteFor(AppTheme.CUSTOM))
    }
}
