package com.nuvio.tv.core.report

import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenTimingTest {
    private val period = 41_708_375L

    private fun ScreenTimingCounter.row() = IntArray(SCREEN_TIMING_COUNT).also(::drainInto)
    private fun IntArray.part(from: Int, size: Int) = slice(from until from + size)

    @Test fun `even frames shown on time`() {
        val counter = ScreenTimingCounter().apply { framePeriodNs = period }
        counter.onTick(1_000_000_000L, period)
        for (i in 1..24) {
            val due = 1_000_000_000L + i * period + period / 5
            counter.onHandedOver(i * 41_708L, due)
            counter.onShown(i * 41_708L, due + 1_000_000L)
        }
        counter.onTick(1_000_000_000L + 24 * period, period)
        val row = counter.row()
        assertEquals(listOf(0, 23, 0, 0), row.part(TIMING_SHOWN_GAP, SHOWN_GAP_BANDS))
        assertEquals(listOf(0, 0, 0, 24, 0, 0, 0, 0, 0), row.part(TIMING_SHOWN_DELAY, 9))
        assertEquals(24, row.part(TIMING_PHASE, PHASE_BANDS).sum())
        assertEquals(0, row[TIMING_TICK_SHIFT])
        assertEquals(0, counter.row().part(TIMING_SHOWN_GAP, TIMING_TICK_SHIFT).sum())
    }

    @Test fun `a frame shown one tick late is a long gap and a late frame though it was due on time`() {
        val counter = ScreenTimingCounter().apply { framePeriodNs = period }
        for (i in 1..4) {
            val due = i * period
            counter.onHandedOver(i.toLong(), due)
            counter.onShown(i.toLong(), if (i == 3) due + period else due)
        }
        val row = counter.row()
        assertEquals(listOf(1, 1, 1, 0), row.part(TIMING_SHOWN_GAP, SHOWN_GAP_BANDS))
        assertEquals(1, row[TIMING_SHOWN_DELAY + 6])
    }

    @Test fun `phase and tick shift`() {
        assertEquals(0, tickPhaseBand(period, 0L, period))
        assertEquals(9, tickPhaseBand(period - 1, 0L, period))
        assertEquals(9, tickPhaseBand(-1L, 0L, period))
        assertEquals(5, tickPhaseBand(period / 2 + 10, 0L, period))
        assertEquals(0, tickShift(0L, 24 * period, period))
        assertEquals(499, tickShift(0L, 24 * period + period / 2, period))
        assertEquals(99, tickShift(0L, 24 * period - period / 10, period))
    }

    @Test fun `the sound clock's wander is measured within a sample and starts over`() {
        val counter = ScreenTimingCounter()
        assertEquals(RECORDER_UNKNOWN, counter.row()[TIMING_SOUND_PUSH])
        counter.onSoundPosition(5_000_000L, 1_000_000_000L)
        counter.onSoundPosition(5_012_500L, 1_010_000_000L)
        counter.onSoundPosition(5_019_000L, 1_020_000_000L)
        assertEquals(3_500, counter.row()[TIMING_SOUND_PUSH])
        assertEquals(RECORDER_UNKNOWN, counter.row()[TIMING_SOUND_PUSH])
    }

    @Test fun `only a recording keeps screen timing, the always-on ring does not`() {
        fun SampleRing.one() = apply {
            add(0L, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, screenTiming = IntArray(SCREEN_TIMING_COUNT) { it })
        }.snapshot(0L).screenTiming
        assertEquals(null, liveSampleRing().one())
        assertEquals((0 until SCREEN_TIMING_COUNT).toList(), SampleRing(4, withScreenTiming = true).one()?.toList())
    }

    @Test fun `an uneven frame says where the sound wanted it and where the tick was`() {
        val counter = ScreenTimingCounter().apply { framePeriodNs = period }
        counter.onTick(1_000_000_000L, period)
        val first = 1_000_000_000L + period
        assertEquals(null, counter.onHandedOver(1L, first))
        assertEquals(null, counter.onHandedOver(2L, first + period))
        counter.onWanted(first + 2 * period + 5_000_000L, 700L)
        assertEquals(
            "gapUs=83416 filmUs=41708 wantedMinusDueUs=-36708 readAgeUs=700 afterTickUs=0 tickUs=41708",
            counter.onHandedOver(3L, first + 3 * period)
        )
        repeat(200) { counter.onHandedOver(it.toLong(), first + 3 * period) }
        assertEquals(null, counter.onHandedOver(9L, first + 3 * period))
        counter.startRecording()
        assertEquals(true, counter.onHandedOver(10L, first + 3 * period)?.startsWith("gapUs=0 "))
    }

    @Test fun `nothing is compared across a restart`() {
        val counter = ScreenTimingCounter().apply { framePeriodNs = period }
        counter.onShown(1L, 1_000_000_000L)
        counter.onTick(1_000_000_000L, period)
        counter.restart()
        counter.onShown(2L, 9_000_000_000L)
        counter.onTick(9_000_000_123L, period)
        val row = counter.row()
        assertEquals(0, row.part(TIMING_SHOWN_GAP, SHOWN_GAP_BANDS).sum())
        assertEquals(RECORDER_UNKNOWN, row[TIMING_TICK_SHIFT])
    }
}
