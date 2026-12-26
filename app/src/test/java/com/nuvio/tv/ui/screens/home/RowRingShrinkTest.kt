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

    @Test
    fun `a card brought into view by the closing one needs no scrolling, at any moment of the closing`() {
        for (left in listOf(240, 130, 40, 0)) {
            assertEquals(0f, stationaryScrollDistance(700f + left, 240f, 50f, 1000f, left, isRtl = false), 0f)
            assertEquals(0f, stationaryScrollDistance(60f - left, 240f, 50f, 1000f, left, isRtl = true), 0f)
        }
    }

    @Test
    fun `a card that rests past the edge scrolls the same way at any moment of the closing`() {
        for (left in listOf(240, 130, 40, 0)) {
            assertEquals(40f, stationaryScrollDistance(800f + left, 240f, 50f, 1000f, left, isRtl = false), 0f)
            assertEquals(-30f, stationaryScrollDistance(20f - left, 240f, 50f, 1000f, left, isRtl = true), 0f)
        }
    }

    @Test
    fun `with nothing closing the row scrolls as far as the card needs`() {
        assertEquals(0f, stationaryScrollDistance(300f, 240f, 50f, 1000f, 0, isRtl = false), 0f)
        assertEquals(-20f, stationaryScrollDistance(30f, 240f, 50f, 1000f, 0, isRtl = false), 0f)
        assertEquals(140f, stationaryScrollDistance(900f, 240f, 50f, 1000f, 0, isRtl = false), 0f)
        assertEquals(250f, stationaryScrollDistance(300f, 1200f, 50f, 1000f, 0, isRtl = false), 0f)
        assertEquals(500f, stationaryScrollDistance(300f, 1200f, 50f, 1000f, 0, isRtl = true), 0f)
    }
}
