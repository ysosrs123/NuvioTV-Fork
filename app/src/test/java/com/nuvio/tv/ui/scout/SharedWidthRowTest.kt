package com.nuvio.tv.ui.scout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedWidthRowTest {
    @Test
    fun `buttons are equally wide while every text fits`() {
        assertEquals(listOf(100, 100, 100), sharedWidths(listOf(90, 40, 100), 300))
    }

    @Test
    fun `a long text takes the room its neighbours don't need`() {
        val widths = sharedWidths(listOf(130, 60, 80), 300)
        assertEquals(listOf(140, 70, 90), widths)
    }

    @Test
    fun `without room for all, the short ones stay whole and the longest gives way`() {
        val widths = sharedWidths(listOf(200, 60, 80), 300)
        assertEquals(listOf(160, 60, 80), widths)
        assertTrue(sharedWidths(listOf(200, 210, 80), 300).sum() <= 300)
    }

    @Test
    fun `no room and no buttons are no trouble`() {
        assertEquals(listOf(0, 0), sharedWidths(listOf(10, 20), 0))
        assertEquals(emptyList<Int>(), sharedWidths(emptyList(), 300))
    }
}
