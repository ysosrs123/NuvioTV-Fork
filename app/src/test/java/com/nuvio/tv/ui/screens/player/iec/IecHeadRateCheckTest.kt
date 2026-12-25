package com.nuvio.tv.ui.screens.player.iec

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IecHeadRateCheckTest {
    private val step = 100_000_000L

    /** Drives a check in 0.1 s steps; [share] gives the head's speed at each step's time in seconds. */
    private class Run(val check: IecHeadRateCheck, val rate: Int) {
        var now = 0L
        var head = 0.0
        var firedAt = -1.0

        fun play(
            seconds: Double,
            steady: Boolean = true,
            full: Boolean = true,
            ranDry: (Double) -> Boolean = { false },
            share: (Double) -> Double
        ) {
            val steps = (seconds * 10).toInt()
            repeat(steps) {
                now += 100_000_000L
                head += rate * share(now / 1e9) / 10.0
                if (check.note(now, head.toLong(), rate, steady, full, ranDry(now / 1e9)) && firedAt < 0) firedAt = now / 1e9
            }
        }
    }

    @Test
    fun `a box at the real rate never trips`() {
        val run = Run(IecHeadRateCheck(), 192_000)
        run.play(120.0) { 1.0 }
        assertEquals(-1.0, run.firedAt, 0.0)
        assertEquals(1.0, run.check.lastRate, 0.01)
    }

    @Test
    fun `the Formuler's three quarters trips after the warm-up and three slow windows`() {
        val run = Run(IecHeadRateCheck(), 192_000)
        run.play(9.9) { 0.74 }
        assertEquals(-1.0, run.firedAt, 0.0)
        run.play(0.6) { 0.74 }
        assertEquals(10.0, run.firedAt, 0.15)
        assertEquals(0.74, run.check.lastRate, 0.01)
        assertEquals(3, run.check.offWindows)
    }

    @Test
    fun `only a slow window is marked for the report`() {
        val run = Run(IecHeadRateCheck(), 192_000)
        assertFalse(run.check.lastWindowSlow)
        run.play(30.0) { 1.0 }
        assertTrue(run.check.windowsMeasured > 5)
        assertFalse(run.check.lastWindowSlow)
        run.play(5.0) { 0.74 }
        assertTrue(run.check.lastWindowSlow)
        run.play(5.0) { 0.9 }
        assertFalse(run.check.lastWindowSlow)
        run.play(5.0, full = false) { 0.5 }
        assertTrue("a slow window the track was not full in still shows", run.check.lastWindowSlow)
    }

    @Test
    fun `the 176400 rate is measured against itself`() {
        val healthy = Run(IecHeadRateCheck(), 176_400)
        healthy.play(60.0) { 1.0 }
        assertEquals(-1.0, healthy.firedAt, 0.0)
        val slow = Run(IecHeadRateCheck(), 176_400)
        slow.play(15.0) { 0.74 }
        assertTrue(slow.firedAt > 0)
    }

    @Test
    fun `slight slowness and a fast head never trip`() {
        for (share in listOf(0.88, 0.95, 1.2, 1.5)) {
            val run = Run(IecHeadRateCheck(), 192_000)
            run.play(120.0) { share }
            assertEquals("share $share", -1.0, run.firedAt, 0.0)
        }
    }

    /** Dry at one step of every second. */
    private fun oncePerSecond(t: Double) = (t % 1.0) < 0.05

    @Test
    fun `an output that runs dry every second trips a little below its real rate already`() {
        for (share in listOf(0.82, 0.84, 0.88)) {
            val run = Run(IecHeadRateCheck(), 192_000)
            run.play(12.0, ranDry = ::oncePerSecond) { share }
            assertEquals("share $share", 10.0, run.firedAt, 0.15)
            assertTrue(run.check.lastWindowSlow)
        }
    }

    @Test
    fun `an output that runs dry but keeps up, or waits for the film, does not trip`() {
        val keepsUp = Run(IecHeadRateCheck(), 192_000)
        keepsUp.play(60.0, ranDry = ::oncePerSecond) { 0.95 }
        assertEquals(-1.0, keepsUp.firedAt, 0.0)
        val starved = Run(IecHeadRateCheck(), 192_000)
        starved.play(60.0, full = false, ranDry = ::oncePerSecond) { 0.6 }
        assertEquals(-1.0, starved.firedAt, 0.0)
    }

    @Test
    fun `a dry window with a stalled player thread in it is not judged`() {
        fun run(gapNanos: Long): IecHeadRateCheck {
            val check = IecHeadRateCheck()
            var now = 0L
            var head = 0.0
            while (now < 60_000_000_000L) {
                val stalled = now % 2_000_000_000L == 0L && now > 0L
                val by = if (stalled) gapNanos else 10_000_000L
                now += by
                head += 192_000 * 0.88 * by / 1e9
                if (check.note(now, head.toLong(), 192_000, steady = true, full = true, ranDry = stalled)) break
            }
            return check
        }
        assertEquals(3, run(gapNanos = 100_000_000L).offWindows)
        val stalled = run(gapNanos = 700_000_000L)
        assertEquals(0, stalled.offWindows)
        assertTrue(stalled.lastWindowSlow)
        assertFalse(stalled.lastWindowFull)
    }

    @Test
    fun `one dry window does not lower the mark for the next`() {
        val run = Run(IecHeadRateCheck(), 192_000)
        run.play(60.0, ranDry = { it in 5.0..5.1 }) { 0.88 }
        assertEquals(-1.0, run.firedAt, 0.0)
        assertEquals(0, run.check.offWindows)
    }

    @Test
    fun `a half-second freeze across a window edge does not trip`() {
        val run = Run(IecHeadRateCheck(), 192_000)
        // Windows end at 2.6, 5.1, 7.6 ...; the output stands still from 4.85 to 5.35 s, then catches up at once.
        run.play(60.0) { t -> if (t in 4.85..5.35) 0.0 else if (t in 5.35..5.45) 6.0 else 1.0 }
        assertEquals(-1.0, run.firedAt, 0.0)
    }

    @Test
    fun `freezes every few seconds on a healthy box do not add up`() {
        val run = Run(IecHeadRateCheck(), 192_000)
        run.play(120.0) { t -> if ((t % 5.0) < 0.6) 0.0 else 1.0 }
        assertEquals(-1.0, run.firedAt, 0.0)
    }

    @Test
    fun `a pause between finished windows starts over`() {
        val run = Run(IecHeadRateCheck(), 192_000)
        repeat(6) {
            run.play(7.6) { 0.74 }
            run.play(0.3, steady = false) { 0.0 }
        }
        assertEquals(-1.0, run.firedAt, 0.0)
        assertEquals(0, run.check.offWindows)
    }

    @Test
    fun `windows the track was not kept full in are measured but never judged`() {
        val run = Run(IecHeadRateCheck(), 192_000)
        run.play(60.0, full = false) { 0.74 }
        assertEquals(-1.0, run.firedAt, 0.0)
        assertFalse(run.check.lastWindowFull)
        assertTrue(run.check.windowsMeasured > 10)
    }

    @Test
    fun `a head that stands still is a lost output, not a slow box`() {
        val run = Run(IecHeadRateCheck(), 192_000)
        run.play(60.0) { 0.0 }
        assertEquals(-1.0, run.firedAt, 0.0)
        assertFalse(run.check.lastWindowFull)
        assertEquals(0, run.check.offWindows)
        assertTrue(run.check.windowsMeasured > 10)
    }

    @Test
    fun `a head that stops after slow windows breaks the run`() {
        val run = Run(IecHeadRateCheck(), 192_000)
        run.play(7.6) { 0.74 }
        assertEquals(2, run.check.offWindows)
        run.play(2.5) { 0.0 }
        assertEquals(0, run.check.offWindows)
        run.play(5.0) { 0.74 }
        assertEquals(-1.0, run.firedAt, 0.0)
    }

    @Test
    fun `a head that goes back after a flush starts a new window`() {
        val check = IecHeadRateCheck()
        val run = Run(check, 192_000)
        run.play(20.0) { 1.0 }
        assertFalse(check.note(run.now + step, 0L, 192_000, steady = true, full = true))
        run.head = 0.0
        run.now += step
        run.play(60.0) { 1.0 }
        assertEquals(-1.0, run.firedAt, 0.0)
    }
}
