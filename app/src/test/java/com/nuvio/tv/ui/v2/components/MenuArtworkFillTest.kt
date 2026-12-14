package com.nuvio.tv.ui.v2.components

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class MenuArtworkFillTest {
    private val theme = Color(0xFF3366CC)
    private val artwork = Color(0xFFD04020)

    @Test fun `without a title the row keeps the theme fill`() {
        val fill = theme.copy(alpha = .20f)
        assertEquals(fill, menuArtworkFill(fill, theme, null, obsidian = false))
    }

    @Test fun `an accent fill takes the artwork colour`() {
        assertEquals(artwork.copy(alpha = .20f), menuArtworkFill(theme.copy(alpha = .20f), theme, artwork, obsidian = false))
    }

    @Test fun `obsidian keeps its own solid wash in the artwork colour`() {
        val fill = Color(0xFF111A2E)
        val shown = menuArtworkFill(fill, theme, artwork, obsidian = true)
        assertNotEquals(fill, shown)
        assertEquals(1f, shown.alpha, 0f)
    }

    @Test fun `a fill without the accent stays`() {
        val clear = Color.Black.copy(alpha = .04f)
        assertEquals(clear, menuArtworkFill(clear, theme, artwork, obsidian = false))
    }
}
