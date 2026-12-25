package com.nuvio.tv.ui.screens.player.iec

internal object BurstClear {
    const val CHUNK_BYTES = 61440

    // Only ever read: every burst is cleared from it.
    private val zeros = ByteArray(CHUNK_BYTES)

    /** Zeroes all of [buffer] with block copies; ART runs ByteArray.fill one byte at a time. */
    fun clear(buffer: ByteArray) {
        var offset = 0
        while (offset < buffer.size) {
            val length = minOf(CHUNK_BYTES, buffer.size - offset)
            System.arraycopy(zeros, 0, buffer, offset, length)
            offset += length
        }
    }
}
