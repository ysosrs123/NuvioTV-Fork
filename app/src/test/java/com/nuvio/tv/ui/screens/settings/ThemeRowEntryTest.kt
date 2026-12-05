package com.nuvio.tv.ui.screens.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ThemeRowEntryTest {
    @Test
    fun `entering the row lands on the selected theme`() {
        assertEquals(5, themeRowEntryIndex(selectedIndex = 5, laidOut = (3..8).toList() + 0, themeCount = 10))
        assertEquals(5, themeRowEntryIndex(selectedIndex = 5, laidOut = (5..9).toList(), themeCount = 10))
    }

    @Test
    fun `selected theme first in the list still lands on it`() {
        assertEquals(0, themeRowEntryIndex(selectedIndex = 0, laidOut = (0..4).toList(), themeCount = 10))
    }

    @Test
    fun `falls back to the first theme when the selected one is not laid out`() {
        assertEquals(0, themeRowEntryIndex(selectedIndex = 9, laidOut = (0..4).toList(), themeCount = 10))
    }

    @Test
    fun `falls back to the first laid out theme when neither is laid out`() {
        assertEquals(4, themeRowEntryIndex(selectedIndex = 9, laidOut = (4..7).toList(), themeCount = 10))
    }

    @Test
    fun `unknown selection uses the first theme`() {
        assertEquals(0, themeRowEntryIndex(selectedIndex = -1, laidOut = (0..4).toList(), themeCount = 10))
    }

    @Test
    fun `locked chips never take the entry`() {
        assertEquals(9, themeRowEntryIndex(selectedIndex = 2, laidOut = (9..12).toList(), themeCount = 10))
        assertNull(themeRowEntryIndex(selectedIndex = 2, laidOut = (10..12).toList(), themeCount = 10))
        assertNull(themeRowEntryIndex(selectedIndex = 0, laidOut = emptyList(), themeCount = 0))
    }
}
