package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PassthroughReadStillCurrentTest {
    private val player = Any()

    @Test
    fun `result is used for the same player and stream`() {
        assertTrue(passthroughReadStillCurrent(player, player, "a", "a"))
    }

    @Test
    fun `result is dropped when the player was rebuilt or released`() {
        assertFalse(passthroughReadStillCurrent(player, Any(), "a", "a"))
        assertFalse(passthroughReadStillCurrent(player, null, "a", "a"))
        assertFalse(passthroughReadStillCurrent(null, null, "a", "a"))
    }

    @Test
    fun `result is dropped when the stream changed`() {
        assertFalse(passthroughReadStillCurrent(player, player, "a", "b"))
    }
}
