package com.nuvio.tv.ui.screens.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class V2ChoiceNamesTest {
    @Test
    fun `names that fit stay beside their picture`() {
        assertEquals(1, fittingLines(listOf(50, 40), listOf(1, 1), room = 90))
        assertEquals(2, fittingLines(listOf(60, 70), listOf(2, 1), room = 90))
    }

    @Test
    fun `a word wider than the room or a third line doesn't fit`() {
        assertNull(fittingLines(listOf(60, 40), listOf(2, 1), room = 33))
        assertNull(fittingLines(listOf(60, 40), listOf(3, 1), room = 90))
        assertNull(fittingLines(listOf(10), listOf(Int.MAX_VALUE), room = -5))
    }
}
