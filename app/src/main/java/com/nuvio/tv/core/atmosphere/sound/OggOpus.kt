package com.nuvio.tv.core.atmosphere.sound

import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.OpusUtil
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.ogg.OggExtractor
import java.io.ByteArrayOutputStream
import kotlin.math.min

/** What an Ogg Opus file says about itself: the frames to throw away in front and where the sound ends. */
class OggOpusInfo(val channels: Int, val preSkip: Int, val endGranule: Long) {
    /** The frames meant to be heard. */
    val frames: Long get() = (endGranule - preSkip).coerceAtLeast(0L)

    companion object {
        fun read(file: ByteArray): OggOpusInfo? {
            val head = indexOf(file, HEAD, 0, min(file.size, 512))
            if (head < 0 || head + 12 > file.size) return null
            val channels = file[head + 9].toInt() and 0xFF
            val preSkip = (file[head + 10].toInt() and 0xFF) or ((file[head + 11].toInt() and 0xFF) shl 8)
            var page = file.size - 27
            while (page >= 0) {
                if (file[page] == 'O'.code.toByte() && file[page + 1] == 'g'.code.toByte() &&
                    file[page + 2] == 'g'.code.toByte() && file[page + 3] == 'S'.code.toByte() && file[page + 4].toInt() == 0
                ) {
                    var granule = 0L
                    for (k in 7 downTo 0) granule = (granule shl 8) or (file[page + 6 + k].toLong() and 0xFF)
                    return if (granule > 0) OggOpusInfo(channels, preSkip, granule) else null
                }
                page--
            }
            return null
        }

        private val HEAD = "OpusHead".toByteArray(Charsets.US_ASCII)

        private fun indexOf(data: ByteArray, what: ByteArray, from: Int, until: Int): Int {
            var at = from
            while (at + what.size <= until) {
                var k = 0
                while (k < what.size && data[at + k] == what[k]) k++
                if (k == what.size) return at
                at++
            }
            return -1
        }

        /**
         * Which decoded frames to keep, as first frame and count. [decoded] is what the decoder gave back for
         * packets holding [packetFrames]; a decoder that did not drop the lead-in itself has it cut here, and the
         * padding after the last real frame goes too.
         */
        fun keep(decoded: Int, packetFrames: Int, preSkip: Int, endGranule: Long): Pair<Int, Int> {
            val first = (decoded - (packetFrames - preSkip)).coerceIn(0, min(preSkip, decoded))
            val wanted = (endGranule - preSkip).coerceAtLeast(0L)
            val count = min((decoded - first).toLong(), if (wanted > 0L) wanted else Long.MAX_VALUE).toInt()
            return first to count
        }
    }
}

/** The Opus packets of an Ogg file, read by Media3's own Ogg reader. */
class OggOpusPackets(val setup: List<ByteArray>, val channels: Int, val packets: List<ByteArray>) {
    val frames: Int
        get() = packets.sumOf { (OpusUtil.getPacketDurationUs(it) * OpusUtil.SAMPLE_RATE / C.MICROS_PER_SECOND).toInt() }

    companion object {
        fun read(file: ByteArray): OggOpusPackets? = runCatching {
            val source = object : DataReader {
                var at = 0
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    if (length == 0) return 0
                    if (at >= file.size) return C.RESULT_END_OF_INPUT
                    val n = min(length, file.size - at)
                    System.arraycopy(file, at, buffer, offset, n)
                    at += n
                    return n
                }
            }
            val collector = Collector()
            val extractor = OggExtractor()
            extractor.init(object : ExtractorOutput {
                override fun track(id: Int, type: Int): TrackOutput = collector
                override fun endTracks() = Unit
                override fun seekMap(seekMap: SeekMap) = Unit
            })
            val input = DefaultExtractorInput(source, 0L, C.LENGTH_UNSET.toLong())
            val position = PositionHolder()
            while (true) {
                val result = extractor.read(input, position)
                if (result == Extractor.RESULT_END_OF_INPUT) break
                if (result == Extractor.RESULT_SEEK) return@runCatching null
            }
            extractor.release()
            val format = collector.format ?: return@runCatching null
            if (format.sampleMimeType != "audio/opus" || format.initializationData.size < 3 || collector.packets.isEmpty()) {
                return@runCatching null
            }
            OggOpusPackets(format.initializationData, format.channelCount, collector.packets)
        }.getOrNull()
    }

    private class Collector : TrackOutput {
        var format: Format? = null
        val packets = ArrayList<ByteArray>()
        private val pending = ByteArrayOutputStream()

        override fun format(format: Format) {
            this.format = format
        }

        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
            val chunk = ByteArray(length)
            val n = input.read(chunk, 0, length)
            if (n == C.RESULT_END_OF_INPUT) {
                if (allowEndOfInput) return C.RESULT_END_OF_INPUT
                throw java.io.EOFException()
            }
            pending.write(chunk, 0, n)
            return n
        }

        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
            val chunk = ByteArray(length)
            data.readBytes(chunk, 0, length)
            pending.write(chunk, 0, length)
        }

        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
            val all = pending.toByteArray()
            pending.reset()
            val end = all.size - offset
            if (size > 0 && end - size >= 0) packets += all.copyOfRange(end - size, end)
            if (offset > 0) pending.write(all, end, offset)
        }
    }
}
