package com.nuvio.tv.livetv.tvheadend

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException

/** Packages HTSP elementary streams for Media3's existing MPEG-TS readers. */
internal class HtspTransportStream(description: List<*>) {
    private data class Track(val pid: Int, val type: Int, val streamId: Int, val video: Boolean,
        val descriptors: ByteArray, val initialization: ByteArray)

    private val tracks = buildMap {
        for (entry in description.take(32)) {
            val info = entry as? Map<*, *> ?: continue
            val index = info["index"] as? Long ?: continue
            val codec = info["type"] as? String ?: continue
            val type = when (codec) {
                "MPEG2VIDEO" -> 0x02
                "H264" -> 0x1b
                "HEVC" -> 0x24
                "MPEG2AUDIO", "MPEG1AUDIO" -> 0x03
                "AAC" -> 0x0f
                "AAC_LATM" -> 0x11
                "AC3", "EAC3", "DVBSUB" -> 0x06
                else -> continue
            }
            val video = type in setOf(0x02, 0x1b, 0x24)
            val language = (info["language"] as? String).orEmpty().takeIf { it.length == 3 } ?: "und"
            val languageBytes = language.toByteArray(Charsets.US_ASCII)
            val descriptors = when (codec) {
                "AC3" -> byteArrayOf(0x6a, 1, 0)
                "EAC3" -> byteArrayOf(0x7a, 1, 0)
                "DVBSUB" -> byteArrayOf(0x59, 8) + languageBytes + byteArrayOf(
                    (info["subtitling_type"] as? Long ?: 0x10).toByte(),
                    ((info["composition_id"] as? Long ?: 1) ushr 8).toByte(), (info["composition_id"] as? Long ?: 1).toByte(),
                    ((info["ancillary_id"] as? Long ?: 1) ushr 8).toByte(), (info["ancillary_id"] as? Long ?: 1).toByte()
                )
                else -> ByteArray(0)
            } + if (!video && codec != "DVBSUB") byteArrayOf(0x0a, 4) + languageBytes + byteArrayOf(0) else ByteArray(0)
            val metadata = (info["meta"] as? ByteArray).orEmptyBytes()
            val init = if (video && metadata.size >= 4 && metadata[0] == 0.toByte() && metadata[1] == 0.toByte()) metadata else ByteArray(0)
            val streamId = when { video -> 0xe0; type == 0x06 -> 0xbd; else -> 0xc0 + size.coerceAtMost(31) }
            put(index, Track(0x101 + size, type, streamId, video, descriptors, init))
        }
    }
    private val pcrTrack = tracks.values.firstOrNull { it.video } ?: tracks.values.firstOrNull {
        it.type != 0x06 || it.descriptors.firstOrNull() != 0x59.toByte()
    } ?: throw IOException("Tvheadend did not provide a supported audio or video track.")
    private val counters = IntArray(0x200)
    private var first: Long? = null
    private var lastTables = Long.MIN_VALUE
    private var lastPcr = Long.MIN_VALUE
    private var waitingForVideo = pcrTrack.video

    fun resyncAfterDrop() {
        lastTables = Long.MIN_VALUE
        lastPcr = Long.MIN_VALUE
        waitingForVideo = pcrTrack.video
    }

    fun packet(message: HtspMessage): ByteArray? {
        val track = tracks[message.number("stream")] ?: return null
        val data = message["payload"] as? ByteArray ?: return null
        val pts = message.number("pts") ?: message.number("dts") ?: return null
        val dts = message.number("dts") ?: pts
        val keyFrame = message.number("frametype") == 'I'.code.toLong()
        if (waitingForVideo) {
            if (!track.video || !keyFrame) return null
            waitingForVideo = false
        }
        val origin = first ?: minOf(pts, dts).also { first = it }
        fun ticks(value: Long): Long = ((value - origin).coerceAtLeast(0) * 9 / 100 + 90_000) and 0x1ffffffffL
        val presentation = ticks(pts)
        val decode = ticks(dts)
        val buffer = ByteArrayOutputStream(data.size + 512)
        if (lastTables == Long.MIN_VALUE || dts - lastTables >= 500_000) {
            tables(buffer)
            lastTables = dts
        }
        val writePcr = track == pcrTrack && (lastPcr == Long.MIN_VALUE || dts - lastPcr >= 40_000)
        if (writePcr) lastPcr = dts
        val payload = when {
            track.video && keyFrame && track.initialization.isNotEmpty() -> track.initialization + data
            track.descriptors.firstOrNull() == 0x59.toByte() && data.firstOrNull() != 0x20.toByte() -> byteArrayOf(0x20, 0) + data + byteArrayOf(0xff.toByte())
            else -> data
        }
        val headerSize = if (presentation == decode) 5 else 10
        val size = payload.size + headerSize + 3
        val pes = ByteArrayOutputStream(payload.size + 19)
        DataOutputStream(pes).apply {
            write(byteArrayOf(0, 0, 1))
            writeByte(track.streamId)
            writeShort(if (track.video || size > 65535) 0 else size)
            writeByte(0x84)
            writeByte(if (headerSize == 5) 0x80 else 0xc0)
            writeByte(headerSize)
            timestamp(if (headerSize == 5) 2 else 3, presentation)
            if (headerSize == 10) timestamp(1, decode)
            write(payload)
        }
        packets(buffer, track.pid, pes.toByteArray(), if (writePcr) decode else null, track.video && keyFrame)
        return buffer.toByteArray()
    }

    private fun tables(output: ByteArrayOutputStream) {
        val pat = byteArrayOf(0, 0xb0.toByte(), 13, 0, 1, 0xc1.toByte(), 0, 0, 0, 1, 0xe1.toByte(), 0)
        packets(output, 0, byteArrayOf(0) + pat + crc(pat))
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).apply {
            writeByte(2)
            writeShort(0xb000 or (13 + tracks.values.sumOf { 5 + it.descriptors.size }))
            writeShort(1)
            writeByte(0xc1)
            writeShort(0)
            writeShort(0xe000 or pcrTrack.pid)
            writeShort(0xf000)
            tracks.values.forEach {
                writeByte(it.type)
                writeShort(0xe000 or it.pid)
                writeShort(0xf000 or it.descriptors.size)
                write(it.descriptors)
            }
        }
        val pmt = bytes.toByteArray()
        packets(output, 0x100, byteArrayOf(0) + pmt + crc(pmt))
    }

    private fun packets(output: ByteArrayOutputStream, pid: Int, payload: ByteArray, pcr: Long? = null, key: Boolean = false) {
        var offset = 0
        while (offset < payload.size) {
            val firstPacket = offset == 0
            val clock = pcr.takeIf { firstPacket }
            val randomAccess = key && firstPacket
            val minimumAdaptation = when { clock != null -> 8; randomAccess -> 2; else -> 0 }
            val part = minOf(payload.size - offset, 184 - minimumAdaptation)
            val adaptation = 184 - part
            output.write(0x47)
            output.write((pid ushr 8) or if (firstPacket) 0x40 else 0)
            output.write(pid and 255)
            output.write((if (adaptation == 0) 0x10 else 0x30) or (counters[pid]++ and 15))
            if (adaptation > 0) {
                output.write(adaptation - 1)
                if (adaptation > 1) {
                    output.write((if (randomAccess) 0x40 else 0) or (if (clock != null) 0x10 else 0))
                    if (clock != null) {
                        for (shift in listOf(25, 17, 9, 1)) output.write((clock ushr shift).toInt())
                        output.write((((clock and 1) shl 7) or 0x7e).toInt())
                        output.write(0)
                    }
                    repeat(adaptation - 2 - if (clock != null) 6 else 0) { output.write(0xff) }
                }
            }
            output.write(payload, offset, part)
            offset += part
        }
    }

    private fun DataOutputStream.timestamp(prefix: Int, value: Long) {
        writeByte((prefix shl 4) or (((value ushr 30).toInt() and 7) shl 1) or 1)
        writeShort((((value ushr 15).toInt() and 0x7fff) shl 1) or 1)
        writeShort(((value.toInt() and 0x7fff) shl 1) or 1)
    }

    private fun crc(bytes: ByteArray): ByteArray {
        var crc = -1
        bytes.forEach { byte ->
            crc = crc xor ((byte.toInt() and 255) shl 24)
            repeat(8) { crc = (crc shl 1) xor if (crc < 0) 0x04c11db7 else 0 }
        }
        return ByteArray(4) { (crc ushr (24 - it * 8)).toByte() }
    }

    private fun ByteArray?.orEmptyBytes(): ByteArray = this ?: ByteArray(0)
}
