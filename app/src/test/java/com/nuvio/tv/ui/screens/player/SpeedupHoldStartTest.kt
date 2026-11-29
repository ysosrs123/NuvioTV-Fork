package com.nuvio.tv.ui.screens.player

import android.content.ComponentCallbacks2
import com.nuvio.tv.core.player.SpeedupWarningHold
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The warning hold reaches the read-ahead only: a film that starts during it gets its usual downloads. */
class SpeedupHoldStartTest {

    private val mb = 1024L * 1024L
    private var now = 1_000_000L

    private fun startDownloads(roomBytes: Long): Int {
        val policy = AutoSpeedupPolicy(6, 16L * mb)
        var bytes = 0L
        repeat(18) {
            now += 500L
            bytes += 30_000L * 1000L / 8L / 2L
            policy.onSample(
                AutoSpeedupPolicy.Sample(
                    now, 5_000L, true, 0, bytes, roomBytes = roomBytes, fileBitrate = 80_000_000L,
                )
            )
        }
        return policy.downloads
    }

    private fun heldHold() = SpeedupWarningHold(
        smallBox = true, fireOs = false, inFront = { true }, clock = { now }, stands = { true },
    ).also { assertTrue(it.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)) }

    @Test
    fun `the hold's room would cut a new film's start to one download`() {
        val hold = heldHold()
        assertEquals(1, startDownloads(hold.room(500 * mb, now)))
    }

    @Test
    fun `the downloads plan with the box's own room, so the start stays as without a hold`() {
        val hold = heldHold()
        assertTrue(hold.active)
        assertEquals(3, startDownloads(500 * mb))
    }

    @Test
    fun `during the hold the read-ahead gets nothing`() {
        val hold = heldHold()
        val readAheadRoom = PlayerMemoryRules.readAheadRoomFor(hold, 500 * mb, now)
        assertEquals(0, AutoSpeedupPolicy.lentReadAhead(4, 16L * mb, 144L * mb, readAheadRoom))
        assertEquals(4, AutoSpeedupPolicy.lentReadAhead(4, 16L * mb, 144L * mb, 500 * mb))
    }
}
