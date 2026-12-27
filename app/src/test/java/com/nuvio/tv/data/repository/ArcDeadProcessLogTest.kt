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

    private val at = "12-25 22:47:32.127"
    private val art = "$at F/m.nuvio.tv.tes(14999): runtime.cc:661]"
    private val glError = "12-25 22:47:31.680 E/OpenGLRenderer(14999): GL error: GL_INVALID_OPERATION"
    private val glFatal = "12-25 22:47:31.681 F/OpenGLRenderer(14999): " +
        "GL errors! frameworks/base/libs/hwui/pipeline/skia/SkiaOpenGLPipeline.cpp:135"
    private val screens = listOf("home", "settings", "home").mapIndexed { i, name ->
        "12-25 22:47:0$i.000 I/${ArcBreadcrumbs.LOG_TAG}(14999): screen $name"
    }

    private fun dumped(name: String, tid: Int, frames: List<String>): List<String> = listOf(
        "$art \"$name\" prio=10 tid=$tid Runnable",
        "$art   | sysTid=${15000 + tid} nice=-10 cgrp=default sched=0/0 handle=0x7a6f91c0",
    ) + frames.mapIndexed { i, frame -> "$art   native: #%02d pc 00146105  $frame".format(i) }

    private val renderThread = dumped("RenderThread", 50, listOf(
        "/apex/com.android.art/lib/libart.so (art::Runtime::Abort(char const*)+1442)",
        "/system/lib/liblog.so (__android_log_assert+174)",
        "/system/lib/libhwui.so (android::uirenderer::skiapipeline::SkiaOpenGLPipeline::swapBuffers(...)+92)",
    ))
    private val otherThreads = (1..93).flatMap { n ->
        dumped("worker $n", 100 + n, (1..14).map { "/apex/com.android.runtime/lib/bionic/libc.so (wait_${n}_$it+42)" })
    }
    private val libc = "12-25 22:47:33.000 F/libc    (14999): Fatal signal 6 (SIGABRT), code -1 (SI_QUEUE) in tid 15083 (RenderThread)"

    /** The shape of a TCL report: 94 threads in the dump, far more than the cap. */
    private val drawingCrash = screens + glError + glFatal + "$art Runtime aborting..." + "$art DALVIK THREADS (94):" +
        renderThread + otherThreads + libc

    @Test
    fun `the graphics error, the first thread and the last screens survive a dump of 94 threads`() {
        assertTrue(drawingCrash.sumOf { it.length + 1 } > 5 * ArcDeadProcessLog.MAX_BYTES)
        val picked = ArcDeadProcessLog.pick(drawingCrash)

        assertEquals(glError, picked.first())
        assertTrue(picked.containsAll(listOf(glFatal, libc) + renderThread + screens))
        assertTrue(picked.none { "worker" in it || "wait_" in it })
        assertTrue(picked.sumOf { it.length + 1 } <= ArcDeadProcessLog.MAX_BYTES)
    }

    @Test
    fun `the thread Android names at the end of the dump is kept with its error`() {
        val main = dumped("main", 1, listOf("/system/lib/libutils.so (android::Looper::pollInner(int)+128)"))
        val end = listOf("$art Aborting thread:") + renderThread + "$art Pending exception java.lang.IllegalStateException: gone"
        val picked = ArcDeadProcessLog.pick(listOf("$art DALVIK THREADS (94):") + main + otherThreads + end + libc)

        assertTrue(picked.containsAll(main + end + libc))
        assertTrue(picked.none { "worker" in it || "wait_" in it })
    }

    @Test
    fun `the graphics error is kept under a small cap, each kind once`() {
        val repeated = (1..400).map { "12-25 22:47:31.%03d E/OpenGLRenderer(14999): GL error: Out of memory!".format(it) }
        val picked = ArcDeadProcessLog.pick(repeated + drawingCrash, maxBytes = 1_000)

        assertEquals(listOf("Out of memory!", "GL_INVALID_OPERATION"), picked.take(2).map { it.substringAfter("GL error: ") })
        assertTrue(picked.sumOf { it.length + 1 } <= 1_000)
    }

    @Test
    fun `a log without a thread dump is left as it is`() {
        assertEquals(crash, ArcDeadProcessLog.firstDumpedThread(crash))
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
