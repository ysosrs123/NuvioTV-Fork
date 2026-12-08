package com.nuvio.tv.data.repository

import com.nuvio.tv.core.backup.BackupKind
import com.nuvio.tv.core.backup.BackupLog
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportCaptureFiveTest {
    private class Proto {
        val out = ByteArrayOutputStream()
        private fun raw(value: Long) {
            var left = value
            while (left and 0x7fL.inv() != 0L) {
                out.write(((left and 0x7f) or 0x80).toInt())
                left = left ushr 7
            }
            out.write(left.toInt())
        }

        fun number(field: Int, value: Long) = apply { raw((field shl 3).toLong()); raw(value) }
        fun bytes(field: Int, value: ByteArray) = apply { raw(((field shl 3) or 2).toLong()); raw(value.size.toLong()); out.write(value) }
        fun text(field: Int, value: String) = bytes(field, value.toByteArray())
        fun message(field: Int, value: Proto) = bytes(field, value.out.toByteArray())
    }

    private fun log(time: String, priority: Long, tag: String, message: String) =
        Proto().text(1, time).number(2, 500).number(3, 77).number(4, priority).text(5, tag).text(6, message)

    private fun tombstone(logLines: Int = 3): Proto {
        val thread = Proto().number(1, 77).text(2, "ExoPlayer:Playb")
            .text(7, "Unwind stopped early")
            .message(4, Proto().number(1, 0x10).text(4, "mlp_filter").number(5, 8)
                .text(6, "/data/app/~~a==/com.nuvio.tv.test-b==/lib/arm/libffmpegJNI.so").text(8, "ffbuild1"))
            .message(4, Proto().number(1, 0x20).text(4, "abort").number(5, 4)
                .text(6, "/apex/com.android.runtime/lib/bionic/libc.so").text(8, "libcbuild"))
        val main = Proto().text(1, "main").apply {
            for (i in 1..logLines) message(2, log("2026-12-01 10:22:${(i % 60).toString().padStart(2, '0')}.123", 4, "ArcPlayer", "line $i\nnext"))
        }
        return Proto()
            .number(6, 77)
            .message(10, Proto().number(1, 11).text(2, "SIGSEGV").number(3, 1).text(4, "SEGV_MAPERR").number(8, 1).number(9, 0xdead10))
            .message(15, Proto().text(1, "null pointer dereference"))
            .message(16, Proto().number(1, 77).message(2, thread))
            .message(18, main)
    }

    @Test
    fun aNativeCrashKeepsTheFaultAddressCauseNotesBuildIdsAndLog() {
        val lines = TombstoneRecord.lines(ByteArrayInputStream(tombstone().out.toByteArray()))
        assertEquals("Signal 11 (SIGSEGV), code 1 (SEGV_MAPERR)", lines[0])
        assertEquals("Fault address: 0xdead10", lines[1])
        assertEquals("Cause: null pointer dereference", lines[2])
        assertEquals("Thread: ExoPlayer:Playb", lines[3])
        assertEquals("Note: Unwind stopped early", lines[4])
        assertTrue(lines[5].endsWith("libffmpegJNI.so (mlp_filter+8)"))
        assertTrue(lines[6].endsWith("libc.so (abort+4)"))
        assertEquals("Build id: libffmpegJNI.so ffbuild1", lines[7])
        assertFalse(lines.any { "libcbuild" in it })
        assertEquals("--- Process log before the crash ---", lines[8])
        assertEquals("10:22:01.123 I/ArcPlayer: line 1 next", lines[9])
        assertEquals(12, lines.size)
    }

    @Test
    fun onlyTheLastLogLinesAreKept() {
        val lines = TombstoneRecord.lines(ByteArrayInputStream(tombstone(logLines = 120).out.toByteArray()))
        val log = lines.dropWhile { it != "--- Process log before the crash ---" }.drop(1)
        assertEquals(40, log.size)
        assertTrue(log.last().contains("line 120"))
        assertTrue(log.first().contains("line 81"))
    }

    @Test
    fun aNativeCrashPutsAndroidsRecordBeforeTheSnapshot() {
        val facts = listOf("--- Arc facts ---")
        val heartbeat = listOf(ArcHeartbeat.HEADER, "Java heap: 1 of 2 MB")
        val android = listOf("Signal 11 (SIGSEGV), code 1 (SEGV_MAPERR)")
        assertEquals(facts + android + heartbeat, ExitRules.traceLines(emptyList(), facts, heartbeat, android, nativeCrash = true))
        assertEquals(facts + heartbeat + android, ExitRules.traceLines(emptyList(), facts, heartbeat, android))
    }

    @Test
    fun theSubreasonIsReadFromAndroidsText() {
        val text = "ApplicationExitInfo(timestamp=1 pid=500 realUid=10 packageUid=10 definingUid=10 user=0 " +
            "process=com.nuvio.tv reason=3 (LOW_MEMORY) subreason=12 (USER REQUESTED) status=0 importance=100"
        assertEquals("Android exit subreason: 12 (USER REQUESTED)", ExitFacts.subreasonLine(text))
        assertEquals("Android exit subreason: 0", ExitFacts.subreasonLine("reason=6 subreason=0 status=0"))
        assertNull(ExitFacts.subreasonLine("reason=6 status=0"))
        assertNull(ExitFacts.subreasonLine(null))
    }

    @Test
    fun theNativeHeapTrendKeepsTenValuesAndTheMoves() {
        val trend = NativeHeapTrend()
        trend.add(100)
        assertNull(trend.line())
        for (mb in 101L..112L) trend.add(mb)
        trend.moved(front = true, mb = 90)
        trend.moved(front = false, mb = 140)
        assertEquals(
            "Native heap trend: 103, 104, 105, 106, 107, 108, 109, 110, 111, 112 MB; at last to-front 90 MB; at last to-back 140 MB",
            trend.line()
        )
    }

    @Test
    fun theScreenLineSaysOnFrontAndLastKey() {
        assertEquals("Screen: on, Arc in front yes, last key 12 s ago", ArcHeartbeat.screenLine(true, true, 12_400L))
        assertEquals("Screen: off, Arc in front no, no key this run", ArcHeartbeat.screenLine(false, false, null))
        assertEquals("Screen: unknown, Arc in front no, last key 0 s ago", ArcHeartbeat.screenLine(null, false, 10L))
    }

    @Test
    fun aMissingSnapshotSaysWhy() {
        val dir = Files.createTempDirectory("hb").toFile()
        try {
            val later = File(dir, "a.txt").apply { writeText("time=900000\npid=2\nJava heap: 1 of 2 MB") }
            assertEquals("Last-minute snapshot: none (rotated out)", ArcHeartbeat.missingLine(listOf(later), exitMs = 100_000L))
            val earlier = File(dir, "b.txt").apply { writeText("time=10000\npid=1") }
            assertEquals("Last-minute snapshot: none (not written)", ArcHeartbeat.missingLine(listOf(later, earlier), exitMs = 500_000L))
            assertEquals("Last-minute snapshot: none (not written)", ArcHeartbeat.missingLine(listOf(File(dir, "none.txt")), 1L))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun backupStepsAreLoggedWithoutNames() {
        assertEquals(
            "list: 3 backups (manual 2, safety 1), unreadable 1, storage permission missing",
            BackupLog.listed(listOf(BackupKind.MANUAL, BackupKind.SAFETY, BackupKind.MANUAL), 1, true)
        )
        assertEquals("list: 0 backups (manual 0, safety 0), unreadable 0", BackupLog.listed(emptyList(), 0, false))
        assertEquals("restore: parts SECRETS,SETTINGS, sections 2, written 5, failed 1", BackupLog.restored(listOf("SETTINGS", "SECRETS"), 2, 5, 1))
        assertEquals("phone upload refused, not an Arc backup (12 chars)", BackupLog.received(false, 12))
    }
}
