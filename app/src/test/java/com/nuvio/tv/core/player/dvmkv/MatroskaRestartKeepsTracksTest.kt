package com.nuvio.tv.core.player.dvmkv

import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.text.SubtitleParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.EOFException

class MatroskaRestartKeepsTracksTest {

    @Test
    fun `a DTS-HD track stays DTS-HD when the film is read from the start again`() {
        val file = mkv()
        val extractor = MatroskaExtractor(SubtitleParser.Factory.UNSUPPORTED, 0, null)
        val output = RecordingOutput()
        extractor.init(output)
        readAll(extractor, file)
        val audio = output.track(AUDIO_TRACK)
        val firstPass = audio.sampleMimes.size
        assertTrue("first pass read no audio", firstPass > 0)
        assertTrue(audio.sampleMimes.toString(), audio.sampleMimes.all { it == MimeTypes.AUDIO_DTS_HD })

        extractor.seek(0L, 0L)
        readAll(extractor, file)

        assertTrue("second pass read no audio", audio.sampleMimes.size > firstPass)
        assertTrue(audio.sampleMimes.toString(), audio.sampleMimes.all { it == MimeTypes.AUDIO_DTS_HD })
        assertEquals(MimeTypes.AUDIO_DTS_HD, audio.format?.sampleMimeType)
    }

    private fun readAll(extractor: MatroskaExtractor, file: ByteArray) {
        var input = Input(file, 0)
        val holder = PositionHolder()
        var rounds = 0
        try {
            while (++rounds < 10_000) {
                when (extractor.read(input, holder)) {
                    Extractor.RESULT_SEEK -> input = Input(file, holder.position.toInt())
                    Extractor.RESULT_END_OF_INPUT -> return
                }
            }
        } catch (_: EOFException) {
        }
    }

    private class Input(private val data: ByteArray, start: Int) : ExtractorInput {
        private var cursor = start.toLong()
        private var peekPosition = cursor

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (cursor >= data.size) return C.RESULT_END_OF_INPUT
            val n = minOf(length.toLong(), data.size - cursor).toInt()
            System.arraycopy(data, cursor.toInt(), buffer, offset, n)
            cursor += n
            peekPosition = cursor
            return n
        }

        override fun readFully(target: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean): Boolean {
            if (length == 0) return true
            if (cursor >= data.size && allowEndOfInput) return false
            if (cursor + length > data.size) throw EOFException()
            System.arraycopy(data, cursor.toInt(), target, offset, length)
            cursor += length
            peekPosition = cursor
            return true
        }

        override fun readFully(target: ByteArray, offset: Int, length: Int) {
            readFully(target, offset, length, false)
        }

        override fun skip(length: Int): Int {
            if (cursor >= data.size) return C.RESULT_END_OF_INPUT
            val n = minOf(length.toLong(), data.size - cursor).toInt()
            cursor += n
            peekPosition = cursor
            return n
        }

        override fun skipFully(length: Int, allowEndOfInput: Boolean): Boolean {
            if (length == 0) return true
            if (cursor >= data.size && allowEndOfInput) return false
            if (cursor + length > data.size) throw EOFException()
            cursor += length
            peekPosition = cursor
            return true
        }

        override fun skipFully(length: Int) {
            skipFully(length, false)
        }

        override fun peek(target: ByteArray, offset: Int, length: Int): Int {
            if (peekPosition >= data.size) return C.RESULT_END_OF_INPUT
            val n = minOf(length.toLong(), data.size - peekPosition).toInt()
            System.arraycopy(data, peekPosition.toInt(), target, offset, n)
            peekPosition += n
            return n
        }

        override fun peekFully(target: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean): Boolean {
            if (length == 0) return true
            if (peekPosition >= data.size && allowEndOfInput) return false
            if (peekPosition + length > data.size) throw EOFException()
            System.arraycopy(data, peekPosition.toInt(), target, offset, length)
            peekPosition += length
            return true
        }

        override fun peekFully(target: ByteArray, offset: Int, length: Int) {
            peekFully(target, offset, length, false)
        }

        override fun advancePeekPosition(length: Int, allowEndOfInput: Boolean): Boolean {
            if (length == 0) return true
            if (peekPosition >= data.size && allowEndOfInput) return false
            if (peekPosition + length > data.size) throw EOFException()
            peekPosition += length
            return true
        }

        override fun advancePeekPosition(length: Int) {
            advancePeekPosition(length, false)
        }

        override fun resetPeekPosition() {
            peekPosition = cursor
        }

        override fun getPeekPosition(): Long = peekPosition

        override fun getPosition(): Long = cursor

        override fun getLength(): Long = data.size.toLong()

        override fun <E : Throwable> setRetryPosition(position: Long, e: E) {
            throw e
        }
    }

    private class RecordingOutput : ExtractorOutput {
        private val tracks = HashMap<Int, RecordingTrack>()
        var seekMap: SeekMap? = null

        fun track(id: Int): RecordingTrack = tracks.getOrPut(id) { RecordingTrack() }

        override fun track(id: Int, type: Int): TrackOutput = track(id)

        override fun endTracks() = Unit

        override fun seekMap(seekMap: SeekMap) {
            this.seekMap = seekMap
        }
    }

    private class RecordingTrack : TrackOutput {
        var format: Format? = null
        val sampleMimes = mutableListOf<String?>()
        private val scratch = ByteArray(4096)

        override fun format(format: Format) {
            this.format = format
        }

        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
            val n = input.read(scratch, 0, minOf(length, scratch.size))
            return if (n == C.RESULT_END_OF_INPUT && allowEndOfInput) C.RESULT_END_OF_INPUT else n
        }

        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
            data.skipBytes(length)
        }

        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
            sampleMimes += format?.sampleMimeType
        }
    }

    /** SeekHead naming the Cues, Info, Tracks (VP9 and A_DTS), two clusters, Cues at the end. */
    private fun mkv(): ByteArray {
        val header = element(0x1A45DFA3, uint(0x42F7, 1) + string(0x4282, "matroska") + uint(0x4285, 2))
        val info = element(0x1549A966, uint(0x2AD7B1, 1_000_000) + float(0x4489, DURATION_US / 1_000.0))
        val tracks = element(0x1654AE6B,
            element(0xAE, uint(0xD7, 1) + uint(0x73C5, 1) + uint(0x83, 1) + string(0x86, "V_VP9") +
                element(0xE0, uint(0xB0, 64) + uint(0xBA, 48))) +
                element(0xAE, uint(0xD7, AUDIO_TRACK.toLong()) + uint(0x73C5, 2) + uint(0x83, 2) + string(0x86, "A_DTS") +
                    element(0xE1, float(0xB5, 48_000.0) + uint(0x9F, 6))))
        fun cluster(timecodeMs: Long) = element(0x1F43B675, uint(0xE7, timecodeMs) +
            element(0xA3, byteArrayOf(0x81.toByte(), 0, 0, 0x80.toByte()) + ByteArray(600) { 7 }) +
            element(0xA3, byteArrayOf(0x82.toByte(), 0, 0, 0x80.toByte()) + dtsHdFrame()) +
            element(0xA3, byteArrayOf(0x82.toByte(), 0, 11, 0x80.toByte()) + dtsHdFrame()))
        // Enough DTS blocks for the early scan to finish its type check before the end of the file.
        val clusters = (0 until 4).map { cluster(it * DURATION_US / 4_000) }
        fun seekHead(cuesOffset: Long) = element(0x114D9B74,
            element(0x4DBB, element(0x53AB, byteArrayOf(0x1C, 0x53, 0xBB.toByte(), 0x6B)) + uint(0x53AC, cuesOffset, width = 8)))
        val headSize = seekHead(0).size + info.size + tracks.size
        var clusterAt = headSize.toLong()
        var cuePoints = ByteArray(0)
        for (i in clusters.indices) {
            cuePoints += element(0xBB, uint(0xB3, i * DURATION_US / 4_000) +
                element(0xB7, uint(0xF7, 1) + uint(0xF1, clusterAt)))
            clusterAt += clusters[i].size
        }
        val cues = element(0x1C53BB6B, cuePoints)
        val body = seekHead(clusterAt) + info + tracks + clusters.fold(ByteArray(0)) { all, c -> all + c } + cues
        return header + element(0x18538067, body)
    }

    /** A 96-byte DTS core frame (512 samples, 48 kHz) followed by an extension substream. */
    private fun dtsHdFrame(): ByteArray {
        val core = ByteArray(96)
        byteArrayOf(0x7F, 0xFE.toByte(), 0x80.toByte(), 0x01, 0xFC.toByte(), 0x3C, 0x05, 0xF0.toByte(), 0xB4.toByte())
            .copyInto(core)
        val extension = ByteArray(40)
        byteArrayOf(0x64, 0x58, 0x20, 0x25).copyInto(extension)
        return core + extension
    }

    private fun element(id: Int, content: ByteArray): ByteArray = idBytes(id) + sizeBytes(content.size.toLong()) + content

    private fun uint(id: Int, value: Long, width: Int = 0): ByteArray {
        val length = if (width > 0) width else maxOf(1, (64 - java.lang.Long.numberOfLeadingZeros(value) + 7) / 8)
        return element(id, ByteArray(length) { i -> (value ushr (8 * (length - 1 - i))).toByte() })
    }

    private fun float(id: Int, value: Double): ByteArray {
        val bits = java.lang.Double.doubleToLongBits(value)
        return element(id, ByteArray(8) { i -> (bits ushr (8 * (7 - i))).toByte() })
    }

    private fun string(id: Int, value: String) = element(id, value.toByteArray())

    private fun idBytes(id: Int): ByteArray {
        val length = when {
            id and 0xFF000000.toInt() != 0 -> 4
            id and 0xFF0000 != 0 -> 3
            id and 0xFF00 != 0 -> 2
            else -> 1
        }
        return ByteArray(length) { i -> (id ushr (8 * (length - 1 - i))).toByte() }
    }

    private fun sizeBytes(size: Long): ByteArray {
        var length = 1
        while (size >= (1L shl (7 * length)) - 1) length++
        val bytes = ByteArray(length) { i -> (size ushr (8 * (length - 1 - i))).toByte() }
        bytes[0] = (bytes[0].toInt() or (0x80 ushr (length - 1))).toByte()
        return bytes
    }

    private companion object {
        const val AUDIO_TRACK = 2
        const val DURATION_US = 20_000_000L
    }
}
