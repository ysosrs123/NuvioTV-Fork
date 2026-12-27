package com.nuvio.tv.ui.screens.player.iec

/**
 * Cuts AC-3 and E-AC-3 into IEC 61937 bursts for the own track. AC-3 goes one frame per burst. E-AC-3 collects frames
 * until the first independent substream has six audio blocks, as Kodi and FFmpeg send it; dependent substreams (7.1)
 * and the Atmos data stay with their frame. A group goes out when the next one starts, so a dependent substream that
 * comes in the next buffer still joins it.
 *
 * Not thread safe: the sink feeds it on the playback thread.
 */
internal class DolbyIecBursts(val eac3: Boolean, private val followLayout: Boolean = false) {
    val burstBytes: Int = if (eac3) Iec61937Packer.EAC3_BURST_BYTES else Iec61937Packer.AC3_BURST_BYTES
    val pauseRepPeriod: Int = if (eac3) Iec61937Packer.EAC3_PAUSE_REP_PERIOD else Iec61937Packer.AC3_PAUSE_REP_PERIOD
    private val group = ByteArray(if (eac3) burstBytes - Iec61937Packer.DATA_OFFSET else 0)
    private var groupBytes = 0
    private var groupBlocks = 0
    @Volatile
    private var groupLayout = DolbyLayout.UNKNOWN

    /** The layout of the last whole burst, read by the keep-alive thread; [DolbyLayout.UNKNOWN] unless followed. */
    @Volatile
    var layout: DolbyLayout = DolbyLayout.UNKNOWN
        private set

    /** Before the first whole burst: what the frames collected so far say. */
    val layoutSoFar: DolbyLayout get() = layout.takeIf { it != DolbyLayout.UNKNOWN } ?: groupLayout

    /**
     * Takes the whole syncframes in [data] from [start] to [end]. Each finished burst is packed into an array from
     * [acquire] and passed to [emit], with true when none of this call's data is in it. Null when everything went in,
     * otherwise why the stream cannot go out this way.
     */
    fun feed(
        data: ByteArray,
        start: Int,
        end: Int,
        acquire: (Int) -> ByteArray,
        emit: (ByteArray, Boolean) -> Unit
    ): String? {
        var at = start
        var fedThisCall = false
        while (at < end) {
            val size = syncframeSize(data, at, end - at)
            if (size <= 0) return "unparsed at=${at - start} left=${end - at}"
            if (at + size > end) return "partial size=$size left=${end - at}"
            if (!eac3) {
                if (isEac3Frame(data, at)) return "eac3_in_ac3"
                val burst = acquire(burstBytes)
                if (!Iec61937Packer.packAc3Into(data, at, size, data[at + 5].toInt() and 0x07, burst)) {
                    return "too_big size=$size"
                }
                if (followLayout) layout = DolbyLayout.of(data, at, size)
                emit(burst, false)
            } else {
                val blocks = countedBlocks(data, at)
                if (blocks > 0 && groupBlocks >= BLOCKS_PER_BURST) {
                    val burst = takeGroup(acquire) ?: return "too_big group=$groupBytes"
                    layout = groupLayout
                    emit(burst, !fedThisCall)
                }
                if (blocks > 0 || groupBytes > 0) {
                    if (groupBytes + size > group.size) return "too_big group=$groupBytes size=$size"
                    System.arraycopy(data, at, group, groupBytes, size)
                    groupBytes += size
                    groupBlocks += blocks
                    if (followLayout) groupLayout = if (blocks > 0) DolbyLayout.of(data, at, size) else DolbyLayout.EXTENDED
                    fedThisCall = true
                }
            }
            at += size
        }
        return null
    }

    /** The frames collected so far as one burst, for the end of the stream; null with nothing collected. */
    fun takeGroup(acquire: (Int) -> ByteArray): ByteArray? {
        if (groupBytes == 0) return null
        val burst = acquire(burstBytes)
        val packed = Iec61937Packer.packEac3Into(group, 0, groupBytes, burst)
        groupBytes = 0
        groupBlocks = 0
        return if (packed) burst else null
    }

    fun reset() {
        groupBytes = 0
        groupBlocks = 0
    }

    companion object {
        const val SAMPLE_RATE = 48_000
        const val BLOCKS_PER_BURST = 6
        private val AC3_KBPS = intArrayOf(32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384, 448, 512, 576, 640)
        private val EAC3_BLOCKS = intArrayOf(1, 2, 3, 6)

        fun isEac3Frame(data: ByteArray, at: Int): Boolean = ((data[at + 5].toInt() and 0xFF) ushr 3) > 10

        /** Bytes in the 48 kHz AC-3 or E-AC-3 syncframe at [at]; 0 when there is none, or it is at another rate. */
        fun syncframeSize(data: ByteArray, at: Int, available: Int): Int {
            if (available < 6 || data[at] != SYNC0 || data[at + 1] != SYNC1) return 0
            val b4 = data[at + 4].toInt() and 0xFF
            if (b4 ushr 6 != 0) return 0
            if (isEac3Frame(data, at)) {
                return ((((data[at + 2].toInt() and 0x07) shl 8) or (data[at + 3].toInt() and 0xFF)) + 1) * 2
            }
            val frmsizecod = b4 and 0x3F
            return if (frmsizecod < AC3_KBPS.size * 2) AC3_KBPS[frmsizecod / 2] * 4 else 0
        }

        /** Audio blocks the frame adds to a burst: only the first independent substream counts; AC-3 has six. */
        fun countedBlocks(data: ByteArray, at: Int): Int {
            if (!isEac3Frame(data, at)) return BLOCKS_PER_BURST
            val b2 = data[at + 2].toInt() and 0xFF
            val dependent = b2 ushr 6 == 1
            val substream = (b2 ushr 3) and 0x07
            if (dependent || substream != 0) return 0
            return EAC3_BLOCKS[((data[at + 4].toInt() and 0xFF) ushr 4) and 0x03]
        }

        fun carries(mimeType: String?): Boolean =
            mimeType == androidx.media3.common.MimeTypes.AUDIO_AC3 ||
                mimeType == androidx.media3.common.MimeTypes.AUDIO_E_AC3 ||
                mimeType == androidx.media3.common.MimeTypes.AUDIO_E_AC3_JOC

        private const val SYNC0: Byte = 0x0B
        private const val SYNC1: Byte = 0x77
    }
}
