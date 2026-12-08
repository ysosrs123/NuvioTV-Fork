package com.nuvio.tv.core.usenet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsenetEngineMemoryTest {

    private fun status(
        name: String = "libnuvio_usenet",
        state: String = "S (sleeping)",
        ppid: Int = 1234,
        rss: String? = "   61440 kB",
    ) = buildString {
        append("Name:\t$name\n")
        append("Umask:\t0077\n")
        append("State:\t$state\n")
        append("Tgid:\t4321\n")
        append("Pid:\t4321\n")
        append("PPid:\t$ppid\n")
        append("VmPeak:\t  812345 kB\n")
        append("VmSize:\t  800000 kB\n")
        append("VmHWM:\t   70000 kB\n")
        if (rss != null) append("VmRSS:\t$rss\n")
        append("RssAnon:\t   50000 kB\n")
        append("VmSwap:\t       0 kB\n")
        append("Threads:\t12\n")
    }

    @Test
    fun `VmRSS is read in kB`() {
        assertEquals(61_440L, UsenetEngineMemory.parseVmRssKb(status()))
        assertEquals(0L, UsenetEngineMemory.parseVmRssKb(status(rss = "0 kB")))
        assertEquals(98_304L, UsenetEngineMemory.parseVmRssKb("VmRSS: 98304 kB"))
        assertEquals(98_304L, UsenetEngineMemory.parseVmRssKb("VmRSS:\t98304"))
    }

    @Test
    fun `a missing or unreadable VmRSS gives nothing`() {
        assertNull(UsenetEngineMemory.parseVmRssKb(status(rss = null)))
        assertNull(UsenetEngineMemory.parseVmRssKb(""))
        assertNull(UsenetEngineMemory.parseVmRssKb("garbage\n\u0000\u0001"))
        assertNull(UsenetEngineMemory.parseVmRssKb(status(rss = "")))
        assertNull(UsenetEngineMemory.parseVmRssKb(status(rss = "lots kB")))
        assertNull(UsenetEngineMemory.parseVmRssKb(status(rss = "-5 kB")))
        assertNull(UsenetEngineMemory.parseVmRssKb(status(rss = "60 MB")))
        assertNull(UsenetEngineMemory.parseVmRssKb("XVmRSS:\t61440 kB"))
    }

    @Test
    fun `only a live engine started by this app is the engine`() {
        assertTrue(UsenetEngineMemory.isEngineChild(status(), parentPid = 1234))
        assertFalse(UsenetEngineMemory.isEngineChild(status(), parentPid = 999))
        assertFalse(UsenetEngineMemory.isEngineChild(status(name = "com.nuvio.tv.test"), parentPid = 1234))
        assertFalse(UsenetEngineMemory.isEngineChild(status(name = "libtorrserver"), parentPid = 1234))
        assertFalse(UsenetEngineMemory.isEngineChild(status(state = "Z (zombie)"), parentPid = 1234))
        assertTrue(UsenetEngineMemory.isEngineChild(status(state = "R (running)"), parentPid = 1234))
        assertFalse(UsenetEngineMemory.isEngineChild("", parentPid = 1234))
    }

    @Test
    fun `the engine's limit per profile`() {
        assertEquals(96, engineMemoryMiB("low-memory"))
        assertEquals(144, engineMemoryMiB("balanced"))
        assertEquals(224, engineMemoryMiB("throughput"))
    }

    @Test
    fun `what is left of each profile's limit counts outside the budget`() {
        for (profile in listOf("low-memory", "balanced", "throughput")) {
            val limit = engineMemoryMiB(profile)
            assertEquals(profile, limit - 40, UsenetEngineMemory.outsideBudgetMb(true, limit, residentKb = 40L * 1024L))
            assertEquals(profile, limit, UsenetEngineMemory.outsideBudgetMb(true, limit, residentKb = 0L))
            assertEquals(profile, 0, UsenetEngineMemory.outsideBudgetMb(true, limit, residentKb = limit * 1024L))
        }
        assertEquals(36, UsenetEngineMemory.outsideBudgetMb(true, 96, residentKb = 61_440L))
        // Part of a MB held is not taken off: the figure leans to more room for the engine.
        assertEquals(36, UsenetEngineMemory.outsideBudgetMb(true, 96, residentKb = 61_440L + 1_023L))
    }

    @Test
    fun `unknown memory now counts the whole limit`() {
        assertEquals(96, UsenetEngineMemory.outsideBudgetMb(true, 96, residentKb = null))
        assertEquals(144, UsenetEngineMemory.outsideBudgetMb(true, 144, residentKb = null))
        assertEquals(224, UsenetEngineMemory.outsideBudgetMb(true, 224, residentKb = null))
        assertEquals(224, UsenetEngineMemory.outsideBudgetMb(true, 224, residentKb = -1L))
    }

    @Test
    fun `never negative, even past the limit`() {
        assertEquals(0, UsenetEngineMemory.outsideBudgetMb(true, 96, residentKb = 300L * 1024L))
        assertEquals(0, UsenetEngineMemory.outsideBudgetMb(true, 0, residentKb = null))
        assertEquals(0, UsenetEngineMemory.outsideBudgetMb(true, -10, residentKb = 0L))
    }

    @Test
    fun `the log line tells a measured figure from the fallback and shows a zero`() {
        assertEquals("usenet=limit96 rss42 keep54", UsenetEngineMemory.Kept(96, 42L * 1024L).describe())
        assertEquals("usenet=limit96 rss? keep96", UsenetEngineMemory.Kept(96, null).describe())
        assertEquals("usenet=limit96 rss0 keep96", UsenetEngineMemory.Kept(96, 0L).describe())
        assertEquals("usenet=limit96 rss120 keep0", UsenetEngineMemory.Kept(96, 120L * 1024L).describe())
        assertEquals(54, UsenetEngineMemory.Kept(96, 42L * 1024L).mb)
    }

    @Test
    fun `nothing for any other stream`() {
        for (resident in listOf(null, 0L, 40L * 1024L, 300L * 1024L)) {
            for (limit in listOf(96, 144, 224)) {
                assertEquals(0, UsenetEngineMemory.outsideBudgetMb(false, limit, resident))
            }
        }
    }
}
