package com.nuvio.tv.data.repository

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AddressSpaceTrimTest {
    private val long = AddressSpaceTrim.MIN_INTERVAL_MS * 10
    private val now = long * 2

    @Test fun aSmallLargestGapOrUseNearTheLimitIsDue() {
        assertTrue(AddressSpaceTrim.due(false, false, usedMb = 2_000, limitMb = 4_096, largestGapMb = 76, nowMs = now, lastTrimMs = 0))
        assertTrue(AddressSpaceTrim.due(false, false, usedMb = 3_727, limitMb = 4_096, largestGapMb = 400, nowMs = now, lastTrimMs = 0))
    }

    @Test fun roomEnoughIsNotDue() {
        assertFalse(AddressSpaceTrim.due(false, false, usedMb = 2_000, limitMb = 4_096, largestGapMb = 600, nowMs = now, lastTrimMs = 0))
    }

    @Test fun neverWhilePlayingOnSixtyFourBitOrSoonAfterTheLastTrim() {
        assertFalse(AddressSpaceTrim.due(false, true, usedMb = 3_900, limitMb = 4_096, largestGapMb = 10, nowMs = now, lastTrimMs = 0))
        assertFalse(AddressSpaceTrim.due(true, false, usedMb = 3_900, limitMb = 4_096, largestGapMb = 10, nowMs = now, lastTrimMs = 0))
        assertFalse(
            AddressSpaceTrim.due(false, false, usedMb = 3_900, limitMb = 4_096, largestGapMb = 10, nowMs = now,
                lastTrimMs = now - AddressSpaceTrim.MIN_INTERVAL_MS + 1)
        )
    }
}
