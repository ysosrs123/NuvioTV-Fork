package com.nuvio.tv.ui.screens.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.text.SubtitleParser
import com.nuvio.tv.core.player.FrameRateUtils
import com.nuvio.tv.core.player.FrameRateUtils.FilmDynamicRange
import com.nuvio.tv.core.player.dvmkv.MatroskaExtractor
import com.nuvio.tv.data.mediaserver.ServerItemRef
import com.nuvio.tv.data.mediaserver.ServerPlayMethod
import com.nuvio.tv.data.mediaserver.ServerPlaybackSession
import com.nuvio.tv.data.mediaserver.ServerPlaybackTarget
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FilmHeaderRateTest {

    private val film23976 = 41_708_333L
    private val film24 = 41_666_667L

    @Test
    fun `the header's rate comes before the jump to the index and before the tracks`() {
        val events = play(mkv(listOf(film23976)))
        assertTrue(events.toString(), events.first().startsWith("header 23.97"))
        assertTrue(events.toString(), events.indexOf("seek") in 1 until events.indexOf("endTracks"))
        assertEquals(1, events.count { it.startsWith("header") })
    }

    @Test
    fun `a file with two video tracks says nothing early`() {
        val events = play(mkv(listOf(film23976, film24)))
        assertTrue(events.toString(), "endTracks" in events)
        assertTrue(events.toString(), events.none { it.startsWith("header") })
    }

    @Test
    fun `a file that states no rate gives none in the header`() {
        assertEquals("header -1.0", play(mkv(listOf(0L))).first())
        assertFalse(usable(Format.NO_VALUE.toFloat()))
    }

    @Test
    fun `a stated rate is not timed again from the samples, so there is one switch`() {
        val rates = ArrayList<Float>()
        play(mkv(listOf(film23976)), measured = rates::add)
        assertTrue(rates.isEmpty())
    }

    @Test
    fun `without a listener nothing is reported`() {
        assertTrue(play(mkv(listOf(film23976)), listening = false).none { it.startsWith("header") })
    }

    @Test
    fun `only a standard rate from a Matroska header counts`() {
        assertTrue(usable(24_000f / 1001f))
        assertTrue(usable(25f, container = MimeTypes.VIDEO_WEBM))
        assertFalse(usable(23.81f))
        assertFalse(usable(12f))
        assertFalse(usable(24f, container = MimeTypes.VIDEO_MP4))
        assertFalse(usable(24f, container = null))
    }

    @Test
    fun `another resolution waits until it is known what the film carries`() {
        assertFalse(usable(24f, range = FilmDynamicRange.UNKNOWN, waitsForRange = true))
        assertTrue(usable(24f, range = FilmDynamicRange.DOLBY_VISION, waitsForRange = true))
        assertTrue(usable(24f, range = FilmDynamicRange.UNKNOWN))
    }

    @Test
    fun `an HDR film stands on its first picture for the rest of the hold`() {
        assertEquals(1_500L, holdLeft(FilmDynamicRange.DOLBY_VISION, now = 10_000L))
        assertEquals(400L, holdLeft(FilmDynamicRange.HDR10, now = 11_100L))
        assertEquals(1_000L, holdLeft(FilmDynamicRange.HLG, now = 10_500L))
        assertEquals(1_500L, holdLeft(FilmDynamicRange.UNKNOWN, now = 10_000L))
        assertEquals(0L, holdLeft(FilmDynamicRange.DOLBY_VISION, now = 12_000L))
    }

    @Test
    fun `no hold for SDR, without a switch from the header or before a picture`() {
        assertEquals(0L, holdLeft(FilmDynamicRange.SDR, now = 10_000L))
        assertEquals(0L, holdLeft(FilmDynamicRange.DOLBY_VISION, now = 10_000L, switched = false))
        assertEquals(0L, holdLeft(FilmDynamicRange.DOLBY_VISION, now = 10_000L, picture = 0L))
        assertEquals(0L, holdLeft(FilmDynamicRange.DOLBY_VISION, now = 10_000L, hold = 0L))
    }

    @Test
    fun `off by default, and the hold is 1500 ms unless set`() {
        assertFalse(FilmHeaderRate.enabled(null))
        assertFalse(FilmHeaderRate.enabled(""))
        assertFalse(FilmHeaderRate.enabled("0"))
        assertTrue(FilmHeaderRate.enabled("1"))
        assertEquals(1_500L, FilmHeaderRate.hdrHoldMs(null))
        assertEquals(1_500L, FilmHeaderRate.hdrHoldMs("soon"))
        assertEquals(750L, FilmHeaderRate.hdrHoldMs("750"))
        assertEquals(0L, FilmHeaderRate.hdrHoldMs("0"))
        assertEquals(5_000L, FilmHeaderRate.hdrHoldMs("90000"))
    }

    @Test
    fun `a known rate stands when the film states the same one`() {
        assertTrue(FilmHeaderRate.agrees(known(23.976f), 24_000f / 1001f, interlaced = false))
        assertTrue(FilmHeaderRate.agrees(known(25f), 25f, interlaced = false))
    }

    @Test
    fun `a known rate falls when the film states another`() {
        assertFalse(FilmHeaderRate.agrees(known(23.976f), 24f, interlaced = false))
        assertFalse(FilmHeaderRate.agrees(known(25f), 24_000f / 1001f, interlaced = false))
        assertFalse(FilmHeaderRate.agrees(known(29.97f), 60_000f / 1001f, interlaced = false))
    }

    @Test
    fun `a start right after a switch waits for that one to settle`() {
        assertTrue(FilmHeaderRate.stillSettling(requestedAtMs = 10_000L, nowMs = 10_600L))
        assertTrue(FilmHeaderRate.stillSettling(requestedAtMs = 10_000L, nowMs = 11_999L))
        assertFalse(FilmHeaderRate.stillSettling(requestedAtMs = 10_000L, nowMs = 12_000L))
        assertFalse(FilmHeaderRate.stillSettling(requestedAtMs = 0L, nowMs = 500L))
    }

    @Test
    fun `a film whose picture mode decides the resolution is not opened first until that is known`() {
        assertFalse(mayOpenFirst(FilmDynamicRange.UNKNOWN, waitsForRange = true))
        assertTrue(mayOpenFirst(FilmDynamicRange.UNKNOWN))
        assertTrue(mayOpenFirst(FilmDynamicRange.HDR10, waitsForRange = true))
    }

    @Test
    fun `a film of unknown size is not opened first when the resolution is matched`() {
        assertTrue(mayOpenFirst(FilmDynamicRange.HDR10, hasSize = false))
        assertFalse(mayOpenFirst(FilmDynamicRange.HDR10, hasSize = false, needsSize = true))
        assertFalse(mayOpenFirst(FilmDynamicRange.HDR10, hasSize = false, waitsForRange = true))
        assertTrue(mayOpenFirst(FilmDynamicRange.HDR10, needsSize = true))
    }

    private fun mayOpenFirst(
        range: FilmDynamicRange,
        waitsForRange: Boolean = false,
        hasSize: Boolean = true,
        needsSize: Boolean = false
    ) = FilmHeaderRate.mayOpenFirst(range, waitsForRange, hasSize, needsSize)

    @Test
    fun `a server's rate counts only for a file it plays as it is`() {
        val direct = serverRate(session(ServerPlayMethod.DIRECT_PLAY, 24_000f / 1001f))!!
        assertEquals(24_000f / 1001f, direct.snapped, 0.0001f)
        assertEquals(3840, direct.videoWidth)
        assertEquals(1600, direct.videoHeight)
        assertEquals(FilmDynamicRange.DOLBY_VISION, direct.dynamicRange)
        assertNull(serverRate(session(ServerPlayMethod.DIRECT_STREAM, 24f)))
        assertNull(serverRate(session(ServerPlayMethod.TRANSCODE, 24f)))
        assertNull(serverRate(null))
    }

    @Test
    fun `a missing or odd rate from the server is no rate, and a missing picture kind is unknown`() {
        assertNull(serverRate(session(ServerPlayMethod.DIRECT_PLAY, null)))
        assertNull(serverRate(session(ServerPlayMethod.DIRECT_PLAY, 17.3f)))
        val silent = serverRate(session(ServerPlayMethod.DIRECT_PLAY, 25f, range = null))!!
        assertEquals(FilmDynamicRange.UNKNOWN, silent.dynamicRange)
    }

    private fun session(
        method: ServerPlayMethod,
        rate: Float?,
        range: FilmDynamicRange? = FilmDynamicRange.DOLBY_VISION
    ) = ServerPlaybackSession(
        target = ServerPlaybackTarget(ServerItemRef("silo", "item"), "source"),
        mediaSourceId = "source",
        url = "http://server.test/film",
        headers = emptyMap(),
        subtitles = emptyList(),
        playSessionId = null,
        playMethod = method,
        frameRate = rate,
        videoWidth = 3840,
        videoHeight = 1600,
        dynamicRange = range
    )

    private fun known(raw: Float) = FrameRateUtils.FrameRateDetection(
        raw = raw,
        snapped = FrameRateUtils.snapToStandardRate(raw),
        videoWidth = 3840,
        videoHeight = 2160
    )

    private fun usable(
        fps: Float,
        container: String? = MimeTypes.VIDEO_MATROSKA,
        range: FilmDynamicRange = FilmDynamicRange.SDR,
        waitsForRange: Boolean = false
    ) = FilmHeaderRate.usable(fps, container, range, waitsForRange)

    private fun holdLeft(
        range: FilmDynamicRange,
        now: Long,
        switched: Boolean = true,
        picture: Long = 10_000L,
        hold: Long = 1_500L
    ) = FilmHeaderRate.hdrHoldLeftMs(hold, switched, range, picture, now)

    private fun play(
        file: ByteArray,
        listening: Boolean = true,
        measured: (Float) -> Unit = {}
    ): List<String> {
        val events = ArrayList<String>()
        val mkv = object : ExtractorsFactory {
            override fun createExtractors(): Array<Extractor> =
                arrayOf(MatroskaExtractor(SubtitleParser.Factory.UNSUPPORTED))
            override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>) = createExtractors()
        }
        val listener: (Format) -> Unit = { events += "header ${it.frameRate}" }
        val extractor = MkvFrameTimingExtractorsFactory(mkv, { listener.takeIf { listening } }, measured)
            .createExtractors().single()
        extractor.init(object : ExtractorOutput {
            override fun track(id: Int, type: Int): TrackOutput = SkippingTrack()
            override fun endTracks() { events += "endTracks" }
            override fun seekMap(seekMap: SeekMap) = Unit
        })
        var position = 0
        val holder = PositionHolder()
        repeat(400) {
            val input = DefaultExtractorInput(ArrayReader(file, position), position.toLong(), file.size.toLong())
            while (true) {
                val result = extractor.read(input, holder)
                if (result == Extractor.RESULT_END_OF_INPUT) return events
                if (result == Extractor.RESULT_SEEK) break
            }
            events += "seek"
            position = holder.position.toInt()
        }
        error("still reading: $events")
    }

    private class ArrayReader(private val data: ByteArray, private var position: Int) : DataReader {
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (position >= data.size) return C.RESULT_END_OF_INPUT
            val count = minOf(length, data.size - position)
            System.arraycopy(data, position, buffer, offset, count)
            position += count
            return count
        }
    }

    private class SkippingTrack : TrackOutput {
        private val scratch = ByteArray(4096)
        override fun format(format: Format) = Unit
        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int =
            input.read(scratch, 0, minOf(length, scratch.size))
        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) = data.skipBytes(length)
        override fun sampleMetadata(
            timeUs: Long,
            flags: Int,
            size: Int,
            offset: Int,
            cryptoData: TrackOutput.CryptoData?
        ) = Unit
    }

    /** Matroska with its index at the end, as remuxes have it. A duration of 0 states no rate. */
    private fun mkv(frameDurationsNs: List<Long>): ByteArray {
        val info = element(0x1549A966, uint(0x2AD7B1, 1_000_000L), element(0x4489, float32(10_000f)))
        val tracks = element(0x1654AE6B, *frameDurationsNs.mapIndexed { index, ns ->
            element(
                0xAE,
                uint(0xD7, index + 1L), uint(0x83, 1L),
                if (ns > 0L) uint(0x23E383, ns) else ByteArray(0),
                element(0x86, "V_VP9".toByteArray()),
                element(0xE0, uint(0xB0, 3840L), uint(0xBA, 2160L))
            )
        }.toTypedArray())
        val blocks = (0 until 5).map { element(0xA3, byteArrayOf(0x81.toByte(), 0, (it * 42).toByte(), 0x80.toByte()) + ByteArray(64)) }
        val cluster = element(0x1F43B675, uint(0xE7, 0L), *blocks.toTypedArray())
        val seekHeadSize = seekHead(0).size
        val clusterAt = seekHeadSize + info.size + tracks.size
        val cues = element(
            0x1C53BB6B,
            element(0xBB, uint(0xB3, 0L), element(0xB7, uint(0xF7, 1L), uint(0xF1, clusterAt.toLong())))
        )
        val body = seekHead(clusterAt + cluster.size) + info + tracks + cluster + cues
        return element(0x1A45DFA3, element(0x4282, "matroska".toByteArray()), uint(0x4287, 4L), uint(0x4285, 2L)) +
            element(0x18538067, body)
    }

    private fun seekHead(cuesAt: Int): ByteArray =
        element(0x114D9B74, element(0x4DBB, element(0x53AB, bytes(0x1C53BB6BL, 4)), element(0x53AC, bytes(cuesAt.toLong(), 4))))

    private fun uint(id: Int, value: Long) = element(id, bytes(value, 8))

    private fun float32(value: Float) = bytes(java.lang.Float.floatToIntBits(value).toLong(), 4)

    private fun bytes(value: Long, length: Int) = ByteArray(length) { (value ushr (8 * (length - 1 - it))).toByte() }

    private fun element(id: Int, vararg content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val idLength = when {
            id ushr 24 != 0 -> 4
            id ushr 16 != 0 -> 3
            id ushr 8 != 0 -> 2
            else -> 1
        }
        out.write(bytes(id.toLong() and 0xFFFFFFFFL, idLength))
        val size = content.sumOf { it.size }
        out.write(bytes((1L shl 28) or size.toLong(), 4))
        content.forEach(out::write)
        return out.toByteArray()
    }
}
