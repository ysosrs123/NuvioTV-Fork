package com.nuvio.tv.ui.screens.profile

import android.view.KeyEvent.ACTION_DOWN
import android.view.KeyEvent.ACTION_UP
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WholePressTest {
    private val press = WholePress()

    @Test
    fun `the end of a press that began on the keyboard does nothing`() {
        assertFalse(press.endsWith(ACTION_UP, 0))
        assertFalse("held down since the keyboard", press.endsWith(ACTION_DOWN, 3))
        assertFalse(press.endsWith(ACTION_UP, 0))
    }

    @Test
    fun `a press of its own counts once, held or not`() {
        assertFalse(press.endsWith(ACTION_DOWN, 0))
        assertFalse(press.endsWith(ACTION_DOWN, 1))
        assertTrue(press.endsWith(ACTION_UP, 0))
        assertFalse(press.endsWith(ACTION_UP, 0))
    }

    @Test
    fun `a press that lost the focus on its way does not count later`() {
        press.endsWith(ACTION_DOWN, 0)
        press.forget()
        assertFalse(press.endsWith(ACTION_UP, 0))
    }
}
