package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceholderDurationHoldTest {

    @Test
    fun aShortDurationSeenOnceIsNotYetANotice() {
        assertFalse(placeholderDurationHeld(rejectSinceMs = 0L, nowMs = 10_000L))
        assertFalse(placeholderDurationHeld(rejectSinceMs = 10_000L, nowMs = 12_999L))
    }

    @Test
    fun aShortDurationThatHoldsThreeSecondsIsANotice() {
        assertTrue(placeholderDurationHeld(rejectSinceMs = 10_000L, nowMs = 13_000L))
        assertTrue(placeholderDurationHeld(rejectSinceMs = 10_000L, nowMs = 20_000L))
    }
}
