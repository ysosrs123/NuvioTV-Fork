package com.nuvio.tv.ui.screens.settings

import com.nuvio.tv.ui.v2.components.ArcLook
import com.nuvio.tv.ui.v2.components.arcOwnChosen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PickListContrastTest {

    @Test
    fun `only the glass looks tint the focused row of a pick list`() {
        val glass = ArcLook.values().filter { pickListGlass(it) }.toSet()
        assertEquals(setOf(ArcLook.LIQUID_GLASS, ArcLook.FROSTED_GLASS), glass)
    }

    @Test
    fun `a chosen chip is marked only where the look draws the body`() {
        assertTrue(arcOwnChosen(drawn = true, selected = true))
        assertFalse(arcOwnChosen(drawn = false, selected = true))
        assertFalse(arcOwnChosen(drawn = true, selected = false))
        assertFalse(arcOwnChosen(drawn = false, selected = false))
    }
}
