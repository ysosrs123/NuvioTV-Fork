package com.nuvio.tv.data.repository

import com.nuvio.tv.core.report.FRAME_BUCKET_EDGES_MS
import com.nuvio.tv.core.report.RecorderSnapshot
import com.nuvio.tv.core.report.SampleRing
import com.nuvio.tv.core.report.liveSampleRing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportCluesTest {

    private fun SampleRing.addSecond(timeMs: Long, buckets: IntArray?) = add(
        timeMs = timeMs, readyAheadMs = 0, droppedFrames = 0, audioUnderruns = 0, ownCpuTenths = 0, rssKb = 0,
        javaHeapKb = 0, nativeHeapKb = 0, memAvailableKb = 0, bufferCapKb = 0, thermalStatus = 0, loaderActive = 0,
        tunnelled = 0, playing = 1, frameBuckets = buckets
    )

    @Test fun `frame-gap bands are kept in the always-on five minutes without a recording`() {
        val ring = liveSampleRing()
        ring.addSecond(1_000L, intArrayOf(0, 21, 2, 1, 0, 0))
        ring.addSecond(2_000L, null)
        val dto = RecorderSnapshot(enabled = true, samples = ring.snapshot(2_000L), events = emptyList()).toDto()
        assertNull(dto.recording)
        assertEquals(listOf(listOf(0, 21, 2, 1, 0, 0), emptyList()), dto.samples!!.frameBuckets)
        assertEquals(FRAME_BUCKET_EDGES_MS.toList(), dto.samples!!.frameBucketEdgesMs)
    }

    @Test fun `a ring kept without bands sends no edges`() {
        val ring = SampleRing(4)
        ring.addSecond(1_000L, intArrayOf(0, 21, 2, 1, 0, 0))
        val dto = RecorderSnapshot(enabled = true, samples = ring.snapshot(1_000L), events = emptyList()).toDto()
        assertTrue(dto.samples!!.frameBuckets.isEmpty())
        assertTrue(dto.samples!!.frameBucketEdgesMs.isEmpty())
    }

    @Test fun `box meminfo line reads the kernel's own figures in megabytes`() {
        val meminfo = "MemTotal: 1989104 kB\nMemFree: 100000 kB\nMemAvailable: 319488 kB\nBuffers: 1024 kB\n" +
            "Cached: 419840 kB\nSwapCached: 0 kB\nSwapTotal: 1048572 kB\nSwapFree: 122880 kB\n"
        assertEquals("Box meminfo: MemAvailable 312 MB, Cached 410 MB, SwapFree 120 MB", ArcHeartbeat.meminfoLine(meminfo))
        assertEquals("Box meminfo: MemAvailable 2 MB, Cached ? MB, SwapFree ? MB", ArcHeartbeat.meminfoLine("MemAvailable: 2048 kB"))
        assertNull(ArcHeartbeat.meminfoLine(null))
        assertNull(ArcHeartbeat.meminfoLine("MemTotal: 1989104 kB"))
    }

    @Test fun `exit size line gives Arc's own size and nothing when Android had none`() {
        assertEquals("Arc size at the exit: 402 MB PSS, 517 MB resident", ExitFacts.sizeLine(412_000L, 530_000L))
        assertEquals("Arc size at the exit: unknown PSS, 517 MB resident", ExitFacts.sizeLine(0L, 530_000L))
        assertNull(ExitFacts.sizeLine(0L, 0L))
    }
}
