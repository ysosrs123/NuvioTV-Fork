package com.nuvio.tv.ui.screens.home

import org.junit.Assert.assertEquals
import org.junit.Test

class HeroScoutLineTest {

    @Test
    fun `the description gives up a line when Scout's line is shown`() {
        assertEquals(3, heroDescriptionLines(4, scoutLine = true))
        assertEquals(4, heroDescriptionLines(4, scoutLine = false))
    }

    @Test
    fun `the description always keeps one line`() {
        assertEquals(1, heroDescriptionLines(1, scoutLine = true))
    }
}
