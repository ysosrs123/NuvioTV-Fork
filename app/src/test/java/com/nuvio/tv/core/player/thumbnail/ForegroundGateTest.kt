package com.nuvio.tv.core.player.thumbnail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Thumbnails wait while the app is not in front, and pick up where they were when it comes back. */
class ForegroundGateTest {
    @Test fun homeDuringATitleMakesThumbnailsWait() {
        assertTrue(ForegroundGate.waits(hostResumed = false, playerClosed = false))
        assertFalse(ForegroundGate.waits(hostResumed = true, playerClosed = false))
    }

    @Test fun thePassThatFinishesAfterThePlayerClosedCarriesOn() {
        assertFalse(ForegroundGate.waits(hostResumed = false, playerClosed = true))
        assertFalse(ForegroundGate.waits(hostResumed = false, playerClosed = true, appInFront = true))
    }

    @Test fun anotherAppInFrontStopsThePassAfterThePlayerToo() {
        assertTrue(ForegroundGate.waits(hostResumed = false, playerClosed = true, appInFront = false))
        assertTrue(ForegroundGate.waits(hostResumed = false, playerClosed = false, appInFront = false))
    }

    @Test fun timeAwayIsNotAStallOnTheGeneratingScreen() {
        val started = 100_000L
        val lastPicture = 110_000L
        val home = lastPicture + 5_000L
        val back = home + 5 * 60_000L
        fun reason(startedAt: Long, progressAt: Long) = PrepareHandover.reason(
            nowMs = back, startedAtMs = startedAt, lastProgressAtMs = progressAt, leftS = 60,
            done = 20, total = 105, finished = false, rateLimited = false,
        )

        assertEquals(PrepareHandover.Reason.STALLED, reason(started, lastPicture))
        assertNull(reason(ForegroundGate.shifted(started, home, back), ForegroundGate.shifted(lastPicture, home, back)))
        assertEquals(lastPicture + 5 * 60_000L, ForegroundGate.shifted(lastPicture, home, back))
    }

    @Test fun awayCountsFromHomeEvenWhenTheWaitStartsLater() {
        val lastPicture = 110_000L
        val home = 120_000L
        val back = home + 60_000L
        // The worker only noticed 12 s after Home (a download under way): those 12 s are time away too.
        assertEquals(lastPicture + 60_000L, ForegroundGate.shifted(lastPicture, home, back))
        assertNull(PrepareHandover.reason(
            nowMs = back, startedAtMs = 100_000L, lastProgressAtMs = ForegroundGate.shifted(lastPicture, home, back),
            leftS = 60, done = 20, total = 105, finished = false, rateLimited = false,
        ))
    }

    @Test fun aClockSetWhileAwayStartsAgainOnReturn() {
        assertEquals(180_000L, ForegroundGate.shifted(150_000L, 120_000L, 180_000L))
    }

    @Test fun anUnsetClockStaysUnset() {
        assertEquals(0L, ForegroundGate.shifted(0L, 1_000L, 30_000L))
        assertEquals(5_000L, ForegroundGate.shifted(5_000L, 30_000L, 30_000L))
    }

    @Test fun theAfterClosePassWaitsWhileKeysArePressed() {
        assertTrue(ForegroundGate.busy(playerClosed = true, msSinceKey = 0L))
        assertTrue(ForegroundGate.busy(playerClosed = true, msSinceKey = ForegroundGate.QUIET_MS - 1))
        assertFalse(ForegroundGate.busy(playerClosed = true, msSinceKey = ForegroundGate.QUIET_MS))
        assertFalse(ForegroundGate.busy(playerClosed = true, msSinceKey = Long.MAX_VALUE))
    }

    @Test fun keysNeverHoldThePassWhileThePlayerIsOpen() {
        assertFalse(ForegroundGate.busy(playerClosed = false, msSinceKey = 0L))
    }
}
