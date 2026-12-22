package com.nuvio.tv.data.repository

import com.nuvio.tv.core.util.IntroRun
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportGraphicsFactsTest {
    @After fun clear() = IntroRun.clearForTest()

    @Test fun gpuLineNamesRendererAndVendor() {
        assertEquals("GPU: Mali-G52, ARM", ExitFacts.gpuLine("Mali-G52", "ARM"))
        assertEquals("GPU: Adreno (TM) 610", ExitFacts.gpuLine("Adreno (TM) 610", null))
        assertEquals("GPU: Mali-450 MP", ExitFacts.gpuLine("Mali-450 MP", "mali"))
        assertEquals("GPU: unknown (not read yet)", ExitFacts.gpuLine(null, "ARM"))
        assertEquals(80, ExitFacts.gpuLine("Mali-G52 ".repeat(20), null).removePrefix("GPU: ").length)
    }

    @Test fun gpuLineSitsUnderTheAndroidBuild() {
        val exit = UnexpectedExit(UnexpectedExitKind.NativeCrash, 0, 100, 6, null, 10_000L)
        val lines = ExitFacts.lines(exit, "abc", "fp", "2026-01-01", emptyMap(), gpu = ExitFacts.gpuLine("Mali-G52", "ARM"))
        assertEquals("GPU: Mali-G52, ARM", lines[lines.indexOfFirst { it.startsWith("Android build:") } + 1])
        assertTrue(ExitFacts.lines(exit, "abc", "fp", null, emptyMap()).none { it.startsWith("GPU:") })
    }

    @Test fun introLineFollowsTheEntrance() {
        assertNull(ArcHeartbeat.introLine(IntroRun.state))
        IntroRun.still("mali_utgard")
        assertEquals("Intro: still mark (mali_utgard), on screen", ArcHeartbeat.introLine(IntroRun.state))
        IntroRun.ended()
        assertEquals("Intro: still mark (mali_utgard), ended", ArcHeartbeat.introLine(IntroRun.state))
        IntroRun.surface()
        assertEquals("Intro: surface made, no frame drawn yet, on screen", ArcHeartbeat.introLine(IntroRun.state))
        IntroRun.playing()
        assertEquals("Intro: surface playing, on screen", ArcHeartbeat.introLine(IntroRun.state))
        IntroRun.stopped("draw failed", afterStart = true)
        assertEquals("Intro: surface stopped (draw failed after start), still mark, on screen", ArcHeartbeat.introLine(IntroRun.state))
        IntroRun.ended()
        assertEquals("Intro: surface stopped (draw failed after start), still mark, ended", ArcHeartbeat.introLine(IntroRun.state))
    }

    @Test fun introReasonIsCleanedAndCut() {
        IntroRun.stopped("failed at https://example.com/a/b?token=1 " + "y".repeat(100), afterStart = false)
        val line = ArcHeartbeat.introLine(IntroRun.state)!!
        assertFalse(line.contains("example.com/a"))
        assertTrue(line.length < 140)
    }

    @Test fun memoryReadsWaitForTheEntranceToLeave() {
        assertTrue(ArcHeartbeat.introOffScreen(null))
        assertFalse(ArcHeartbeat.introOffScreen(IntroRun.State(IntroRun.Stage.Playing)))
        assertFalse(ArcHeartbeat.introOffScreen(IntroRun.State(IntroRun.Stage.Still, "small_device")))
        assertTrue(ArcHeartbeat.introOffScreen(IntroRun.State(IntroRun.Stage.Playing, ended = true)))
    }

    @Test fun introPatchReplacesOnlyStepsAndIntro() {
        val snapshot = listOf(
            "time=1000", "pid=42", "Java heap: 50 of 384 MB", "Start steps: app_create 400 ms",
            "Intro: surface made, no frame drawn yet, on screen", "Screen: on"
        )
        val patched = ArcHeartbeat.withIntro(
            snapshot, "Intro: surface playing, on screen", "Start steps: app_create 400 ms, intro_started 9000 ms"
        )
        assertEquals(
            listOf(
                "time=1000", "pid=42", "Java heap: 50 of 384 MB", "Start steps: app_create 400 ms, intro_started 9000 ms",
                "Intro: surface playing, on screen", "Screen: on"
            ),
            patched
        )
        assertEquals(listOf("time=1", "Intro: surface playing, on screen"), ArcHeartbeat.withIntro(listOf("time=1"), "Intro: surface playing, on screen", null))
    }

    @Test fun graphicsComesFromTheMemoryDetailLine() {
        val detail = MemoryDetail.format({ key -> if (key == "summary.graphics") "98304" else "1024" }, 900L, null, null)
        assertEquals(96L, ArcHeartbeat.graphicsMb(detail))
        assertNull(ArcHeartbeat.graphicsMb(MemoryDetail.format({ null }, null, null, null)))
        assertNull(ArcHeartbeat.graphicsTrendLine(listOf(96L)))
        assertEquals("Graphics trend: 14, 52, 96 MB", ArcHeartbeat.graphicsTrendLine(listOf(14L, 52L, 96L)))
    }

    @Test fun snapshotsWithoutTheNewLinesStillRead() {
        val dir = Files.createTempDirectory("hb-old").toFile()
        val old = File(dir, "c.txt").apply {
            writeText("time=200000\npid=7\nWritten: 10:00:00\nJava heap: 50 of 384 MB\nStart steps: app_create 420 ms")
        }
        val lines = ArcHeartbeat.linesFor(listOf(old), exitMs = 230_000L, exitPid = 7)!!
        assertEquals(listOf(ArcHeartbeat.HEADER, "Written: 10:00:00", "Java heap: 50 of 384 MB", "Start steps: app_create 420 ms"), lines)
        val early = File(dir, "e.txt").apply {
            writeText(
                "time=300000\npid=8\nNative heap: 41 MB\nMemory detail: graphics 96 MB, native 40 MB\n" +
                    "Start steps: intro_surface 5000 ms\nIntro: surface made, no frame drawn yet, on screen"
            )
        }
        assertEquals(
            "Intro: surface made, no frame drawn yet, on screen",
            ArcHeartbeat.linesFor(listOf(early), exitMs = 301_000L, exitPid = 8)!!.last()
        )
    }
}
