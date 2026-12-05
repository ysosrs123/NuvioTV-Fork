package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoRangesCardRuleTest {
    @Test
    fun `a stalled start that got the film from a no-range server gets the card`() {
        assertTrue(PlayerErrorCauses.sourceCannotJump(indexJumpTriedOnNoRangeLink = true, bytesLoaded = 420_000_000L))
    }

    @Test
    fun `a server that sent almost nothing keeps the silent or slow checks`() {
        assertFalse(PlayerErrorCauses.sourceCannotJump(indexJumpTriedOnNoRangeLink = true, bytesLoaded = 10_000L))
    }

    @Test
    fun `a server that serves ranges never gets the card`() {
        assertFalse(PlayerErrorCauses.sourceCannotJump(indexJumpTriedOnNoRangeLink = false, bytesLoaded = 420_000_000L))
    }
}
