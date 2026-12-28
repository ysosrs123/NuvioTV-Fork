package com.nuvio.tv.ui.screens.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsChoiceListTest {
    @Test
    fun `the highlighted row is brought to the middle, and stays where it is when it is there already`() {
        assertEquals(0f, MiddleRow.calculateScrollDistance(offset = 250f, size = 100f, containerSize = 600f))
        assertEquals("the next row down", 104f, MiddleRow.calculateScrollDistance(354f, 100f, 600f))
        assertEquals("the next row up", -104f, MiddleRow.calculateScrollDistance(146f, 100f, 600f))
        assertEquals("opened a little beside the middle", 0f, MiddleRow.calculateScrollDistance(262f, 100f, 600f))
    }

    @Test
    fun `the line beside the list shows the place in it`() {
        val (top, height) = placeInList(window = 500f, rows = 40, rowHeight = 50f, scrolled = 0f, least = 24f)
        assertEquals(0f to 125f, top to height)
        assertEquals("at the end it touches the bottom", 375f, placeInList(500f, 40, 50f, 1_500f, 24f).first)
        assertEquals("a list that fits", 0f to 500f, placeInList(500f, 5, 50f, 0f, 24f))
        assertTrue("never too short to see", placeInList(500f, 5_000, 50f, 0f, 24f).second == 24f)
    }
}
