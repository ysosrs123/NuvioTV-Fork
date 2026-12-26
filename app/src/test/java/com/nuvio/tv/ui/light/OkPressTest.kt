package com.nuvio.tv.ui.light

import com.nuvio.tv.ui.light.OkPress.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OkPressTest {
    private val ok = OkPress()

    @Test
    fun `a short press is one click`() {
        assertEquals(Step.PRESS, ok.down(0, canHold = true))
        assertTrue(ok.up())
    }

    @Test
    fun `a hold runs once and its key-up is not a click`() {
        assertEquals(listOf(Step.PRESS, Step.HOLD, Step.NONE), (0..2).map { ok.down(it, canHold = true) })
        assertFalse(ok.up())
    }

    @Test
    fun `after a hold whose key-up went to the menu, the next press is one click`() {
        ok.down(0, canHold = true)
        ok.down(1, canHold = true)
        assertEquals(Step.PRESS, ok.down(0, canHold = true))
        assertTrue(ok.up())
    }

    @Test
    fun `without a hold action a long press is still a click`() {
        assertEquals(listOf(Step.PRESS, Step.NONE), (0..1).map { ok.down(it, canHold = false) })
        assertTrue(ok.up())
    }
}
