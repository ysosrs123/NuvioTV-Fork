package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FrameLeadWindowTest {

    @Test
    fun `lead is the average over the recent frames, not the whole session`() {
        val window = FrameLeadWindow()
        var total = -60_000_000_000L
        var count = 30_000
        assertNull(window.update(total, count, nowMs = 100_000L, lastSeekAtMs = 0L))
        for (second in 1..10) {
            total += 24 * 44_000L
            count += 24
            assertEquals(44_000L, window.update(total, count, nowMs = 100_000L + second * 1_000L, lastSeekAtMs = 0L))
        }
    }

    @Test
    fun `a seek starts a new window after the passed-over frames`() {
        val window = FrameLeadWindow()
        var total = 0L
        var count = 0
        var now = 10_000L
        window.update(total, count, now, 0L)
        repeat(3) {
            total += 24 * 40_000L; count += 24; now += 1_000L
            window.update(total, count, now, 0L)
        }

        val seekAt = now + 200L
        total += 48 * -3_000_000L; count += 48; now += 1_000L
        assertEquals(40_000L, window.update(total, count, now, seekAt))

        total += 24 * -2_000_000L; count += 24; now += 1_000L
        assertEquals(40_000L, window.update(total, count, now, seekAt))

        total += 24 * 45_000L; count += 24; now += 1_000L
        assertEquals(45_000L, window.update(total, count, now, seekAt))
        total += 24 * 45_000L; count += 24; now += 1_000L
        assertEquals(45_000L, window.update(total, count, now, seekAt))
    }

    @Test
    fun `old frames leave the window`() {
        val window = FrameLeadWindow(windowMs = 3_000L)
        var total = 0L
        var count = 0
        var now = 0L
        window.update(total, count, 1L, 0L)
        repeat(5) {
            total += 24 * -500_000L; count += 24; now += 1_000L
            window.update(total, count, now, 0L)
        }
        repeat(3) {
            total += 24 * 30_000L; count += 24; now += 1_000L
            window.update(total, count, now, 0L)
        }
        assertEquals(30_000L, window.update(total, count, now + 1L, 0L))
    }

    @Test
    fun `a new decoder or a long gap starts over`() {
        val window = FrameLeadWindow()
        window.update(0L, 0, 1_000L, 0L)
        assertEquals(-10_000L, window.update(-240_000L, 24, 2_000L, 0L))

        assertNull(window.update(5 * 20_000L, 5, 3_000L, 0L))
        assertEquals(20_000L, window.update(29 * 20_000L, 29, 4_000L, 0L))

        assertEquals(20_000L, window.update(29 * 20_000L + 24 * 50_000L, 53, 60_000L, 0L))
        assertEquals(50_000L, window.update(29 * 20_000L + 48 * 50_000L, 77, 61_000L, 0L))
    }
}
