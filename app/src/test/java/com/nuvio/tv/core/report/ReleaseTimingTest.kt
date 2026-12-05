package com.nuvio.tv.core.report

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseTimingTest {
    private val period = 41_708_333L

    @Test fun `a release gap lands in its film-period band`() {
        assertEquals(0, releaseGapIndex(0L, period))
        assertEquals(0, releaseGapIndex(period / 2 - 1, period))
        assertEquals(1, releaseGapIndex(period, period))
        assertEquals(1, releaseGapIndex(33_333_333L, period))
        assertEquals(1, releaseGapIndex(50_000_000L, period))
        assertEquals(2, releaseGapIndex(2 * period, period))
        assertEquals(3, releaseGapIndex(3 * period, period))
        assertEquals(RELEASE_GAP_EDGES_PERIODS.size + 1, RELEASE_TIGHT_INDEX)
    }

    @Test fun `even frames on a matched screen all count as one period and none as tight`() {
        val counter = ReleaseTimingCounter().apply { framePeriodNs = period }
        var now = 1_000_000_000L
        var release = now + 45_000_000L
        repeat(25) {
            counter.onFrame(now, release)
            now += period
            release += period
        }
        val out = IntArray(RELEASE_BUCKET_COUNT)
        counter.drainInto(out)
        assertArrayEquals(intArrayOf(0, 24, 0, 0, 0), out)
        counter.drainInto(out)
        assertArrayEquals(IntArray(RELEASE_BUCKET_COUNT), out)
    }

    @Test fun `3 to 2 on a 60 Hz screen is normal, a held frame and a late one are counted`() {
        val counter = ReleaseTimingCounter().apply { framePeriodNs = period }
        var release = 2_000_000_000L
        counter.onFrame(release - 45_000_000L, release)
        for (gap in listOf(33_333_333L, 50_000_000L, 33_333_333L, 83_333_333L)) {
            release += gap
            counter.onFrame(release - 45_000_000L, release)
        }
        release += 33_333_333L
        counter.onFrame(release + 1_000_000L, release)
        val out = IntArray(RELEASE_BUCKET_COUNT)
        counter.drainInto(out)
        assertArrayEquals(intArrayOf(0, 4, 1, 0, 1), out)
    }

    @Test fun `no gap is counted after a restart or without a known frame rate`() {
        val counter = ReleaseTimingCounter()
        counter.onFrame(1_000_000_000L, 1_045_000_000L)
        counter.onFrame(1_041_000_000L, 1_086_000_000L)
        counter.framePeriodNs = period
        counter.restart()
        counter.onFrame(5_000_000_000L, 5_045_000_000L)
        val out = IntArray(RELEASE_BUCKET_COUNT)
        counter.drainInto(out)
        assertEquals(0, out.sum())
    }

    @Test fun `a start, seek, resume or track change begins a settling time, a subtitle pick does not`() {
        assertTrue(startsSettling(RecorderEvent.PLAY, ""))
        assertTrue(startsSettling(RecorderEvent.SEEK, ""))
        assertTrue(startsSettling(RecorderEvent.OPEN, "engine=EXO"))
        assertTrue(startsSettling(RecorderEvent.TRACK, "audio_selected index=1"))
        assertFalse(startsSettling(RecorderEvent.TRACK, "subtitle_selected index=2"))
        assertFalse(startsSettling(RecorderEvent.PAUSE, ""))
        assertFalse(startsSettling(RecorderEvent.DISPLAY_MODE, ""))
    }

    @Test fun `the ring keeps release bands and settling per sample and leaves untimed rows unknown`() {
        val ring = SampleRing(capacity = 3, withFrameBuckets = true)
        fun add(time: Long, releases: IntArray?, settling: Int) = ring.add(
            timeMs = time, readyAheadMs = 0, droppedFrames = 0, audioUnderruns = 0, ownCpuTenths = 0, rssKb = 0,
            javaHeapKb = 0, nativeHeapKb = 0, memAvailableKb = 0, bufferCapKb = 0, thermalStatus = 0,
            loaderActive = 0, tunnelled = 0, playing = 1, releaseBuckets = releases, settling = settling
        )
        add(1_000L, intArrayOf(0, 9, 9, 9, 9), 0)
        add(2_000L, intArrayOf(0, 23, 1, 0, 2), 1)
        add(3_000L, null, 0)
        add(4_000L, intArrayOf(1, 22, 0, 0, 0), 0)
        val samples = ring.snapshot(4_000L)
        assertArrayEquals(
            intArrayOf(0, 23, 1, 0, 2, -1, -1, -1, -1, -1, 1, 22, 0, 0, 0),
            samples.releaseBuckets
        )
        assertArrayEquals(byteArrayOf(1, 0, 0), samples.settling)
    }
}
