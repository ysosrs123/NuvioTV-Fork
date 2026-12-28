package com.nuvio.tv.ui.screens.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsUnfoldingExplanationTest {
    @Test
    fun `the page stays put while the whole text is in view`() {
        assertNull(hiddenPart(width = 600, height = 120, visibleHeight = 120f, margin = 12f))
        assertNull(hiddenPart(width = 600, height = 120, visibleHeight = 119.4f, margin = 12f))
    }

    @Test
    fun `a text below the edge is asked for with the margin of its row`() {
        val part = hiddenPart(width = 600, height = 120, visibleHeight = 70f, margin = 12f)!!
        assertEquals(0f, part.top)
        assertEquals(132f, part.bottom)
        assertEquals(600f, part.right)
    }
}
