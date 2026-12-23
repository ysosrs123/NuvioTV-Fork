package com.nuvio.tv.data.local

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MenuButtonPressTest {
    private var opened = 0
    private val press = MenuButtonPress()

    private fun key(code: Int, action: Int, repeat: Int = 0, chosen: MenuButton? = MenuButton.BLUE, inPlayer: Boolean = false) =
        press.takesKey(chosen, inPlayer, code, action, repeat) { opened++ }

    @Test
    fun `one press opens the menu once and swallows its repeats and release`() {
        assertTrue(key(KeyEvent.KEYCODE_PROG_BLUE, KeyEvent.ACTION_DOWN))
        assertTrue(key(KeyEvent.KEYCODE_PROG_BLUE, KeyEvent.ACTION_DOWN, repeat = 1))
        assertTrue(key(KeyEvent.KEYCODE_PROG_BLUE, KeyEvent.ACTION_UP))
        assertFalse(key(KeyEvent.KEYCODE_PROG_BLUE, KeyEvent.ACTION_UP))
        assertEquals(1, opened)
    }

    @Test
    fun `other buttons, the player and no choice are left alone`() {
        assertFalse(key(KeyEvent.KEYCODE_PROG_RED, KeyEvent.ACTION_DOWN))
        assertFalse(key(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.ACTION_DOWN))
        assertFalse(key(KeyEvent.KEYCODE_PROG_BLUE, KeyEvent.ACTION_DOWN, inPlayer = true))
        assertFalse(key(KeyEvent.KEYCODE_PROG_BLUE, KeyEvent.ACTION_DOWN, chosen = null))
        assertEquals(0, opened)
    }

    @Test
    fun `a release that went to the menu's own window does not block the next press`() {
        assertTrue(key(KeyEvent.KEYCODE_PROG_BLUE, KeyEvent.ACTION_DOWN))
        assertTrue(key(KeyEvent.KEYCODE_PROG_BLUE, KeyEvent.ACTION_DOWN))
        assertEquals(2, opened)
    }

    @Test
    fun `a saved id comes back as its button and an unknown one as none`() {
        MenuButton.entries.forEach { assertEquals(it, MenuButton.fromId(it.id)) }
        assertNull(MenuButton.fromId("purple"))
        assertNull(MenuButton.fromId(null))
    }
}
