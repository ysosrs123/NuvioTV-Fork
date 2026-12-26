package com.nuvio.tv.core.player.dvmkv

import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.Log
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.text.SubtitleParser
import java.io.ByteArrayOutputStream
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@UnstableApi
class MatroskaDolbyVisionPrimerTest {

    // These files are shorter than the scan's look-ahead, so it ends with a logged warning.
    @Before
    fun silenceLog() = Log.setLogLevel(Log.LOG_LEVEL_OFF)

    @After
    fun restoreLog() = Log.setLogLevel(Log.LOG_LEVEL_ALL)

    private val idr = byteArrayOf(0x28, 1, -128, 42)
    private val rpu = byteArrayOf(0x7c, 1, 99)
    private val next = byteArrayOf(2, 1, -128, 33)
    private val prefix = byteArrayOf(0, 0, 0, 1)

    @Test
    fun `eligible DV8 track keeps the first picture and still emits it`() {
        val output = Output()
        readAll(output, mkv(video(lengthDelimited(idr, rpu)), video(lengthDelimited(next), timeMs = 42)))

        val video = output.track(VIDEO)
        assertEquals("dvhe.08.03", video.formats.last().codecs)
        assertArrayEquals(prefix + idr + prefix + rpu, primerOf(video).idr)
        assertEquals(2, video.samples.size)
        assertArrayEquals(prefix + idr + prefix + rpu, video.samples[0])
        assertArrayEquals(prefix + next, video.samples[1])
    }

    @Test
    fun `an audio block ahead of the video is passed over`() {
        val output = Output()
        readAll(
            output,
            mkv(block(AUDIO, dtsHdFrame()), video(lengthDelimited(idr)), video(lengthDelimited(next), timeMs = 42)),
        )
        assertArrayEquals(prefix + idr, primerOf(output.track(VIDEO)).idr)
        assertEquals(MimeTypes.AUDIO_DTS_HD, output.finalMimes[AUDIO])
    }

    @Test
    fun `a broken first picture gives no primer and leaves the audio check alone`() {
        val broken = byteArrayOf(0, 0, 0x7F, 0x7F) + ByteArray(20)
        val output = Output()
        readUntilTracksEnd(output, mkv(video(broken), block(AUDIO, dtsHdFrame()), block(AUDIO, dtsHdFrame(), timeMs = 11)))

        assertNull(primerOf(output.track(VIDEO)).idr)
        assertEquals(MimeTypes.AUDIO_DTS_HD, output.finalMimes[AUDIO])
    }

    @Test
    fun `no primer when the decoder does not ask for one`() {
        val output = Output()
        readAll(output, mkv(video(lengthDelimited(idr)), video(lengthDelimited(next), timeMs = 42)), wanted = false)
        assertNull(output.track(VIDEO).formats.last().customData)
    }

    private fun primerOf(track: Track) = track.formats.last().customData as MatroskaExtractor.DolbyVisionPrimer

    private fun readAll(output: Output, file: ByteArray, wanted: Boolean = true) =
        read(output, file, wanted) { false }

    private fun readUntilTracksEnd(output: Output, file: ByteArray) =
        read(output, file, wanted = true) { output.finalMimes.isNotEmpty() }

    private fun read(output: Output, file: ByteArray, wanted: Boolean, done: () -> Boolean) {
        val transformer = object : MatroskaExtractor.DolbyVisionSampleTransformer {
            override fun shouldTransform(codecs: String?, dolbyVisionConfigBytes: ByteArray?) = false
            override fun needsDolbyVisionIdr() = wanted
        }
        val extractor = MatroskaExtractor(SubtitleParser.Factory.UNSUPPORTED, 0, transformer)
        extractor.init(output)
        val input = DefaultExtractorInput(SmallReads(file), 0L, file.size.toLong())
        val holder = PositionHolder()
        while (!done() && extractor.read(input, holder) != Extractor.RESULT_END_OF_INPUT) Unit
    }

    private class SmallReads(private val data: ByteArray) : DataReader {
        private var position = 0

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (position >= data.size) return C.RESULT_END_OF_INPUT
            val count = minOf(length, 7, data.size - position)
            System.arraycopy(data, position, buffer, offset, count)
            position += count
            return count
        }
    }

    private class Output : ExtractorOutput {
        private val tracks = HashMap<Int, Track>()

        fun track(id: Int): Track = tracks.getOrPut(id) { Track() }

        override fun track(id: Int, type: Int): TrackOutput = track(id)

        /** What the player picks its decoders by; formats sent earlier are provisional. */
        val finalMimes = HashMap<Int, String?>()

        override fun endTracks() {
            tracks.forEach { (id, track) -> finalMimes[id] = track.formats.last().sampleMimeType }
        }

        override fun seekMap(seekMap: SeekMap) = Unit
    }

    private class Track : TrackOutput {
        val formats = mutableListOf<Format>()
        val samples = mutableListOf<ByteArray>()
        private val current = ByteArrayOutputStream()

        override fun format(format: Format) {
            formats += format
        }

        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
            val bytes = ByteArray(length)
            val count = input.read(bytes, 0, length)
            if (count > 0) current.write(bytes, 0, count)
            return count
        }

        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
            val bytes = ByteArray(length)
            data.readBytes(bytes, 0, length)
            current.write(bytes, 0, length)
        }

        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
            samples += current.toByteArray()
            current.reset()
        }
    }

    /** A 1080p Dolby Vision 8 level 3 track and an A_DTS track in one cluster, without an index. */
    private fun mkv(vararg blocks: ByteArray): ByteArray {
        val hvcC = ByteArray(23).apply {
            this[0] = 1
            this[21] = 0xFF.toByte()
        }
        val dolbyVision = element(
            0x41E4,
            uint(0x41E7, 0x64766343L) + element(0x41ED, byteArrayOf(1, 0, 0x10, 0x1E, 0x10)),
        )
        val video = element(
            0xAE,
            uint(0xD7, VIDEO.toLong()) + uint(0x83, 1) + string(0x86, "V_MPEGH/ISO/HEVC") + element(0x63A2, hvcC) +
                element(0xE0, uint(0xB0, 1920) + uint(0xBA, 1080)) + dolbyVision,
        )
        val audio = element(
            0xAE,
            uint(0xD7, AUDIO.toLong()) + uint(0x83, 2) + string(0x86, "A_DTS") + element(0xE1, uint(0x9F, 6)),
        )
        val info = element(0x1549A966, uint(0x2AD7B1, 1_000_000))
        val cluster = element(0x1F43B675, blocks.fold(uint(0xE7, 0)) { all, block -> all + block })
        return element(0x1A45DFA3, string(0x4282, "matroska")) +
            element(0x18538067, info + element(0x1654AE6B, video + audio) + cluster)
    }

    private fun video(sample: ByteArray, timeMs: Int = 0) = block(VIDEO, sample, timeMs)

    private fun block(track: Int, sample: ByteArray, timeMs: Int = 0): ByteArray =
        element(0xA3, byteArrayOf((0x80 or track).toByte(), 0, timeMs.toByte(), 0x80.toByte()) + sample)

    private fun lengthDelimited(vararg nals: ByteArray): ByteArray =
        nals.fold(ByteArray(0)) { all, nal -> all + byteArrayOf(0, 0, 0, nal.size.toByte()) + nal }

    /** A 96-byte DTS core frame (512 samples, 48 kHz) followed by an extension substream. */
    private fun dtsHdFrame(): ByteArray {
        val core = ByteArray(96)
        byteArrayOf(0x7F, 0xFE.toByte(), 0x80.toByte(), 0x01, 0xFC.toByte(), 0x3C, 0x05, 0xF0.toByte(), 0xB4.toByte())
            .copyInto(core)
        val extension = ByteArray(40)
        byteArrayOf(0x64, 0x58, 0x20, 0x25).copyInto(extension)
        return core + extension
    }

    private fun string(id: Int, value: String) = element(id, value.toByteArray(Charsets.US_ASCII))

    private fun uint(id: Int, value: Long): ByteArray {
        val length = maxOf(1, (64 - java.lang.Long.numberOfLeadingZeros(value) + 7) / 8)
        return element(id, ByteArray(length) { i -> (value ushr (8 * (length - 1 - i))).toByte() })
    }

    private fun element(id: Int, content: ByteArray): ByteArray {
        val idLength = when {
            id and 0xFF000000.toInt() != 0 -> 4
            id and 0xFF0000 != 0 -> 3
            id and 0xFF00 != 0 -> 2
            else -> 1
        }
        val idBytes = ByteArray(idLength) { i -> (id ushr (8 * (idLength - 1 - i))).toByte() }
        val size = byteArrayOf((0x40 or (content.size shr 8)).toByte(), content.size.toByte())
        return idBytes + size + content
    }

    private companion object {
        const val VIDEO = 1
        const val AUDIO = 2
    }
}
