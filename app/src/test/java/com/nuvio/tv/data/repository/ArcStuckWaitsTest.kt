package com.nuvio.tv.data.repository

import com.nuvio.tv.data.repository.ArcStuckWaits.Sample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArcStuckWaitsTest {
    private fun frame(cls: String, method: String = "run", line: Int = 10) =
        StackTraceElement(cls, method, cls.substringAfterLast('.') + ".kt", line)

    private fun sample(name: String, state: Thread.State, vararg classes: String) =
        Sample(name, state, classes.map { frame(it) })

    @Test fun onlyBusyThreadsInWatchedCodeAreChosenBlockedFirstThenNearestTheTop() {
        val samples = listOf(
            sample("idle-worker", Thread.State.TIMED_WAITING, "jdk.internal.misc.Unsafe", "kotlinx.coroutines.scheduling.CoroutineScheduler"),
            sample("render", Thread.State.RUNNABLE, "android.view.ThreadedRenderer", "android.os.Looper"),
            sample("deep", Thread.State.RUNNABLE, "java.net.SocketInputStream", "okio.Okio", "okhttp3.internal.http.RealCall"),
            sample("arc", Thread.State.RUNNABLE, "com.nuvio.tv.core.Thing"),
            sample("store", Thread.State.BLOCKED, "java.lang.Object", "androidx.datastore.core.SingleProcessDataStore"),
            sample("main", Thread.State.BLOCKED, "com.nuvio.tv.Main"),
            sample("arc-main-watchdog", Thread.State.RUNNABLE, "com.nuvio.tv.data.repository.ArcMainWatchdog"),
        )
        val chosen = ArcStuckWaits.chosen(samples, skip = setOf("main", "arc-main-watchdog"))
        assertEquals(listOf("store", "arc", "deep"), chosen.map { it.name })
    }

    @Test fun aFrameBelowTheTopEightDoesNotCount() {
        val deep = Sample("late", Thread.State.RUNNABLE, List(8) { frame("java.lang.Thing$it") } + frame("com.nuvio.tv.Late"))
        assertTrue(ArcStuckWaits.chosen(listOf(deep), emptySet()).isEmpty())
    }

    @Test fun atMostSixThreadsAndEightFramesEach() {
        val samples = (1..9).map { i -> Sample("t$i", Thread.State.RUNNABLE, List(12) { frame("com.nuvio.tv.C$i", line = it) }) }
        val chosen = ArcStuckWaits.chosen(samples, emptySet())
        assertEquals(listOf("t1", "t2", "t3", "t4", "t5", "t6"), chosen.map { it.name })
        val lines = ArcStuckWaits.lines(chosen, maxChars = 100_000)
        assertEquals(6 * 9, lines.size)
        assertEquals("\"t1\" RUNNABLE", lines[0])
        assertEquals("  at com.nuvio.tv.C1.run(C1.kt:0)", lines[1])
    }

    @Test fun theLinesStayInsideTheByteBudget() {
        val samples = (1..6).map { i ->
            Sample("worker-$i", Thread.State.RUNNABLE, List(8) { frame("com.nuvio.tv.some.rather.long.package.name.ClassNumber$i", "method$it") })
        }
        val lines = ArcStuckWaits.lines(samples)
        assertTrue(lines.sumOf { it.length + 1 } <= ArcStuckWaits.MAX_CHARS)
        assertTrue(lines.size in 2 until 6 * 9)
        assertTrue(lines.last().startsWith("  at "))
    }

    @Test fun aLinkInAThreadNameIsLeftOut() {
        assertEquals("OkHttp", ArcStuckWaits.safeName("OkHttp https://example.invalid/path?x=1"))
        assertEquals("OkHttp TaskRunner", ArcStuckWaits.safeName("OkHttp TaskRunner"))
    }

    @Test fun theScreenThreadSaysWhatItWaitsFor() {
        val parked = listOf(
            frame("jdk.internal.misc.Unsafe", "park"),
            frame("java.util.concurrent.locks.LockSupport", "park"),
            frame("kotlinx.coroutines.BlockingCoroutine", "joinBlocking", 98),
            frame("com.nuvio.tv.Caller", "load"),
        )
        assertEquals(
            "screen thread state=WAITING waits in kotlinx.coroutines.BlockingCoroutine.joinBlocking(BlockingCoroutine.kt:98)",
            ArcStuckWaits.mainLine(Thread.State.WAITING, parked)
        )
        assertEquals(
            "screen thread state=BLOCKED waits for a lock in com.nuvio.tv.Store.read(Store.kt:7)",
            ArcStuckWaits.mainLine(Thread.State.BLOCKED, listOf(frame("com.nuvio.tv.Store", "read", 7)))
        )
        assertEquals("screen thread state=RUNNABLE", ArcStuckWaits.mainLine(Thread.State.RUNNABLE, parked))
    }
}
