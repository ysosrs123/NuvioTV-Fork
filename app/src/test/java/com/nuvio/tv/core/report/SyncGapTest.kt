package com.nuvio.tv.core.report

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncGapTest {

    private val s = 1_000_000_000L
    private val frameNs = 41_708_333L

    /** Plays [frames] pictures from [fromNs]; each is [gapUs] later in the film than the sound at that moment. */
    private fun SyncGap.play(fromNs: Long, frames: Int, gapUs: Long, readAgeNs: Long = 10_000_000L): List<String> =
        (0 until frames).mapNotNull { i ->
            val shown = fromNs + i * frameNs
            wantsFrames(shown)
            onSound((shown - readAgeNs) / 1_000L, shown - readAgeNs)
            onShown(shown / 1_000L + gapUs, shown)
        }

    @Test fun `sound ahead of the picture reads below zero`() {
        val gap = SyncGap()
        gap.play(100 * s, 1, 0)
        assertEquals(1, gap.play(105 * s, SyncGap.FRAMES + 1, gapUs = -80_000).size)
        assertEquals(-80, gap.gapMs)
    }

    @Test fun `nothing is asked or measured in the first seconds`() {
        val gap = SyncGap()
        assertFalse(gap.wantsFrames(100 * s))
        assertTrue(gap.play(100 * s, 100, gapUs = 0).isEmpty())
        assertNull(gap.gapMs)
        assertTrue(gap.wantsFrames(105 * s))
    }

    @Test fun `one odd picture does not move the number`() {
        val gap = SyncGap()
        gap.play(100 * s, 1, 0)
        gap.play(106 * s, 5, gapUs = 900_000)
        gap.play(107 * s, SyncGap.FRAMES - 5, gapUs = 12_000)
        assertEquals(12, gap.gapMs)
    }

    @Test fun `it is measured again a minute later, not all the time`() {
        val gap = SyncGap()
        gap.play(100 * s, 1, 0)
        assertEquals(1, gap.play(106 * s, 24 * 50, gapUs = 5_000).size)
        assertEquals(1, gap.play(170 * s, 24 * 5, gapUs = 40_000).size)
        assertEquals(40, gap.gapMs)
    }

    @Test fun `a jump forgets the number and it comes back with no new request to the decoder`() {
        val gap = SyncGap()
        gap.play(100 * s, 1, 0)
        gap.play(106 * s, SyncGap.FRAMES, gapUs = 5_000)
        assertNotNull(gap.gapMs)
        gap.restart()
        assertNull(gap.gapMs)
        for (i in 0 until 24 * 8) {
            val shown = 120 * s + i * frameNs
            gap.onSound(shown / 1_000L, shown)
            gap.onShown(shown / 1_000L + 7_000L, shown)
        }
        assertEquals(7, gap.gapMs)
    }

    @Test fun `an old sound position is not used`() {
        val gap = SyncGap()
        gap.play(100 * s, 1, 0)
        assertTrue(gap.play(106 * s, 60, gapUs = 0, readAgeNs = 400_000_000L).isEmpty())
        assertNull(gap.gapMs)
    }

    @Test fun `switched off it asks nothing`() {
        val gap = SyncGap { false }
        gap.play(100 * s, 1, 0)
        assertFalse(gap.wantsFrames(110 * s))
        assertTrue(gap.play(111 * s, 60, gapUs = 0).isEmpty())
    }
}
