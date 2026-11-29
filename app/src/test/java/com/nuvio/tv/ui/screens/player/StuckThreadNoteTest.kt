package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.data.repository.ReportText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StuckThreadNoteTest {

    private val stack = arrayOf(
        StackTraceElement("android.media.MediaCodec", "native_configure", "MediaCodec.java", -2),
        StackTraceElement("android.media.MediaCodec", "configure", "MediaCodec.java", 2127),
        StackTraceElement("q1.b", "a", "SourceFile", 61),
        StackTraceElement("q1.t", "u0", "SourceFile", 1207),
        StackTraceElement("q1.t", "E0", "SourceFile", 1113),
        StackTraceElement("q1.t", "f", "SourceFile", 870),
        StackTraceElement("d1.i1", "o", "SourceFile", 1160),
    )

    @Test
    fun stuckThread_isWrittenWhereItStandsThenTheAppFrames() {
        assertEquals(
            "startup_check reason=decoder_unresponsive thread=stuck at=" +
                "android#media#MediaCodec#native_configure(-2) < " +
                "q1#b#a(61) < q1#t#u0(1207) < q1#t#E0(1113) < q1#t#f(870) < d1#i1#o(1160)",
            StuckThreadNote.line("decoder_unresponsive", threadAnswers = false, stack = stack)
        )
    }

    @Test
    fun longSystemFramesGiveWayToTheAppFramesWithinTheRecorderCut() {
        val longStack = arrayOf(
            StackTraceElement("android.media.MediaCodec", "native_dequeueOutputBuffer", "MediaCodec.java", -2),
            StackTraceElement("android.media.MediaCodec", "dequeueOutputBuffer", "MediaCodec.java", 3511),
            StackTraceElement("androidx.media3.exoplayer.mediacodec.SynchronousMediaCodecAdapter", "dequeueOutputBufferIndex", "x", 112),
            StackTraceElement("androidx.media3.exoplayer.mediacodec.MediaCodecRenderer", "drainOutputBuffer", "x", 1902),
            StackTraceElement("android.os.Handler", "dispatchMessage", "Handler.java", 102),
            StackTraceElement("android.os.Looper", "loopOnce", "Looper.java", 201),
            StackTraceElement("q1.t", "handleMessage", "x", 870),
        )
        val line = StuckThreadNote.line("decoder_unresponsive", threadAnswers = false, stack = longStack)
        assertTrue(line.length <= 240)
        assertTrue(line.contains("at=android#media#MediaCodec#native_dequeueOutputBuffer(-2) < "))
        assertTrue(line.contains("q1#t#handleMessage(870)"))
        assertFalse(line.contains("android#os#Looper"))
        assertFalse(line.endsWith(" < "))
        assertEquals(line, ReportText.eventLine(line, 240))
    }

    @Test
    fun extendLine_namesTheThreadAndStaysInsideTheCut() {
        val reader = arrayOf(
            StackTraceElement("com.nuvio.tv.core.player.dvmkv.MatroskaExtractor", "readCuePoints", "x", 1500),
            StackTraceElement("androidx.media3.extractor.DefaultExtractorInput", "readFully", "x", 88),
            StackTraceElement("androidx.media3.exoplayer.source.ProgressiveMediaPeriod\$ExtractingLoadable", "load", "x", 1044),
            StackTraceElement("androidx.media3.exoplayer.upstream.Loader\$LoadTask", "run", "x", 421),
            StackTraceElement("java.util.concurrent.ThreadPoolExecutor", "runWorker", "x", 1167),
            StackTraceElement("java.lang.Thread", "run", "Thread.java", 923),
        )
        val line = StuckThreadNote.extendLine(21_400, 3_100_000, "loader", reader)
        assertTrue(line.startsWith("startup_check extend s=21 read=+3027KB thread=loader at=com#nuvio#tv#core#player#dvmkv#MatroskaExtractor#readCuePoints(1500)"))
        assertTrue(line.length <= 240)
        assertFalse(line.contains("."))
        assertEquals(line, ReportText.eventLine(line, 240))
        assertEquals("startup_check extend s=0 read=+0KB thread=playback at=unknown", StuckThreadNote.extendLine(400, 0, "playback", null))
    }

    @Test
    fun onlyExoPlayersReadingThreadsAreTaken() {
        val reader = Thread({}, "ExoPlayer:Loader:ProgressiveMediaPeriod")
        val other = Thread({}, "OkHttp Dispatcher")
        val frames = arrayOf(StackTraceElement("a.B", "c", "x", 1))
        assertEquals(listOf(frames), StuckThreadNote.loaderThreads(mapOf(reader to frames, other to emptyArray())))
    }

    @Test
    fun framesCarryNoDots_soTheHostRuleLeavesThemAlone() {
        val line = StuckThreadNote.line("decoder_unresponsive", threadAnswers = false, stack = stack)
        assertFalse(line.contains("."))
        assertFalse(line.contains("/"))
    }

    @Test
    fun linePassesTheReportRedactionUnchanged() {
        val line = StuckThreadNote.line("decoder_unresponsive", threadAnswers = false, stack = stack)
        assertTrue(line.length <= 240)
        assertEquals(line, ReportText.eventLine(line, 240))
    }

    @Test
    fun answeringThread_writesNoFrames() {
        assertEquals(
            "startup_check reason=no_data_buffered thread=answers",
            StuckThreadNote.line("no_data_buffered", threadAnswers = true, stack = stack)
        )
    }

    @Test
    fun stuckThreadWithoutAStack_saysUnknown() {
        assertEquals(
            "startup_check reason=decoder_unresponsive thread=stuck at=unknown",
            StuckThreadNote.line("decoder_unresponsive", threadAnswers = false, stack = null)
        )
    }
}
