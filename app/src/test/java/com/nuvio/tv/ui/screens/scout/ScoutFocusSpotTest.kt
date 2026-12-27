package com.nuvio.tv.ui.screens.scout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScoutFocusSpotTest {
    private val spot = ScoutFocusSpot("first").apply { focused("card") }

    @Test
    fun `focus brushing past the first tab on the way out does not replace the opened card`() {
        spot.leave()
        spot.focused("tab")
        spot.comeBack(land = true)
        assertEquals("card", spot.key)
        assertEquals("card", spot.pending)
    }

    @Test
    fun `nor does it on the way back, before focus has landed`() {
        spot.leave()
        spot.comeBack(land = true)
        spot.focused("tab")
        assertEquals("card", spot.key)
        spot.pending = null
        spot.focused("tab")
        assertEquals("tab", spot.key)
    }

    @Test
    fun `a pause without leaving lets focus move again`() {
        spot.leave()
        spot.stayed()
        spot.focused("other")
        assertEquals("other", spot.key)
        assertNull(spot.pending)
    }

    @Test
    fun `a part shown over the page puts focus back itself`() {
        spot.leave()
        spot.comeBack(land = false)
        assertEquals("card", spot.key)
        assertNull(spot.pending)
    }

    @Test
    fun `the first visit has nothing to come back to`() {
        spot.comeBack(land = true)
        assertNull(spot.pending)
    }
}
