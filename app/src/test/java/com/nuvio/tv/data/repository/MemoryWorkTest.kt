package com.nuvio.tv.data.repository

import com.nuvio.tv.core.report.ReportBusy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryWorkTest {
    private val mb = 1024L * 1024L

    private fun faults(stat: String): Long = stat.toByteArray().let { MemoryWork.majorFaults(it, it.size) }

    @Test fun `major faults are read past a thread name with spaces and brackets`() {
        assertEquals(5213L, faults("4199 (nuvio (tv) x) S 300 300 0 0 -1 4194304 70001 0 5213 0 8364 1716 0 0 10 -10 132 0"))
        assertEquals(0L, faults("4199 (nuvio) S 300 300 0 0 -1 4194304 70001 0 0 0 8364"))
        assertEquals(-1L, faults(""))
        assertEquals(-1L, faults("4199 (nuvio) S 1"))
        assertEquals(-1L, faults("4199 (nuvio)"))
    }

    @Test fun `bytes left from a longer earlier read are not used`() {
        val buffer = ByteArray(1024)
        val long = "4199 (a longer name) S 300 300 0 0 -1 4194304 70001 0 99999 0 8364 1716".toByteArray()
        val short = "7 (x y) S 1 1 0 0 -1 4 7 0 52".toByteArray()
        long.copyInto(buffer)
        assertEquals(99999L, MemoryWork.majorFaults(buffer, long.size))
        short.copyInto(buffer)
        assertEquals(-1L, MemoryWork.majorFaults(buffer, short.size))
        assertEquals(-1L, MemoryWork.majorFaults(buffer, -1))
    }

    @Test fun `what moved between two readings`() {
        val before = MemoryWork(100 * mb, 2, 300, 1_000, 200)
        val now = MemoryWork(340 * mb, 4, 5_300, 6_000, 4_200)
        assertEquals(
            "240 MB allocated, 2 blocking collections 5000 ms, 5000 pages read back (screen thread 4000)",
            MemoryWork.describe(before, now)
        )
    }

    @Test fun `a part the box does not report is left out`() {
        val before = MemoryWork(-1, -1, -1, 10, -1)
        assertEquals("5 pages read back", MemoryWork.describe(before, MemoryWork(-1, -1, -1, 15, -1)))
        assertNull(MemoryWork.describe(before, MemoryWork(-1, -1, -1, -1, -1)))
        assertNull(MemoryWork.describe(null, before))
    }

    @Test fun `the peak keeps the highest heap and what ran then, once`() {
        val peak = HeapPeak()
        assertNull(peak.take())
        peak.note(183, 1_000L, 0)
        peak.note(373, 2_000L, ReportBusy.SUBTITLE_SYNC)
        peak.note(200, 3_000L, ReportBusy.SYNC)
        val line = peak.take().orEmpty()
        assertTrue(line, line.startsWith("Java heap peak: 373 MB at "))
        assertTrue(line, line.endsWith(", during subtitle sync"))
        assertNull(peak.take())
    }

    @Test fun `early snapshots count from the screen, not from a process started in the background`() {
        assertTrue(ArcHeartbeat.beforeFirstSnapshot(startedUpMs = 775_000L, nowUpMs = 780_000L))
        assertFalse(ArcHeartbeat.beforeFirstSnapshot(startedUpMs = 775_000L, nowUpMs = 790_000L))
    }
}
