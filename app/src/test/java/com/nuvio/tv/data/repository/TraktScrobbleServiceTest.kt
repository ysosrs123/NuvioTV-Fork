package com.nuvio.tv.data.repository

import io.mockk.mockk
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Covers the dedup decision only: a stop or pause dispatched while a start for
 * the same item was still in flight must not be dropped by the dedup window.
 */
class TraktScrobbleServiceTest {

    private fun service() = TraktScrobbleService(
        traktApi = mockk(relaxed = true),
        traktAuthService = mockk(relaxed = true),
        traktProgressService = mockk(relaxed = true),
        profileManager = mockk(relaxed = true)
    )

    private fun stamp(
        action: String,
        itemKey: String = BRAVEHEART,
        progress: Float = 45.59f,
        timestampMs: Long = 1_000_000L,
        profileId: Int = 1
    ) = TraktScrobbleService.ScrobbleStamp(
        profileId = profileId,
        action = action,
        itemKey = itemKey,
        progress = progress,
        timestampMs = timestampMs
    )

    @Test
    fun `stop is not skipped while a start for the same item is still in flight`() {
        val skip = service().shouldSkipDecision(
            last = stamp(action = "stop", timestampMs = 1_000_000L),
            issued = stamp(action = "start", timestampMs = 1_001_150L),
            nowMs = 1_001_320L,
            profileId = 1,
            action = "stop",
            itemKey = BRAVEHEART,
            progress = 45.597f
        )
        assertFalse(skip)
    }

    @Test
    fun `pause is not skipped while a start for the same item is still in flight`() {
        val skip = service().shouldSkipDecision(
            last = stamp(action = "pause", timestampMs = 1_000_000L),
            issued = stamp(action = "start", timestampMs = 1_001_150L),
            nowMs = 1_001_320L,
            profileId = 1,
            action = "pause",
            itemKey = BRAVEHEART,
            progress = 45.597f
        )
        assertFalse(skip)
    }

    @Test
    fun `a genuine repeat stop inside the window is still skipped`() {
        val skip = service().shouldSkipDecision(
            last = stamp(action = "stop", timestampMs = 1_000_000L),
            issued = stamp(action = "stop", timestampMs = 1_000_000L),
            nowMs = 1_001_300L,
            profileId = 1,
            action = "stop",
            itemKey = BRAVEHEART,
            progress = 45.597f
        )
        assertTrue(skip)
    }

    @Test
    fun `a start is never rescued by the in-flight guard`() {
        val skip = service().shouldSkipDecision(
            last = stamp(action = "start", timestampMs = 1_000_000L),
            issued = stamp(action = "start", timestampMs = 1_000_000L),
            nowMs = 1_001_300L,
            profileId = 1,
            action = "start",
            itemKey = BRAVEHEART,
            progress = 45.597f
        )
        assertTrue(skip)
    }

    @Test
    fun `a stop on one thread and a start on another are both sent`() {
        repeat(200) {
            val service = service()
            val ready = java.util.concurrent.CyclicBarrier(2)
            var stopSent = false
            var startSent = false
            val stop = Thread {
                ready.await()
                stopSent = service.claimSend(1, "stop", BRAVEHEART, 45.6f, 1_000_000L)
            }
            val start = Thread {
                ready.await()
                startSent = service.claimSend(1, "start", OTHER, 0f, 1_000_000L)
            }
            stop.start()
            start.start()
            stop.join(5_000L)
            start.join(5_000L)
            assertTrue(stopSent)
            assertTrue(startSent)
        }
    }

    @Test
    fun `a stop claimed on another thread after a start sees the start in flight`() {
        val service = service()
        assertTrue(service.claimSend(1, "start", BRAVEHEART, 45.59f, 1_000_000L))
        var stopSent = false
        val stop = Thread { stopSent = service.claimSend(1, "stop", BRAVEHEART, 45.6f, 1_000_500L) }
        stop.start()
        stop.join(5_000L)
        assertTrue(stopSent)
    }

    private companion object {
        const val BRAVEHEART = "movie:tt0112573:0"
        const val OTHER = "movie:tt0000001:0"
    }
}
