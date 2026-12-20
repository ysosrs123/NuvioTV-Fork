package com.nuvio.tv.data.repository

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArcDeadProcessLogTest {

    private val crash = listOf(
        "12-14 02:00:01.000 I/HomeViewModel( 2718): Home catalog loaded",
        "12-14 02:00:02.000 F/libc    ( 2718): Fatal signal 6 (SIGABRT), code -1 (SI_QUEUE) in tid 2790 (mpv/demux), pid 2718 (m.nuvio.tv.test)",
        "12-14 02:00:02.100 F/DEBUG   ( 2801): Abort message: 'FORTIFY: pthread_mutex_lock called on a destroyed mutex'",
        "12-14 02:00:02.200 F/DEBUG   ( 2801): backtrace:",
        "12-14 02:00:02.210 F/DEBUG   ( 2801):       #00 pc 0004a2b8  /apex/com.android.runtime/lib/bionic/libc.so (abort+168)",
        "12-14 02:00:02.220 F/DEBUG   ( 2801):       #01 pc 00123abc  /data/app/com.nuvio.tv.test/lib/arm/libmpv.so"
    )

    @Test
    fun `crash lines come first, then the run's last lines, each once`() {
        val earlier = (1..50).map { "12-14 01:59:%02d.000 D/Noise( 2718): line $it".format(it % 60) }
        val picked = ArcDeadProcessLog.pick(earlier + crash)

        assertEquals(crash.drop(1), picked.take(5))
        assertTrue(picked.contains(crash[0]))
        assertEquals(picked.size, picked.distinct().size)
        assertEquals(ArcDeadProcessLog.TAIL_LINES, picked.size)
    }

    @Test
    fun `the kept lines stay under the size cap with the crash lines kept`() {
        val noise = (1..40).map { "x".repeat(300) }
        val picked = ArcDeadProcessLog.pick(crash + noise, maxBytes = 1_000)

        assertTrue(picked.sumOf { it.length + 1 } <= 1_000)
        assertTrue(picked.any { it.contains("Fatal signal") })
        assertTrue(picked.any { it.contains("#01 pc") })
    }

    @Test
    fun `a log with nothing in it keeps nothing`() {
        assertEquals(emptyList<String>(), ArcDeadProcessLog.pick(emptyList()))
    }

    @Test
    fun `lines are found by exit time and process id, and old files are pruned`() {
        val dir = Files.createTempDirectory("dead-log").toFile()
        try {
            (1..6).forEach { File(dir, ArcDeadProcessLog.fileName(1_000L + it, 100 + it)).writeText("line $it") }
            ArcDeadProcessLog.prune(dir, keep = 4)

            assertEquals(4, dir.listFiles()!!.size)
            assertNull(ArcDeadProcessLog.linesFor(dir, 1_001L, 101))
            assertEquals(listOf("line 6"), ArcDeadProcessLog.linesFor(dir, 1_006L, 106))
        } finally {
            dir.deleteRecursively()
        }
    }
}
