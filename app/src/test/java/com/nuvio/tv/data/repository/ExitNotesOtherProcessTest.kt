package com.nuvio.tv.data.repository

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExitNotesOtherProcessTest {
    private val dir = Files.createTempDirectory("exit-notes").toFile()

    private fun heartbeat(name: String, at: Long, pid: Int?, heap: String) = File(dir, name).apply {
        writeText(listOfNotNull("time=$at", pid?.let { "${RunFiles.PID_PREFIX}$it" }, "Java heap: $heap").joinToString("\n"))
    }

    @Test fun aFreezeRightAfterStartDoesNotGetTheLastMinuteOfTheRunBefore() {
        val earlierRun = heartbeat("previous.txt", 1_000_000L, pid = 31993, heap = "120 of 512 MB")
        assertNull(ArcHeartbeat.linesFor(listOf(earlierRun), exitMs = 1_061_000L, exitPid = 31142))
    }

    @Test fun theSameProcessOrAnUnknownOneStillMatchesByTime() {
        val run = heartbeat("current.txt", 1_000_000L, pid = 31142, heap = "21 of 512 MB")
        assertEquals("Java heap: 21 of 512 MB", ArcHeartbeat.linesFor(listOf(run), exitMs = 1_061_000L, exitPid = 31142)!![1])
        val noPid = heartbeat("old.txt", 1_000_000L, pid = null, heap = "30 of 512 MB")
        assertEquals("Java heap: 30 of 512 MB", ArcHeartbeat.linesFor(listOf(noPid), exitMs = 1_061_000L, exitPid = 31142)!![1])
        val earlierRun = heartbeat("previous2.txt", 1_000_000L, pid = 31993, heap = "120 of 512 MB")
        assertEquals("Java heap: 120 of 512 MB", ArcHeartbeat.linesFor(listOf(earlierRun), exitMs = 1_061_000L, exitPid = 0)!![1])
    }

    @Test fun aCrashFollowedByARestartStillGetsTheNoteOfTheRunThatCrashed() {
        val restarted = heartbeat("restart-current.txt", 1_040_000L, pid = 4002, heap = "30 of 512 MB")
        val crashed = heartbeat("restart-previous.txt", 1_000_000L, pid = 4001, heap = "300 of 512 MB")
        val lines = ArcHeartbeat.linesFor(listOf(restarted, crashed), exitMs = 1_020_000L, exitPid = 4001)!!
        assertEquals("Java heap: 300 of 512 MB", lines[1])
    }

    @Test fun stallsOfAnotherProcessAreLeftOut() {
        val stall = ArcMainWatchdog.Stall(100_000L, 4_000L, listOf("at a.b.c(SourceFile:1)"), emptyList())
        val earlierRun = File(dir, "stalls-previous.txt").apply { writeText(ArcMainWatchdog.format(listOf(stall), pid = 31993)) }
        assertNull(ArcMainWatchdog.linesFor(listOf(earlierRun), exitMs = 110_000L, exitPid = 31142))
        assertTrue(ArcMainWatchdog.linesFor(listOf(earlierRun), exitMs = 110_000L, exitPid = 0)!!.isNotEmpty())
    }

    @Test fun otherProcessNeedsBothIds() {
        assertTrue(RunFiles.otherProcess(1, 2))
        assertFalse(RunFiles.otherProcess(2, 2))
        assertFalse(RunFiles.otherProcess(null, 2))
        assertFalse(RunFiles.otherProcess(1, 0))
    }
}
