package com.nuvio.tv.ui.screens.addon

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AddressFieldLeavesTest {
    private fun leaves(key: Int, action: Int = KeyEvent.ACTION_DOWN, keyboard: Boolean = false, mirrored: Boolean = false) =
        addressFieldLeaves(key, action, keyboard, mirrored)

    @Test fun `the remote gets out of the address field once the keyboard is closed`() {
        assertEquals(AddressFieldExit.DOWN, leaves(KeyEvent.KEYCODE_DPAD_DOWN))
        assertEquals(AddressFieldExit.INSTALL, leaves(KeyEvent.KEYCODE_DPAD_RIGHT))
        assertEquals(AddressFieldExit.FIELD, leaves(KeyEvent.KEYCODE_DPAD_UP))
    }

    @Test fun `only the press counts, and other keys stay with the text`() {
        assertNull(leaves(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.ACTION_UP))
        assertNull(leaves(KeyEvent.KEYCODE_DPAD_LEFT))
        assertNull(leaves(KeyEvent.KEYCODE_A))
    }

    @Test fun `in Arabic and Hebrew Install is to the left`() {
        assertEquals(AddressFieldExit.INSTALL, leaves(KeyEvent.KEYCODE_DPAD_LEFT, mirrored = true))
        assertNull(leaves(KeyEvent.KEYCODE_DPAD_RIGHT, mirrored = true))
    }

    @Test fun `on a real keyboard Right moves the cursor`() {
        assertNull(leaves(KeyEvent.KEYCODE_DPAD_RIGHT, keyboard = true))
    }
}
