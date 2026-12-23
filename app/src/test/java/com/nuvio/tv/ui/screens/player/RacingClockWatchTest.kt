package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class RacingClockWatchTest {

    private val watch = RacingClockWatch()
    private var nowMs = 0L
    private var positionMs = 1_095_808L

    /** Reads the clock every 20 ms for [forMs] while it moves at [rate]; returns the rates reported. */
    private fun play(forMs: Long, rate: Float, asked: Float = 1f): List<Float> {
        val startMs = nowMs
        val startPositionMs = positionMs
        val reported = mutableListOf<Float>()
        while (nowMs - startMs < forMs) {
            nowMs += 20L
            positionMs = startPositionMs + ((nowMs - startMs) * rate).toLong()
            watch.onReading(nowMs, positionMs, asked)?.let { reported.add(it) }
        }
        return reported
    }

    @Test
    fun `a clock at four times the speed is reported once with its rate`() {
        val reported = play(forMs = 25_000L, rate = 4f)
        assertEquals(1, reported.size)
        assertEquals(4f, reported.single(), 0.05f)
    }

    @Test
    fun `it is found when the position moves in jumps of about a second`() {
        var found: Float? = null
        val smoothedStart = positionMs
        while (nowMs < 10_000L && found == null) {
            nowMs += 20L
            val jumps = nowMs / 345L
            found = watch.onReading(nowMs, smoothedStart + nowMs + jumps * 1_035L, 1f)
        }
        assertNotNull(found)
        assertEquals(4f, found!!, 0.4f)
    }

    @Test
    fun `normal playback stays quiet`() {
        assertEquals(emptyList<Float>(), play(forMs = 60_000L, rate = 1f))
        assertEquals(emptyList<Float>(), play(forMs = 60_000L, rate = 1.05f))
    }

    @Test
    fun `other speeds are measured against what was asked`() {
        assertEquals(emptyList<Float>(), play(forMs = 20_000L, rate = 2f, asked = 2f))
        assertEquals(emptyList<Float>(), play(forMs = 20_000L, rate = 0.5f, asked = 0.5f))
    }

    @Test
    fun `a change of speed starts a new measurement`() {
        assertEquals(emptyList<Float>(), play(forMs = 20_000L, rate = 2f, asked = 2f))
        assertEquals(emptyList<Float>(), play(forMs = 700L, rate = 2f, asked = 1f))
        assertEquals(emptyList<Float>(), play(forMs = 20_000L, rate = 1f, asked = 1f))
    }

    @Test
    fun `seeks and single steps stay quiet`() {
        repeat(5) {
            assertEquals(emptyList<Float>(), play(forMs = 3_000L, rate = 1f))
            positionMs += 600_000L
            watch.restart()
            assertEquals(emptyList<Float>(), play(forMs = 3_000L, rate = 1f))
            positionMs += 2_500L
            assertEquals(emptyList<Float>(), play(forMs = 3_000L, rate = 1f))
            positionMs -= 300_000L
        }
    }

    @Test
    fun `a short race that settles stays quiet`() {
        assertEquals(emptyList<Float>(), play(forMs = 2_500L, rate = 4f))
        assertEquals(emptyList<Float>(), play(forMs = 20_000L, rate = 1f))
        assertNull(watch.onReading(nowMs + 20L, positionMs + 20L, 1f))
    }

    @Test
    fun `the line names what is known and what is not`() {
        assertEquals(
            "racing rate=4.02 asked=1.0 requestedRateHz=48000 encoding=2 outputChangedMsAgo=13700 probeClosedMsAgo=450",
            racingClockLine(4.017f, 1f, 48_000, "2", 13_700L, 450L)
        )
        assertEquals(
            "racing rate=2.00 asked=1.0 requestedRateHz=unknown encoding=unknown outputChangedMsAgo=never probeClosedMsAgo=never",
            racingClockLine(2f, 1f, null, null, null, null)
        )
    }
}
