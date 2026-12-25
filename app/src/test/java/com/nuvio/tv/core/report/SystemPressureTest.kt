package com.nuvio.tv.core.report

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemPressureTest {
    private val newKernel = """
        nr_free_pages 12000
        pgmajfault 5000
        pswpin 300
        pswpout 900
        pgscan_kswapd 70000
        pgscan_direct 120
        pgscan_direct_throttle 7
        allocstall_normal 3
        allocstall_movable 2
    """.trimIndent()

    private val oldKernelZones = """
        pgmajfault 10
        pgscan_kswapd_normal 400
        pgscan_kswapd_movable 100
        pgscan_direct_normal 0
        allocstall 0
    """.trimIndent()

    @Test fun `vmstat counters are read and zone lines are summed`() {
        val out = LongArray(SystemPressure.COUNTERS)
        assertTrue(SystemPressure.parseVmstat(newKernel, out))
        assertArrayEquals(longArrayOf(70000, 120, 300, 900, 5, 5000), out)
        assertTrue(SystemPressure.parseVmstat(oldKernelZones, out))
        assertArrayEquals(longArrayOf(500, 0, -1, -1, 0, 10), out)
    }

    @Test fun `throttle counts are not direct scans and unknown text reads nothing`() {
        val out = LongArray(SystemPressure.COUNTERS)
        SystemPressure.parseVmstat("pgscan_direct_throttle 9", out)
        assertEquals(-1L, out[SystemPressure.DIRECT_SCAN])
        assertFalse(SystemPressure.parseVmstat("nothing here", out))
    }

    @Test fun `deltas skip missing counters and counters that went back`() {
        val before = longArrayOf(100, 0, -1, 50, 0, 1000)
        val after = longArrayOf(160, 4, 10, 40, 1, 1300)
        assertArrayEquals(longArrayOf(60, 4, -1, -1, 1, 300), SystemPressure.deltas(before, after))
    }

    @Test fun `hard reclaim and heavy paging are notable, background scanning is not`() {
        assertTrue(SystemPressure.reclaimNotable(longArrayOf(0, 1, 0, 0, 0, 0)))
        assertTrue(SystemPressure.reclaimNotable(longArrayOf(0, 0, 0, 0, 1, 0)))
        assertTrue(SystemPressure.reclaimNotable(longArrayOf(0, 0, 256, 0, 0, 0)))
        assertTrue(SystemPressure.reclaimNotable(longArrayOf(0, 0, 0, 0, 0, 200)))
        assertFalse(SystemPressure.reclaimNotable(longArrayOf(90000, 0, 10, 50, 0, 20)))
    }

    @Test fun `reclaim text names what was read`() {
        assertEquals(
            "kswapdScan=60 directScan=4 allocStall=1 swapOut=7 majorFaults=300",
            SystemPressure.reclaimText(longArrayOf(60, 4, -1, 7, 1, 300))
        )
        assertEquals("reclaim=unknown", SystemPressure.reclaimText(LongArray(SystemPressure.COUNTERS) { -1L }))
    }

    @Test fun `held up only counts a long gap while the film played on both sides`() {
        assertTrue(SystemPressure.heldUp(7109, playingBefore = true, playingNow = true))
        assertFalse(SystemPressure.heldUp(1200, playingBefore = true, playingNow = true))
        assertFalse(SystemPressure.heldUp(30_000, playingBefore = false, playingNow = true))
        assertFalse(SystemPressure.heldUp(30_000, playingBefore = true, playingNow = false))
    }

    @Test fun `average collection length between two samples`() {
        assertEquals(1364L, SystemPressure.averageGcMs(151, 152, 66352, 67716))
        assertEquals(300L, SystemPressure.averageGcMs(10, 12, 1000, 1600))
        assertEquals(-1L, SystemPressure.averageGcMs(152, 152, 67716, 67716))
        assertEquals(-1L, SystemPressure.averageGcMs(RECORDER_UNKNOWN, 3, 0, 10))
    }

    @Test fun `pressure files give their ten second averages`() {
        val memory = "some avg10=1.20 avg60=0.50 avg300=0.10 total=123\nfull avg10=0.30 avg60=0.10 avg300=0.00 total=45"
        assertEquals("some:1.20/full:0.30", SystemPressure.parsePressure(memory))
        assertEquals("some:20.10", SystemPressure.parsePressure("some avg10=20.10 avg60=3.00 avg300=1.00 total=9"))
        assertNull(SystemPressure.parsePressure(""))
    }

    @Test fun `the held up line keeps what was measured and leaves out the rest`() {
        assertEquals(
            "gapMs=7109 cpu=44.6% gcMs=1364 gcBlockingMs=0 directScan=4 psiMem=some:1.20/full:0.30",
            SystemPressure.heldUpLine(7109, 446, 1364, 0, "directScan=4", "some:1.20/full:0.30", null)
        )
        assertEquals(
            "gapMs=2000 reclaim=unknown",
            SystemPressure.heldUpLine(2000, RECORDER_UNKNOWN, RECORDER_UNKNOWN, RECORDER_UNKNOWN, "reclaim=unknown", null, null)
        )
    }

    @Test fun `a pause between two ticks is not a hold-up`() {
        val ticks = ScreenTickGap()
        assertEquals(0L, ticks.note(1_000L, playing = true))
        ticks.forget()
        assertEquals(0L, ticks.note(121_600L, playing = true))
        assertEquals(0L, ticks.note(122_100L, playing = true))
        assertEquals(8_000L, ticks.note(130_100L, playing = true))
    }

    @Test fun `ticks that arrive while the film is paused do not start a hold-up`() {
        val ticks = ScreenTickGap()
        ticks.note(1_000L, playing = true)
        ticks.forget()
        assertEquals(0L, ticks.note(1_200L, playing = false))
        assertEquals(0L, ticks.note(61_200L, playing = true))
        assertEquals(5_000L, ticks.note(66_200L, playing = true))
    }
}
