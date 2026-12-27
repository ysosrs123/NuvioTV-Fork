package com.nuvio.tv.core.share

import java.util.Locale

/**
 * Tells one plain file from a playlist or a page. A playlist names the source's own addresses, so nothing of it may
 * reach another device, whatever the link's name or type says.
 */
internal object ShareContent {
    /** How much of a file's start is looked at, and how much of it is enough. */
    const val LOOK_BYTES = 1024L
    const val ENOUGH_BYTES = 512
    private val LISTS = listOf("mpegurl", "dash+xml", "sstr+xml", "text/html", "xhtml")
    private val PACKED = setOf("gzip", "x-gzip", "br", "deflate", "zstd", "compress")

    fun typeIsFile(type: String?, encoding: String?): Boolean =
        LISTS.none { type.orEmpty().contains(it, ignoreCase = true) } &&
            encoding.orEmpty().split(',').none { it.trim().lowercase(Locale.ROOT) in PACKED }

    /** A film has a zero byte within its first [LOOK_BYTES], whatever it starts with; a playlist or page has none. */
    fun startIsFile(start: ByteArray): Boolean {
        if (start.any { it == 0.toByte() }) return true
        val text = String(start, Charsets.ISO_8859_1).removePrefix("\u00EF\u00BB\u00BF").trimStart(' ', '\t', '\r', '\n')
        return text.firstOrNull() !in setOf('<', '{', '[') && !text.startsWith("#EXT", ignoreCase = true)
    }
}
