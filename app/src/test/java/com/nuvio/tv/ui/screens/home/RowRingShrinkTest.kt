package com.nuvio.tv.ui.screens.home

import org.junit.Assert.assertEquals
import org.junit.Test

class RowRingShrinkTest {
    @Test
    fun `moving right off an expanded poster aims the ring where the next one lands once it has shrunk`() {
        assertEquals(240, shrinkAhead(previous = 2, index = 3, previousWidth = 480, previousWidthAtFocus = 240))
    }

    @Test
    fun `moving left, off a poster that never grew, or from nothing leaves the aim alone`() {
        assertEquals(0, shrinkAhead(previous = 3, index = 2, previousWidth = 480, previousWidthAtFocus = 240))
        assertEquals(0, shrinkAhead(previous = 2, index = 3, previousWidth = 240, previousWidthAtFocus = 240))
        assertEquals(0, shrinkAhead(previous = -1, index = 0, previousWidth = 0, previousWidthAtFocus = 0))
        assertEquals(0, shrinkAhead(previous = 2, index = 3, previousWidth = 480, previousWidthAtFocus = 0))
        assertEquals(0, shrinkAhead(previous = 2, index = 3, previousWidth = 0, previousWidthAtFocus = 240))
    }
}
