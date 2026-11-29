package com.nuvio.tv.ui.screens.player

import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.upstream.Loader
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.CancellationException
import com.nuvio.tv.ui.screens.player.UnsupportedFormatMpvFallbackPolicy.LoaderCrashStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LoaderCrashMpvFallbackTest {

    private fun sourceError(cause: Throwable): Exception = Exception("Source error", cause)

    private fun frame(className: String, method: String, line: Int) = StackTraceElement(className, method, "x", line)

    private val ac3ReaderStack = arrayOf(
        frame("androidx.media3.extractor.Ac3Util", "parseAc3SyncframeInfo", 483),
        frame("androidx.media3.extractor.ts.Ac3Reader", "parseHeader", 238),
        frame("androidx.media3.extractor.ts.Ac3Reader", "consume", 141),
        frame("androidx.media3.extractor.ts.PsExtractor\$PesReader", "consume", 382),
        frame("androidx.media3.extractor.ts.PsExtractor", "read", 268),
        frame("androidx.media3.exoplayer.source.BundledExtractorsAdapter", "read", 147),
        frame("androidx.media3.exoplayer.source.ProgressiveMediaPeriod\$ExtractingLoadable", "load", 1106),
        frame("androidx.media3.exoplayer.upstream.Loader\$LoadTask", "run", 421),
        frame("java.util.concurrent.ThreadPoolExecutor", "runWorker", 1145),
    )

    private val arcSourceStack = arrayOf(
        frame("java.util.ArrayList", "get", 437),
        frame("com.nuvio.tv.ui.screens.player.ParallelRangeDataSource", "read", 512),
        frame("androidx.media3.datasource.StatsDataSource", "read", 92),
        frame("androidx.media3.extractor.DefaultExtractorInput", "readFromUpstream", 259),
        frame("androidx.media3.exoplayer.source.ProgressiveMediaPeriod\$ExtractingLoadable", "load", 1106),
    )

    private val hlsChunkStack = arrayOf(
        frame("androidx.media3.extractor.Ac3Util", "parseAc3SyncframeInfo", 483),
        frame("androidx.media3.extractor.ts.TsExtractor", "read", 401),
        frame("androidx.media3.exoplayer.hls.HlsMediaChunk", "load", 451),
        frame("androidx.media3.exoplayer.upstream.Loader\$LoadTask", "run", 421),
    )

    private fun readerCrash(
        cause: Throwable = ArrayIndexOutOfBoundsException("length=19; index=25"),
        stack: Array<StackTraceElement> = ac3ReaderStack
    ) = sourceError(Loader.UnexpectedLoaderException(cause.apply { stackTrace = stack }))

    private fun step(
        error: Throwable?,
        exo: Boolean = true,
        retried: Boolean = true,
        switched: Boolean = false,
        streamMime: String? = "video/mp2p",
        live: Boolean = false
    ) = UnsupportedFormatMpvFallbackPolicy.loaderCrashStep(exo, retried, switched, error, streamMime, live)

    private fun switches(
        error: Throwable?,
        exo: Boolean = true,
        switched: Boolean = false,
        streamMime: String? = "video/mp2p",
        live: Boolean = false
    ) = step(error, exo, true, switched, streamMime, live) == LoaderCrashStep.SWITCH_TO_MPV

    @Test
    fun firstReaderCrash_rebuildsOnce_thenTheFileGoesToMpv() {
        assertEquals(LoaderCrashStep.RETRY_SAME_ENGINE, step(readerCrash(), retried = false))
        assertEquals(LoaderCrashStep.SWITCH_TO_MPV, step(readerCrash(), retried = true))
        assertEquals(LoaderCrashStep.NONE, step(readerCrash(), retried = true, switched = true))
        assertEquals(LoaderCrashStep.NONE, step(readerCrash(OutOfMemoryError()), retried = false))
        assertEquals(LoaderCrashStep.NONE, step(readerCrash(), retried = false, live = true))
        assertEquals(LoaderCrashStep.NONE, step(readerCrash(), retried = false, exo = false))
    }

    @Test
    fun readerCrashOnAPlainFile_goesToMpvOnce() {
        assertTrue(switches(readerCrash()))
        assertTrue(switches(readerCrash(), streamMime = null))
        assertTrue(switches(readerCrash(), streamMime = MimeTypes.VIDEO_MATROSKA))
        assertTrue(switches(readerCrash(IllegalStateException("bad header"))))
        assertTrue(switches(readerCrash(NullPointerException())))
        assertFalse(switches(readerCrash(), switched = true))
        assertFalse(switches(readerCrash(), exo = false))
    }

    @Test
    fun crashCauseIsTheExceptionTheReaderThrew() {
        val thrown = ArrayIndexOutOfBoundsException("length=19; index=25")
        assertSame(thrown, UnsupportedFormatMpvFallbackPolicy.loaderCrashCause(readerCrash(thrown)))
    }

    @Test
    fun memoryAndCancellation_areNotAReaderCrash() {
        assertFalse(switches(readerCrash(OutOfMemoryError("Failed to allocate"))))
        assertFalse(switches(readerCrash(CancellationException("cancelled"))))
        assertFalse(switches(readerCrash(RuntimeException(InterruptedException()))))
        assertFalse(switches(readerCrash(IllegalStateException(OutOfMemoryError()))))
        assertFalse(switches(readerCrash(InterruptedException())))
    }

    @Test
    fun networkAndFileErrors_stayOnTheirOwnLadder() {
        assertFalse(switches(sourceError(IOException("unexpected end of stream"))))
        assertFalse(switches(sourceError(SocketTimeoutException("timeout"))))
        assertFalse(switches(sourceError(Loader.UnexpectedLoaderException(IOException("wrapped read error")))))
        assertFalse(switches(sourceError(IllegalStateException("thrown outside a load"))))
        assertFalse(switches(null))
        assertNull(UnsupportedFormatMpvFallbackPolicy.loaderCrashCause(null))
    }

    @Test
    fun segmentedAndLiveStreams_stayOnExoPlayer() {
        assertFalse(switches(readerCrash(), streamMime = MimeTypes.APPLICATION_M3U8))
        assertFalse(switches(readerCrash(), streamMime = "application/x-mpegURL; charset=utf-8"))
        assertFalse(switches(readerCrash(), streamMime = MimeTypes.APPLICATION_MPD))
        assertFalse(switches(readerCrash(), streamMime = MimeTypes.APPLICATION_SS))
        assertFalse(switches(readerCrash(), streamMime = MimeTypes.APPLICATION_RTSP))
        assertFalse(switches(readerCrash(), live = true))
    }

    @Test
    fun crashInArcsOwnLoadPath_staysOnExoPlayerAndIsWrittenDown() {
        val arcCrash = readerCrash(IndexOutOfBoundsException("Index: 3, Size: 3"), arcSourceStack)
        assertEquals(LoaderCrashStep.NONE, step(arcCrash, retried = false))
        assertEquals(LoaderCrashStep.NONE, step(arcCrash, retried = true))
        val line = UnsupportedFormatMpvFallbackPolicy.loaderCrashLine(arcCrash, LoaderCrashStep.NONE)!!
        assertTrue(line.startsWith("reader_crash origin=other step=none cause=java#lang#IndexOutOfBoundsException at="))
        assertTrue("com#nuvio#tv#ui#screens#player#ParallelRangeDataSource#read(512)" in line)
    }

    @Test
    fun hlsChunkWithNoKnownType_isNotAPlainFile() {
        val hls = readerCrash(stack = hlsChunkStack)
        assertEquals(LoaderCrashStep.NONE, step(hls, retried = false, streamMime = null))
        assertFalse(UnsupportedFormatMpvFallbackPolicy.thrownByProgressiveReader(hls.cause!!.cause!!))
    }

    @Test
    fun crashWithNoFramesIsNotHandedOver() {
        assertEquals(LoaderCrashStep.NONE, step(readerCrash(stack = emptyArray()), retried = false))
    }

    @Test
    fun readerCrashLine_namesTheFramesAndFitsTheRecorderCut() {
        val line = UnsupportedFormatMpvFallbackPolicy.loaderCrashLine(readerCrash(), LoaderCrashStep.SWITCH_TO_MPV)!!
        assertTrue(line.startsWith("reader_crash origin=media3 step=switch_to_mpv cause=java#lang#ArrayIndexOutOfBoundsException at="))
        assertTrue("androidx#media3#extractor#Ac3Util#parseAc3SyncframeInfo(483)" in line)
        assertTrue(line.length <= 240)
        assertFalse(line.endsWith(" < "))
        assertFalse("." in line)
        assertEquals(line, com.nuvio.tv.data.repository.ReportText.eventLine(line, 240))
        assertNull(UnsupportedFormatMpvFallbackPolicy.loaderCrashLine(sourceError(IOException("reset")), LoaderCrashStep.NONE))
    }
}
