package com.nuvio.tv.ui.screens.player

import androidx.media3.common.C
import androidx.media3.extractor.Ac3Util
import java.nio.ByteBuffer

/**
 * The FFmpeg AC-3 transcode writes every full syncframe it has into one output buffer, so a large
 * source block (FLAC is often 4096 samples or more) arrives as several 1536-sample syncframes at
 * once. The sink counts one access unit per buffer unless told otherwise.
 */
internal class Ac3AccessUnits {
    private val header = ByteArray(HEADER_BYTES)

    /**
     * Counts whole plain AC-3 syncframes from the buffer's position to its limit. Anything else counts as
     * one, as the sink would have counted it: an E-AC-3 frame (a dependent substream belongs to the frame
     * before it), junk, or whole frames followed by a partial one.
     */
    fun count(buffer: ByteBuffer): Int {
        val end = buffer.limit()
        var offset = buffer.position()
        var frames = 0
        while (end - offset >= HEADER_BYTES) {
            if (buffer.get(offset) != 0x0B.toByte() || buffer.get(offset + 1) != 0x77.toByte()) break
            for (i in 0 until HEADER_BYTES) header[i] = buffer.get(offset + i)
            if ((header[5].toInt() and 0xFF) shr 3 > MAX_AC3_BSID) break
            val size = Ac3Util.parseAc3SyncframeSize(header)
            if (size == C.LENGTH_UNSET || size <= 0 || offset + size > end) break
            frames++
            offset += size
        }
        return if (frames > 1 && offset == end) frames else 1
    }

    private companion object {
        const val HEADER_BYTES = 6
        const val MAX_AC3_BSID = 8
    }
}
