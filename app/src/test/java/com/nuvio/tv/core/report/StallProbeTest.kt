package com.nuvio.tv.core.report

import com.nuvio.tv.data.repository.ReportText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StallProbeTest {

    private class Thread {
        val queued = ArrayList<Runnable>()
        fun ask(answer: Runnable): Boolean { queued.add(answer); return true }
        fun answerAll() { queued.toList().forEach { it.run() }; queued.clear() }
    }

    /** Ticks every 250 ms like the watch's own timer; the thread stops answering at [stallFrom] for [stallFor]. */
    private fun caught(stallFrom: Long, stallFor: Long): Boolean {
        val probe = StallProbe()
        val queued = ArrayList<Pair<Long, Runnable>>()
        var found = false
        var now = 0L
        while (now < stallFrom + stallFor + 1_000L) {
            val answerAt = { asked: Long -> if (asked in stallFrom until stallFrom + stallFor) stallFrom + stallFor else asked }
            queued.removeAll { (at, answer) -> if (at <= now) { answer.run(); true } else false }
            if (probe.tick(now, -1L) { queued.add(answerAt(now) to it); true } != null) found = true
            now += 250L
        }
        return found
    }

    @Test
    fun stallsFromThreeQuartersOfASecond_areAlwaysCaught() {
        for (offset in 0L until 250L step 10L) {
            assertTrue("offset $offset", caught(stallFrom = 5_000L + offset, stallFor = 760L))
            assertTrue("offset $offset", caught(stallFrom = 5_000L + offset, stallFor = 889L))
        }
    }

    @Test
    fun stallsUnderHalfASecond_areNeverCaught() {
        for (offset in 0L until 250L step 10L) {
            assertFalse("offset $offset", caught(stallFrom = 5_000L + offset, stallFor = 480L))
        }
    }

    @Test
    fun answeringThread_isNeverReported() {
        val probe = StallProbe()
        val thread = Thread()
        for (t in 0L..10_000L step 250L) {
            assertNull(probe.tick(1_000L + t, -1L, thread::ask))
            thread.answerAll()
        }
    }

    @Test
    fun silentThread_isReportedOnce_withTheCollectionTimeInBetween() {
        val probe = StallProbe()
        val thread = Thread()
        assertNull(probe.tick(1_000L, 300L, thread::ask))
        assertNull(probe.tick(1_250L, 300L, thread::ask))
        assertEquals(StallProbe.Stall(500L, 420L), probe.tick(1_500L, 720L, thread::ask))
        assertNull(probe.tick(1_750L, 720L, thread::ask))
        assertNull(probe.tick(9_000L, 720L, thread::ask))
        assertEquals(1, thread.queued.size)
    }

    @Test
    fun unknownCollectionTime_isWrittenAsMinusOne() {
        val probe = StallProbe()
        val thread = Thread()
        probe.tick(1_000L, -1L, thread::ask)
        assertEquals(StallProbe.Stall(600L, -1L), probe.tick(1_600L, -1L, thread::ask))
    }

    @Test
    fun secondStall_waitsForTheGap_andTheCountStops() {
        val probe = StallProbe(stallMs = 500L, gapMs = 20_000L, maxPerWindow = 2)
        val thread = Thread()
        var now = 1_000L
        fun stall(): StallProbe.Stall? {
            probe.tick(now, -1L, thread::ask)
            now += 1_000L
            val found = probe.tick(now, -1L, thread::ask)
            thread.answerAll()
            now += 250L
            probe.tick(now, -1L, thread::ask)
            thread.answerAll()
            now += 250L
            return found
        }
        assertEquals(1_000L, stall()?.waitedMs)
        assertNull(stall())
        now += 20_000L
        assertEquals(1_000L, stall()?.waitedMs)
        now += 20_000L
        assertNull(stall())
    }

    @Test
    fun aLateStall_getsItsLine_afterTenMinutesOfEarlyOnes() {
        val probe = StallProbe(gapMs = 0L)
        val thread = Thread()
        var now = 1_000L
        fun stall(): StallProbe.Stall? {
            probe.tick(now, -1L, thread::ask)
            now += 1_000L
            val found = probe.tick(now, -1L, thread::ask)
            thread.answerAll()
            now += 250L
            probe.tick(now, -1L, thread::ask)
            thread.answerAll()
            now += 250L
            return found
        }
        repeat(StallProbe.MAX_PER_WINDOW) { assertEquals(1_000L, stall()?.waitedMs) }
        assertNull(stall())
        now = 2_000L + StallProbe.WINDOW_MS
        assertEquals(1_000L, stall()?.waitedMs)
    }

    @Test
    fun newPlayer_startsTheCountAgain_andEqualKeysAreTheSamePlayer() {
        val probe = StallProbe(maxPerWindow = 1, gapMs = 0L)
        val thread = Thread()
        probe.follow("mpv" to 7)
        probe.tick(1_000L, -1L, thread::ask)
        assertEquals(1_000L, probe.tick(2_000L, -1L, thread::ask)?.waitedMs)
        thread.answerAll()
        probe.follow("mpv" to 7)
        probe.tick(3_000L, -1L, thread::ask)
        assertNull(probe.tick(4_000L, -1L, thread::ask))
        probe.follow("mpv" to 8)
        probe.tick(5_000L, -1L, thread::ask)
        assertEquals(1_000L, probe.tick(6_000L, -1L, thread::ask)?.waitedMs)
    }

    @Test
    fun refusedQuestion_isAskedAgain() {
        val probe = StallProbe()
        var asked = 0
        probe.tick(1_000L, -1L) { asked++; false }
        assertNull(probe.tick(2_000L, -1L) { asked++; false })
        assertEquals(2, asked)
    }

    private val stack = arrayOf(
        StackTraceElement("android.media.AudioTrack", "native_write_byte", "AudioTrack.java", -2),
        StackTraceElement("android.media.AudioTrack", "write", "AudioTrack.java", 3240),
        StackTraceElement("q1.b0", "w", "SourceFile", 61),
        StackTraceElement("q1.t", "u0", "SourceFile", 1207),
        StackTraceElement("d1.i1", "o", "SourceFile", 1160),
        StackTraceElement("d1.i1", "handleMessage", "SourceFile", 512),
        StackTraceElement("android.os.Handler", "dispatchMessage", "Handler.java", 102),
    )

    @Test
    fun line_keepsSixFramesWithoutDots_andSaysThePlayerState() {
        assertEquals(
            "stall_stack thread=playback waitedMs=1200 gcMs=0 state=ready first_frame=yes " +
                "at=android#media#AudioTrack#native_write_byte(-2) < android#media#AudioTrack#write(3240) < " +
                "q1#b0#w(61) < q1#t#u0(1207) < d1#i1#o(1160) < d1#i1#handleMessage(512)",
            StallStackLine.line("playback", StallProbe.Stall(1_200L, 0L), "state=ready first_frame=yes", stack, StallStackLine.PLAYBACK_FRAMES)
        )
    }

    @Test
    fun line_passesTheReportRedactionUnchanged() {
        val line = StallStackLine.line("playback", StallProbe.Stall(1_200L, 14_500L), "state=buffering first_frame=no", stack, 6)
        assertEquals(line, ReportText.eventLine(line, 300))
        assertFalse(line.contains("."))
    }

    @Test
    fun longFrames_stopAtWholeFramesUnderTheLineLimit() {
        val long = Array(6) { StackTraceElement("androidx.media3.exoplayer.mediacodec.MediaCodecRenderer", "drainOutputBuffer", "F", it) }
        val line = StallStackLine.line("playback", StallProbe.Stall(99_999L, 99_999L), "state=buffering first_frame=no", long, 6)
        assertTrue(line.length <= 300)
        assertTrue(line.endsWith(")"))
    }

    @Test
    fun noStack_saysUnknown() {
        assertEquals(
            "stall_stack thread=loading waitedMs=800 gcMs=-1 state=mpv first_frame=no at=unknown",
            StallStackLine.line("loading", StallProbe.Stall(800L, -1L), "state=mpv first_frame=no", null, 4)
        )
    }

    @Test
    fun onlyMedia3LoaderAndMpvThreads_getALabel() {
        assertEquals("loading", StallStackLine.labelOf("ExoPlayer:Loader:ProgressiveMediaPeriod"))
        assertEquals("mpv-worker", StallStackLine.labelOf("mpv-worker"))
        assertNull(StallStackLine.labelOf("ExoPlayer:Playback"))
        assertNull(StallStackLine.labelOf("OkHttp https://example.com/..."))
    }
}
