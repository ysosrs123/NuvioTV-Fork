package com.nuvio.tv.ui.screens.search

import com.nuvio.tv.ui.v2.components.ArcLook
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchButtonLookTest {

    @Test
    fun `only Arc's Pure Black moves the search bar buttons onto the look's control`() {
        val arc = ArcLook.entries.filter { it != ArcLook.STANDARD }.associateWith { searchButtonTakesArcControl(true, it) }

        assertEquals(
            mapOf(
                ArcLook.FROSTED_GLASS to false,
                ArcLook.LIQUID_GLASS to false,
                ArcLook.PURE_BLACK to true,
                ArcLook.OBSIDIAN to false
            ),
            arc
        )
    }

    @Test
    fun `only Arc's Pure Black gives the recent searches and Clear history the pale pill`() {
        ArcLook.entries.forEach { look ->
            assertEquals(look == ArcLook.PURE_BLACK, recentSearchTakesPill(true, look))
            assertEquals(false, recentSearchTakesPill(false, look))
        }
    }

    @Test
    fun `Nuvio Original keeps the look's control in every look`() {
        ArcLook.entries.forEach { assertEquals(true, searchButtonTakesArcControl(false, it)) }
    }
}
