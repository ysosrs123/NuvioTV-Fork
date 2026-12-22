package com.nuvio.tv.core.player.thumbnail

/** Names, from a file's first bytes, a transport stream the thumbnails cannot index, for the log. */
internal object ThumbContainers {
    private const val SYNC = 0x47.toByte()

    /** "m2ts" for 192-byte Blu-ray packets, "MPEG-TS" for 188-byte ones, null for anything else. */
    fun describe(head: ByteArray): String? = when {
        syncsEvery(head, first = 4, packet = 192) -> "m2ts"
        syncsEvery(head, first = 0, packet = 188) -> "MPEG-TS"
        else -> null
    }

    private fun syncsEvery(head: ByteArray, first: Int, packet: Int): Boolean {
        var seen = 0
        var at = first
        while (at < head.size && seen < 8) {
            if (head[at] != SYNC) return false
            seen++
            at += packet
        }
        return seen >= 4
    }
}
