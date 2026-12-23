package com.nuvio.tv.core.debrid

import com.nuvio.tv.domain.model.Stream
import java.util.Locale

/**
 * Parses a file size out of free-text stream metadata. Addons like Torrentio
 * embed the size in the stream title (e.g. "👤 12 💾 1.81 GB ⚙️ TPB") instead
 * of providing a structured size field, so this is the last-resort fallback
 * for size display, filtering, and sorting.
 */
object StreamTextSizeParser {

    /** A size, not a speed such as "25 MB/s". */
    private val SIZE_REGEX = Regex(
        """(\d+(?:[.,]\d+)?)\s*([TGMK])i?B\b(?!\s*/\s*s(?:ec)?\b)""",
        RegexOption.IGNORE_CASE
    )

    private const val KILO = 1024.0
    private const val WHOLE_TORRENT_SHARE = 0.9

    /**
     * Canonical stream size resolution: structured fields first, free-text
     * parsing as last resort. Shared by formatting, filtering, and sorting so
     * the fallback chain cannot drift between call sites.
     */
    fun effectiveSizeBytes(stream: Stream): Long? =
        stream.clientResolve?.stream?.raw?.size
            ?: stream.behaviorHints?.videoSize
            ?: fileSizeInTorrent(stream.debridCacheStatus?.cachedSize, sizeBytesFromStreamText(stream))

    /**
     * The debrid service's size is the whole torrent's, for a season pack every episode together. A clearly smaller
     * size in the add-on's text is the file that plays; otherwise the service's exact number is kept.
     */
    private fun fileSizeInTorrent(torrentBytes: Long?, textBytes: Long?): Long? = when {
        torrentBytes == null || torrentBytes <= 0L -> textBytes
        textBytes != null && textBytes < torrentBytes * WHOLE_TORRENT_SHARE -> textBytes
        else -> torrentBytes
    }

    fun sizeBytesFromText(text: String?): Long? {
        if (text.isNullOrBlank()) return null
        val match = SIZE_REGEX.find(text) ?: return null
        val value = match.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        val multiplier = when (match.groupValues[2].uppercase(Locale.ROOT)) {
            "T" -> KILO * KILO * KILO * KILO
            "G" -> KILO * KILO * KILO
            "M" -> KILO * KILO
            "K" -> KILO
            else -> return null
        }
        return (value * multiplier).toLong().takeIf { it > 0L }
    }

    fun sizeBytesFromStreamText(stream: Stream): Long? =
        sizeBytesFromText(stream.description)
            ?: sizeBytesFromText(stream.title)
            ?: sizeBytesFromText(stream.name)

    /**
     * True when the stream's own text gives [bytes] in units of 1000 (58.2 GB for 58.2 billion bytes), so a
     * size badge next to it should count the same way. The text is read as rounded to its last digit; when it
     * reads right both ways the closer one wins, and a size that reads right in units of 1024 keeps the badge
     * as it is.
     */
    fun writesDecimalSize(stream: Stream, bytes: Long): Boolean {
        if (bytes <= 0L) return false
        var decimal = false
        for (text in listOfNotNull(stream.description, stream.title, stream.name)) {
            for (match in SIZE_REGEX.findAll(text)) {
                if (match.value.contains("ib", ignoreCase = true)) return false
                val written = match.groupValues[1].replace(',', '.')
                val value = written.toDoubleOrNull() ?: continue
                val power = when (match.groupValues[2].uppercase(Locale.ROOT)) {
                    "T" -> 4
                    "G" -> 3
                    "M" -> 2
                    "K" -> 1
                    else -> continue
                }
                val decimals = written.substringAfter('.', "").length
                val tolerance = 0.5 * Math.pow(10.0, -decimals.toDouble()) + 1e-9
                val offThousands = Math.abs(bytes / Math.pow(1000.0, power.toDouble()) - value)
                val offKibi = Math.abs(bytes / Math.pow(KILO, power.toDouble()) - value)
                if (offKibi <= tolerance && offKibi <= offThousands) return false
                if (offThousands <= tolerance) decimal = true
            }
        }
        return decimal
    }
}
