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
    fun `the crash handler's lines are found although it is another process`() {
        val header = "12-14 02:00:02.050 F/DEBUG   ( 2801): pid: 2718, tid: 2790, name: mpv/demux  >>> com.nuvio.tv.test <<<"
        val mine = listOf(crash[1], header) + crash.drop(2)
        val other = listOf(
            "12-14 01:00:02.000 F/libc    ( 1500): Fatal signal 11 (SIGSEGV) in tid 1510 (RenderThread), pid 1500 (m.nuvio.tv.test)",
            "12-14 01:00:02.050 F/DEBUG   ( 1600): pid: 1500, tid: 1510, name: RenderThread  >>> com.nuvio.tv.test <<<",
            "12-14 01:00:02.200 F/DEBUG   ( 1600):       #00 pc 00000001  /system/lib/libhwui.so"
        )

        assertEquals(mine, ArcDeadProcessLog.crashOf(other + mine, 2718))
        assertEquals(other, ArcDeadProcessLog.crashOf(other + mine, 1500))
        assertEquals(emptyList<String>(), ArcDeadProcessLog.crashOf(other + mine, 271))
    }

    @Test
    fun `a warning written over and over leaves room for what came before it`() {
        val before = "12-14 01:59:58.000 I/${ArcBreadcrumbs.LOG_TAG}( 2718): settings playback"
        val repeated = (1..60).map { "12-14 02:00:00.%03d I/System.out( 2718): FocusRequester is not initialized".format(it) }
        val picked = ArcDeadProcessLog.pick(listOf(before) + repeated + crash)

        assertTrue(before in picked)
        assertEquals(1, picked.count { "FocusRequester" in it })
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
