package com.nuvio.tv.ui.screens.account

import android.view.KeyEvent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InputFieldLeavesTest {
    private fun leaves(key: Int, action: Int = KeyEvent.ACTION_DOWN, keyboard: Boolean = false) =
        inputFieldLeaves(key, action, keyboard)

    @Test
    fun `the remote gets out of a field once the keyboard is closed`() {
        assertEquals(FocusDirection.Up, leaves(KeyEvent.KEYCODE_DPAD_UP))
        assertEquals(FocusDirection.Down, leaves(KeyEvent.KEYCODE_DPAD_DOWN))
        assertEquals(FocusDirection.Left, leaves(KeyEvent.KEYCODE_DPAD_LEFT))
        assertEquals(FocusDirection.Right, leaves(KeyEvent.KEYCODE_DPAD_RIGHT))
    }

    @Test
    fun `the cursor keeps Left and Right until it stands at that end of the text`() {
        val end = TextFieldValue("192.168.1.2", TextRange(11))
        assertTrue(cursorAtEnd(KeyEvent.KEYCODE_DPAD_RIGHT, end))
        assertFalse(cursorAtEnd(KeyEvent.KEYCODE_DPAD_LEFT, end))
        val middle = TextFieldValue("192.168.1.2", TextRange(4))
        assertFalse(cursorAtEnd(KeyEvent.KEYCODE_DPAD_RIGHT, middle))
        val marked = TextFieldValue("192.168.1.2", TextRange(0, 11))
        assertFalse(cursorAtEnd(KeyEvent.KEYCODE_DPAD_RIGHT, marked))
        val empty = TextFieldValue("")
        assertTrue(cursorAtEnd(KeyEvent.KEYCODE_DPAD_LEFT, empty))
        assertTrue(cursorAtEnd(KeyEvent.KEYCODE_DPAD_RIGHT, empty))
    }

    @Test
    fun `a real keyboard still moves the cursor, and other keys stay with the field`() {
        assertNull(leaves(KeyEvent.KEYCODE_DPAD_LEFT, keyboard = true))
        assertNull(leaves(KeyEvent.KEYCODE_DPAD_RIGHT, keyboard = true))
        assertEquals(FocusDirection.Down, leaves(KeyEvent.KEYCODE_DPAD_DOWN, keyboard = true))
        assertNull(leaves(KeyEvent.KEYCODE_DPAD_CENTER))
        assertNull(leaves(KeyEvent.KEYCODE_BACK))
        assertNull(leaves(KeyEvent.KEYCODE_DPAD_DOWN, action = KeyEvent.ACTION_UP))
    }
}
