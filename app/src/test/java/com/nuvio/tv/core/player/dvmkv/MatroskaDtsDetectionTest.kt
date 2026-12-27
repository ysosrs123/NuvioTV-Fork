package com.nuvio.tv.core.player.dvmkv

import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.text.SubtitleParser
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream

/** The player picks its sound output from the format known when the tracks end, before the first sample. */
class MatroskaDtsDetectionTest {

    @Test
    fun `eight equal DTS-HD frames in one block are DTS-HD before the tracks end`() {
        check(FIXED, bytes(7), List(8) { dtsHd(it) }, MimeTypes.AUDIO_DTS_HD)
    }

    @Test
    fun `eight equal plain DTS frames in one block stay plain DTS`() {
        check(FIXED, bytes(7), List(8) { core(it) }, MimeTypes.AUDIO_DTS)
    }

    @Test
    fun `EBML and Xiph lace sizes do not hide the first DTS-HD frame`() {
        // First size 1092, then twice no change; the last size is not written.
        check(EBML, bytes(3, 0x44, 0x44, 0xBF, 0xBF), List(4) { dtsHd(it) }, MimeTypes.AUDIO_DTS_HD)
        val size = bytes(255, 255, 255, 255, 72)
        check(XIPH, bytes(2) + size + size, List(3) { dtsHd(it) }, MimeTypes.AUDIO_DTS_HD)
    }

    @Test
    fun `a block with one frame is read as before`() {
        check(NO_LACING, bytes(), listOf(dtsHd(1)), MimeTypes.AUDIO_DTS_HD)
        check(NO_LACING, bytes(), listOf(core(1)), MimeTypes.AUDIO_DTS)
    }

    @Test
    fun `padding before the extension is still DTS-HD before the tracks end`() {
        for (padding in 1..3) {
            check(FIXED, bytes(7), List(8) { dtsHd(it, padding) }, MimeTypes.AUDIO_DTS_HD)
        }
    }

    @Test
    fun `header stripping gives the same answer and the samples come out whole`() {
        for (stripped in listOf(1, 4, 10)) {
            check(NO_LACING, bytes(), listOf(dtsHd(0)), MimeTypes.AUDIO_DTS_HD, stripped)
            check(FIXED, bytes(7), List(8) { dtsHd(it) }, MimeTypes.AUDIO_DTS_HD, stripped)
            check(FIXED, bytes(7), List(8) { core(it) }, MimeTypes.AUDIO_DTS, stripped)
        }
    }

    @Test
    fun `only zero bytes up to the next 32-bit boundary count as padding`() {
        for (padding in 0..3) {
            assertEquals(MimeTypes.AUDIO_DTS_HD, DtsUtil.getDtsAudioMimeType(dtsHd(0, padding)))
        }
        for (padding in 1..3) {
            val frame = dtsHd(0, padding)
            frame[CORE_SIZE - 1] = 1
            assertEquals(MimeTypes.AUDIO_DTS, DtsUtil.getDtsAudioMimeType(frame))
        }
        assertEquals(MimeTypes.AUDIO_DTS, DtsUtil.getDtsAudioMimeType(core(0) + ByteArray(4) + EXTENSION))
    }

    @Test
    fun `short and unknown data is plain DTS`() {
        assertEquals(MimeTypes.AUDIO_DTS, DtsUtil.getDtsAudioMimeType(ByteArray(0)))
        assertEquals(MimeTypes.AUDIO_DTS, DtsUtil.getDtsAudioMimeType(core(0).copyOf(6)))
        assertEquals(MimeTypes.AUDIO_DTS, DtsUtil.getDtsAudioMimeType(core(0).copyOf(512)))
        assertEquals(MimeTypes.AUDIO_DTS, DtsUtil.getDtsAudioMimeType(ByteArray(64)))
    }

    private fun check(lacing: Int, laceHeader: ByteArray, frames: List<ByteArray>, expected: String, stripped: Int = 0) {
        val output = Output()
        val extractor = MatroskaExtractor(SubtitleParser.Factory.UNSUPPORTED, 0, null)
        extractor.init(output)
        val file = mkv(lacing, laceHeader, frames, stripped)
        val input = DefaultExtractorInput(Reader(file), 0L, file.size.toLong())
        val holder = PositionHolder()
        var rounds = 0
        while (extractor.read(input, holder) != Extractor.RESULT_END_OF_INPUT) {
            check(++rounds < 10_000) { "the extractor never finished" }
        }
        assertEquals(expected, output.mimeAtEndTracks)
        assertEquals(expected, output.audio.format?.sampleMimeType)
        assertEquals(frames.size, output.audio.samples.size)
        frames.forEachIndexed { i, frame -> assertArrayEquals(frame, output.audio.samples[i]) }
    }

    /** A 1024-byte core frame, or [padding] bytes shorter with the header saying so. */
    private fun core(seed: Int, padding: Int = 0): ByteArray {
        val frame = ByteArray(CORE_SIZE - padding) { if (it < 16) 0 else ((it + seed) and 0x3F).toByte() }
        bytes(0x7F, 0xFE, 0x80, 0x01, 0xFC, 0x3C, 0x3F, 0xF2 - (padding shl 4)).copyInto(frame)
        return frame
    }

    private fun dtsHd(seed: Int, padding: Int = 0): ByteArray = core(seed, padding) + ByteArray(padding) + EXTENSION

    private fun mkv(lacing: Int, laceHeader: ByteArray, frames: List<ByteArray>, stripped: Int): ByteArray {
        val encoding = if (stripped == 0) bytes() else element(0x6D80, element(0x6240, element(0x5034,
            uint(0x4254, 3) + element(0x4255, frames.first().copyOf(stripped)))))
        val audio = element(0xAE, uint(0xD7, 1) + uint(0x73C5, 1) + uint(0x83, 2) +
            element(0x86, "A_DTS".toByteArray()) + encoding)
        val block = ByteArrayOutputStream().apply {
            write(bytes(0x81, 0, 0, 0x80 or (lacing shl 1)))
            write(laceHeader)
            frames.forEach { write(it, stripped, it.size - stripped) }
        }
        return element(0x1A45DFA3, element(0x4282, "matroska".toByteArray())) +
            element(0x18538067, element(0x1549A966, uint(0x2AD7B1, 1_000_000)) + element(0x1654AE6B, audio) +
                element(0x1F43B675, uint(0xE7, 0) + element(0xA3, block.toByteArray())))
    }

    private fun element(id: Int, content: ByteArray): ByteArray {
        val idLength = (32 - Integer.numberOfLeadingZeros(id) + 7) / 8
        val size = content.size
        return ByteArray(idLength) { (id ushr (8 * (idLength - 1 - it))).toByte() } +
            bytes(0x10 or (size ushr 24), size ushr 16, size ushr 8, size) + content
    }

    private fun uint(id: Int, value: Int) = element(id, bytes(value ushr 24, value ushr 16, value ushr 8, value))

    private class Reader(private val data: ByteArray) : DataReader {
        private var position = 0

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (position == data.size) return C.RESULT_END_OF_INPUT
            val n = minOf(length, data.size - position, 700)
            data.copyInto(buffer, offset, position, position + n)
            position += n
            return n
        }
    }

    private class Output : ExtractorOutput {
        val audio = Samples()
        var mimeAtEndTracks: String? = null

        override fun track(id: Int, type: Int): TrackOutput = audio
        override fun endTracks() {
            mimeAtEndTracks = audio.format?.sampleMimeType
        }
        override fun seekMap(seekMap: SeekMap) = Unit
    }

    private class Samples : TrackOutput {
        var format: Format? = null
        val samples = mutableListOf<ByteArray>()
        private val pending = ByteArrayOutputStream()

        override fun format(format: Format) {
            this.format = format
        }

        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
            val buffer = ByteArray(length)
            val n = input.read(buffer, 0, length)
            if (n > 0) pending.write(buffer, 0, n)
            return n
        }

        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
            val buffer = ByteArray(length)
            data.readBytes(buffer, 0, length)
            pending.write(buffer)
        }

        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
            val all = pending.toByteArray()
            samples += all.copyOfRange(all.size - offset - size, all.size - offset)
        }
    }

    private companion object {
        const val NO_LACING = 0
        const val XIPH = 1
        const val FIXED = 2
        const val EBML = 3
        const val CORE_SIZE = 1024
        val EXTENSION = bytes(0x64, 0x58, 0x20, 0x25) + ByteArray(64)

        fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
    }
}
