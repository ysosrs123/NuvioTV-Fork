package com.nuvio.tv.core.player.amlfel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class FelClockDriftTest {

    private class Run(val corrections: Int, val meanOffset90k: Double)

    /**
     * One hour of reads every 500 ms (+-10 ms) of a clock that steps one display period per vsync, against an audio
     * clock with 2 ms of jitter.
     */
    private fun play(hz: Double, seed: Int, judge: (Int) -> FelClockDrift.Action): Run {
        val rnd = Random(seed)
        val period = 90_000.0 / hz
        var lastVsync = rnd.nextDouble(period) - period
        var t = 0.0
        var clock = 0.0
        var corrections = 0
        var offsetSum = 0.0
        val reads = 7_200
        repeat(reads) {
            t += 45_000 + rnd.nextDouble(-900.0, 900.0)
            while (lastVsync + period <= t) {
                lastVsync += period
                clock += period
            }
            val audio = t + rnd.nextDouble(-300.0, 300.0)
            val drift = (clock - audio).toInt()
            offsetSum += clock - t
            when (val action = judge(drift)) {
                FelClockDrift.Action.None -> Unit
                FelClockDrift.Action.Resync -> { clock = audio; corrections++ }
                is FelClockDrift.Action.Shift -> { clock += action.by90k; corrections++ }
            }
        }
        return Run(corrections, offsetSum / reads)
    }

    private val oldRule: (Int) -> FelClockDrift.Action = {
        if (abs(it) >= 2_250) FelClockDrift.Action.Resync else FelClockDrift.Action.None
    }

    @Test fun `the vsync steps alone almost never move the clock`() {
        for (hz in listOf(23.976, 24.0, 25.0, 29.97, 50.0, 59.94, 60.0)) {
            for (seed in 1..3) {
                val run = play(hz, seed, FelClockDrift()::judge)
                assertTrue("$hz Hz seed $seed: ${run.corrections} an hour", run.corrections <= 40)
                assertTrue("$hz Hz seed $seed: offset ${run.meanOffset90k}", abs(run.meanOffset90k) < 1_800)
            }
        }
    }

    @Test fun `a single 25 ms window re-sets hundreds of times an hour at 24p`() {
        val run = play(23.976, 1, oldRule)
        assertTrue("got ${run.corrections}", run.corrections > 300)
    }

    @Test fun `a steady offset is shifted out once enough reads agree`() {
        val drift = FelClockDrift()
        repeat(15) { assertEquals(FelClockDrift.Action.None, drift.judge(3_000)) }
        assertEquals(FelClockDrift.Action.Shift(-3_000), drift.judge(3_000))
    }

    @Test fun `a large jump re-sets at once`() {
        val drift = FelClockDrift()
        assertEquals(FelClockDrift.Action.Resync, drift.judge(-9_000))
        assertEquals(FelClockDrift.Action.Resync, drift.judge(5_000))
    }

    @Test fun `history starts again after a correction or a reset`() {
        val drift = FelClockDrift()
        repeat(16) { drift.judge(3_000) }
        repeat(15) { assertEquals(FelClockDrift.Action.None, drift.judge(3_000)) }
        drift.reset()
        repeat(15) { assertEquals(FelClockDrift.Action.None, drift.judge(3_000)) }
    }
}
