package com.nuvio.tv.ui.screens.player.iec

import java.nio.ByteBuffer
import java.nio.ByteOrder

internal enum class DtsHdPackResult { PACKED, PACKED_CORE_ONLY, DROPPED }

internal object Iec61937Packer {
    const val PREAMBLE1: Short = 0xF872.toShort()
    const val PREAMBLE2: Short = 0x4E1F
    const val TYPE_AC3 = 0x01
    const val TYPE_PAUSE = 0x03
    const val TYPE_DTS1 = 0x0B
    const val TYPE_DTS2 = 0x0C
    const val TYPE_DTS3 = 0x0D
    const val TYPE_DTSHD = 0x11
    const val TYPE_EAC3 = 0x15
    const val TYPE_TRUEHD = 0x16
    const val DATA_OFFSET = 8
    const val TRUEHD_IEC_SIZE = 61440
    const val TRUEHD_LENGTH_FIELD = 61424
    const val DTSHD_START_CODE_SIZE = 12
    const val TRUEHD_PAUSE_REP_PERIOD = 4
    const val DTS_PAUSE_REP_PERIOD = 3
    const val AC3_PAUSE_REP_PERIOD = 3
    const val EAC3_PAUSE_REP_PERIOD = 4
    const val AC3_BURST_BYTES = 1536 * 4
    const val EAC3_BURST_BYTES = 6144 * 4

    private val dtsHdStartCode = byteArrayOf(
        0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0xFE.toByte(), 0xFE.toByte()
    )

    fun packTrueHd(matFrame: ByteArray): ByteArray {
        require(matFrame.size == TRUEHD_IEC_SIZE) {
            "MAT frame must be $TRUEHD_IEC_SIZE bytes, was ${matFrame.size}"
        }
        return packTrueHdInPlace(matFrame.copyOf())
    }

    fun packTrueHdInPlace(matFrame: ByteArray): ByteArray {
        require(matFrame.size == TRUEHD_IEC_SIZE) {
            "MAT frame must be $TRUEHD_IEC_SIZE bytes, was ${matFrame.size}"
        }
        val header = ByteBuffer.wrap(matFrame).order(ByteOrder.LITTLE_ENDIAN)
        header.putShort(0, PREAMBLE1)
        header.putShort(2, PREAMBLE2)
        header.putShort(4, TYPE_TRUEHD.toShort())
        header.putShort(6, TRUEHD_LENGTH_FIELD.toShort())
        swapEndian16(matFrame, DATA_OFFSET, matFrame.size - DATA_OFFSET)
        return matFrame
    }

    fun packDtsHd(accessUnit: ByteArray, iecPeriod: Int): ByteArray {
        val out = ByteArray(iecPeriod shl 2)
        packDtsHdInto(ByteBuffer.wrap(accessUnit), iecPeriod, out)
        return out
    }

    fun packDtsHdInto(accessUnit: ByteBuffer, iecPeriod: Int, out: ByteArray) {
        val burstSize = iecPeriod shl 2
        require(out.size == burstSize) {
            "DTS-HD burst must be $burstSize bytes, was ${out.size}"
        }
        BurstClear.clear(out)
        val accessUnitSize = accessUnit.remaining()
        val wrappedSize = DTSHD_START_CODE_SIZE + accessUnitSize

        val subtype = dtsHdBurstSubtype(iecPeriod)
        val header = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        header.putShort(0, PREAMBLE1)
        header.putShort(2, PREAMBLE2)
        header.putShort(4, (TYPE_DTSHD or (subtype shl 8)).toShort())
        val length = ((wrappedSize + 0x17) and 0xFFFFFFF0.toInt()) - 0x08
        header.putShort(6, length.toShort())
        val payloadBytes = wrappedSize + (wrappedSize and 1)
        val copy = payloadBytes.coerceAtMost(burstSize - DATA_OFFSET)
        val wrappedCopy = copy.coerceAtMost(wrappedSize)
        System.arraycopy(
            dtsHdStartCode, 0, out, DATA_OFFSET, wrappedCopy.coerceAtMost(dtsHdStartCode.size)
        )
        if (wrappedCopy > 10) out[DATA_OFFSET + 10] = ((accessUnitSize shr 8) and 0xFF).toByte()
        if (wrappedCopy > 11) out[DATA_OFFSET + 11] = (accessUnitSize and 0xFF).toByte()
        val accessUnitCopy = (wrappedCopy - DTSHD_START_CODE_SIZE).coerceAtLeast(0)
        accessUnit.get(out, DATA_OFFSET + DTSHD_START_CODE_SIZE, accessUnitCopy)
        accessUnit.position(accessUnit.limit())
        swapEndian16(out, DATA_OFFSET, copy)
    }

    /**
     * Packs a DTS-HD unit only when it fits the burst. A unit too big for it goes as its DTS core alone, when it starts
     * with a big-endian core that fits; otherwise it is dropped and [out] is left untouched.
     */
    fun packDtsHdCheckedInto(accessUnit: ByteBuffer, iecPeriod: Int, out: ByteArray): DtsHdPackResult {
        val maxBytes = dtsHdMaxAccessUnitBytes(iecPeriod)
        val size = accessUnit.remaining()
        if (size <= maxBytes) {
            packDtsHdInto(accessUnit, iecPeriod, out)
            return DtsHdPackResult.PACKED
        }
        val coreSize = dtsCoreFrameSize(accessUnit)
        if (coreSize > 0 && coreSize <= maxBytes && coreSize <= size) {
            val core = accessUnit.duplicate()
            core.limit(core.position() + coreSize)
            packDtsHdInto(core, iecPeriod, out)
            accessUnit.position(accessUnit.limit())
            return DtsHdPackResult.PACKED_CORE_ONLY
        }
        accessUnit.position(accessUnit.limit())
        return DtsHdPackResult.DROPPED
    }

    /** Fills [out] with an IEC 61937 pause burst for a gap of [gapSamples] at the stream's own rate; the receiver keeps the format. */
    fun packPauseInto(out: ByteArray, gapSamples: Int) {
        BurstClear.clear(out)
        if (out.size < DATA_OFFSET + 4) return
        val header = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        header.putShort(0, PREAMBLE1)
        header.putShort(2, PREAMBLE2)
        header.putShort(4, TYPE_PAUSE.toShort())
        header.putShort(6, PAUSE_LENGTH_BITS.toShort())
        header.putShort(DATA_OFFSET, gapSamples.coerceIn(0, 0xFFFF).toShort())
    }

    /** A TrueHD-sized carrier of pause bursts; a receiver keeps its TrueHD or Atmos mode through it. */
    fun packTrueHdPauseFrame(carrierFrameBytes: Int, carrierSampleRate: Int, encodedSampleRate: Int): ByteArray =
        packPauseFrame(TRUEHD_IEC_SIZE, carrierFrameBytes, TRUEHD_PAUSE_REP_PERIOD, carrierSampleRate, encodedSampleRate)

    /**
     * [size] bytes of IEC 61937 pause bursts, one every [repPeriod] carrier frames, each standing for its own period of
     * the gap (at least one sample), the way Kodi fills a pause.
     */
    fun packPauseFrame(
        size: Int,
        carrierFrameBytes: Int,
        repPeriod: Int,
        carrierSampleRate: Int,
        encodedSampleRate: Int
    ): ByteArray {
        val out = ByteArray(size)
        val periodBytes = repPeriod * carrierFrameBytes
        if (periodBytes < DATA_OFFSET + 4 || carrierSampleRate <= 0 || encodedSampleRate <= 0) return out
        val gap = (repPeriod.toLong() * encodedSampleRate / carrierSampleRate).toInt().coerceAtLeast(1)
        val period = ByteArray(periodBytes)
        packPauseInto(period, gap)
        var offset = 0
        while (offset + periodBytes <= out.size) {
            System.arraycopy(period, 0, out, offset, periodBytes)
            offset += periodBytes
        }
        return out
    }

    /** One AC-3 frame in a stereo burst at the stream's own rate; the length goes in bits. False when it does not fit. */
    fun packAc3Into(data: ByteArray, offset: Int, size: Int, bsmod: Int, out: ByteArray): Boolean =
        packDolbyInto(data, offset, size, TYPE_AC3 or ((bsmod and 0x07) shl 8), size shl 3, AC3_BURST_BYTES, out)

    /** E-AC-3 frames that add up to six audio blocks, in a stereo burst at four times the stream's rate; the length goes in bytes. */
    fun packEac3Into(data: ByteArray, offset: Int, size: Int, out: ByteArray): Boolean =
        packDolbyInto(data, offset, size, TYPE_EAC3, size, EAC3_BURST_BYTES, out)

    private fun packDolbyInto(
        data: ByteArray,
        offset: Int,
        size: Int,
        type: Int,
        length: Int,
        burstBytes: Int,
        out: ByteArray
    ): Boolean {
        require(out.size == burstBytes) { "Dolby burst must be $burstBytes bytes, was ${out.size}" }
        if (size <= 0 || size > burstBytes - DATA_OFFSET || offset < 0 || offset + size > data.size) return false
        BurstClear.clear(out)
        val header = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        header.putShort(0, PREAMBLE1)
        header.putShort(2, PREAMBLE2)
        header.putShort(4, type.toShort())
        header.putShort(6, length.toShort())
        System.arraycopy(data, offset, out, DATA_OFFSET, size)
        swapEndian16(out, DATA_OFFSET, size + (size and 1))
        return true
    }

    /** Size of the big-endian DTS core frame the buffer starts with, 0 when it does not start with one. */
    fun dtsCoreFrameSize(data: ByteBuffer): Int {
        val position = data.position()
        if (data.limit() - position < 8 || bigEndianWordAt(data, position) != DTS_CORE_SYNC) return 0
        val b5 = data.get(position + 5).toInt() and 0xFF
        val b6 = data.get(position + 6).toInt() and 0xFF
        val b7 = data.get(position + 7).toInt() and 0xFF
        val size = (((b5 and 0x03) shl 12) or (b6 shl 4) or (b7 ushr 4)) + 1
        return if (size >= DTS_CORE_MIN_FRAME_BYTES) size else 0
    }

    /** Burst size in bytes for a plain DTS frame of this many samples, 0 when IEC 61937 has no burst type for it. */
    fun dtsCoreBurstBytes(sampleCount: Int): Int = if (dtsCoreBurstType(sampleCount) != null) sampleCount shl 2 else 0

    fun dtsCoreBurstType(sampleCount: Int): Int? = when (sampleCount) {
        512 -> TYPE_DTS1
        1024 -> TYPE_DTS2
        2048 -> TYPE_DTS3
        else -> null
    }

    /**
     * Packs one plain DTS frame into a stereo IEC 61937 burst. A frame that fills the burst exactly goes without a
     * header, as in IEC 61937-5. False when the frame does not fit, or the sample count has no burst type.
     */
    fun packDtsCoreInto(frame: ByteBuffer, sampleCount: Int, littleEndian: Boolean, out: ByteArray): Boolean {
        val type = dtsCoreBurstType(sampleCount) ?: return false
        val burstSize = sampleCount shl 2
        require(out.size == burstSize) {
            "DTS burst must be $burstSize bytes, was ${out.size}"
        }
        val size = frame.remaining()
        val dataStart = when {
            size == burstSize -> 0
            size <= burstSize - DATA_OFFSET -> DATA_OFFSET
            else -> return false
        }
        BurstClear.clear(out)
        if (dataStart == DATA_OFFSET) {
            val header = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
            header.putShort(0, PREAMBLE1)
            header.putShort(2, PREAMBLE2)
            header.putShort(4, type.toShort())
            header.putShort(6, (size shl 3).toShort())
        }
        frame.get(out, dataStart, size)
        if (!littleEndian) swapEndian16(out, dataStart, size + (size and 1))
        return true
    }

    fun dtsHdIecPeriod(channelCount: Int, coreSampleCount: Int): Int {
        val samples = if (coreSampleCount > 0) coreSampleCount else 512
        return if (channelCount > 2) samples * 16 else samples * 4
    }

    fun dtsHdChannelMask(channelCount: Int): Int {
        return if (channelCount > 2) 8 else 2
    }

    /** The largest DTS-HD unit a burst of [iecPeriod] frames carries whole. */
    fun dtsHdMaxAccessUnitBytes(iecPeriod: Int): Int =
        ((iecPeriod shl 2) - DATA_OFFSET - DTSHD_START_CODE_SIZE).coerceAtLeast(0)

    /**
     * The HDMI carrier a DTS-HD unit needs, from the first component of its extension substream:
     * lossless takes 8 channels, High Resolution and Express take 2. A unit larger than
     * [maxTwoChannelBytes] takes 8 whatever the scan finds. Null when the unit does not say.
     */
    fun dtsHdCarrierChannels(accessUnit: ByteBuffer, maxTwoChannelBytes: Int = Int.MAX_VALUE): Int? {
        if (accessUnit.remaining() > maxTwoChannelBytes) return 8
        val end = accessUnit.limit()
        var carrier: Int? = null
        var i = accessUnit.position()
        while (i + DTS_EXSS_MIN_SIZE <= end) {
            if (accessUnit.get(i) == DTS_EXSS_FIRST_BYTE && bigEndianWordAt(accessUnit, i) == DTS_EXSS_SYNC) {
                val component = i + dtsExssHeaderSize(accessUnit, i)
                if (component + 4 <= end) {
                    when (bigEndianWordAt(accessUnit, component)) {
                        DTS_XLL_SYNC -> return 8
                        DTS_LBR_SYNC, DTS_XBR_SYNC, DTS_XXCH_SYNC, DTS_X96_SYNC, DTS_XCH_SYNC -> carrier = 2
                    }
                }
            }
            i++
        }
        return carrier
    }

    private fun dtsExssHeaderSize(data: ByteBuffer, exss: Int): Int {
        val bits = ((data.get(exss + 5).toInt() and 0xFF) shl 16) or
            ((data.get(exss + 6).toInt() and 0xFF) shl 8) or
            (data.get(exss + 7).toInt() and 0xFF)
        val wideSizeFields = bits and (1 shl 21) != 0
        return (if (wideSizeFields) (bits shr 9) and 0xFFF else (bits shr 13) and 0xFF) + 1
    }

    private fun bigEndianWordAt(data: ByteBuffer, index: Int): Int =
        ((data.get(index).toInt() and 0xFF) shl 24) or
            ((data.get(index + 1).toInt() and 0xFF) shl 16) or
            ((data.get(index + 2).toInt() and 0xFF) shl 8) or
            (data.get(index + 3).toInt() and 0xFF)

    fun dtsHdBurstSubtype(iecPeriod: Int): Int = when (iecPeriod) {
        512 -> 0
        1024 -> 1
        2048 -> 2
        4096 -> 3
        8192 -> 4
        16384 -> 5
        32768 -> 6
        65536 -> 7
        else -> 4
    }

    // A plain loop: ByteBuffer.getLong/putLong on a wrapped array runs byte by byte on ART and cost far more.
    private fun swapEndian16(data: ByteArray, offset: Int, length: Int) {
        val end = (offset + (length and 0x7FFFFFFE)).coerceAtMost(data.size)
        var i = offset
        while (i + 1 < end) {
            val tmp = data[i]
            data[i] = data[i + 1]
            data[i + 1] = tmp
            i += 2
        }
    }

    private const val PAUSE_LENGTH_BITS = 32
    private const val DTS_CORE_SYNC = 0x7FFE8001
    private const val DTS_CORE_MIN_FRAME_BYTES = 96
    private const val DTS_EXSS_MIN_SIZE = 8
    private const val DTS_EXSS_FIRST_BYTE: Byte = 0x64
    private const val DTS_EXSS_SYNC = 0x64582025
    private const val DTS_XLL_SYNC = 0x41A29547
    private const val DTS_LBR_SYNC = 0x0A801921
    private const val DTS_XBR_SYNC = 0x655E315E
    private const val DTS_XXCH_SYNC = 0x47004A03
    private const val DTS_X96_SYNC = 0x1D95F262
    private const val DTS_XCH_SYNC = 0x5A5A5A5A
}
