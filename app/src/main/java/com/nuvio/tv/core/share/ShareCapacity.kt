package com.nuvio.tv.core.share

enum class ShareConnection { ETHERNET, WIFI_6, WIFI_5, WIFI_WEAK }

enum class ShareVerdict { FINE, BORDERLINE, TOO_MUCH }

/** What sharing a film asks of the box's own connection, against what that connection really carries. */
object ShareCapacity {
    private const val BORDERLINE_SHARE = 0.6
    private const val TOO_MUCH_SHARE = 0.9

    /** Planning numbers for practice, not what the label says. */
    fun usableBps(connection: ShareConnection): Long = when (connection) {
        ShareConnection.ETHERNET -> 900_000_000L
        ShareConnection.WIFI_6 -> 200_000_000L
        ShareConnection.WIFI_5 -> 100_000_000L
        ShareConnection.WIFI_WEAK -> 40_000_000L
    }

    fun classify(wired: Boolean, linkSpeedMbps: Int?, frequencyMhz: Int?): ShareConnection = when {
        wired -> ShareConnection.ETHERNET
        linkSpeedMbps == null -> ShareConnection.WIFI_5
        linkSpeedMbps < 150 || (frequencyMhz != null && frequencyMhz < 3000) -> ShareConnection.WIFI_WEAK
        linkSpeedMbps >= 600 -> ShareConnection.WIFI_6
        else -> ShareConnection.WIFI_5
    }

    /** The shared film comes in once and goes out once; the TV's own film uses the same connection. */
    fun load(sharedBps: Long, tvPlayingBps: Long): Long = 2 * sharedBps.coerceAtLeast(0) + tvPlayingBps.coerceAtLeast(0)

    fun verdict(sharedBps: Long, tvPlayingBps: Long, connection: ShareConnection): ShareVerdict {
        val share = load(sharedBps, tvPlayingBps).toDouble() / usableBps(connection)
        return when {
            share >= TOO_MUCH_SHARE -> ShareVerdict.TOO_MUCH
            share >= BORDERLINE_SHARE -> ShareVerdict.BORDERLINE
            else -> ShareVerdict.FINE
        }
    }

    fun bitrate(sizeBytes: Long?, durationMillis: Long?): Long? {
        if (sizeBytes == null || durationMillis == null || sizeBytes <= 0 || durationMillis <= 0) return null
        return (sizeBytes.toDouble() * 8_000 / durationMillis).toLong()
    }

    /** True when the connection may not carry the film to another device while the TV plays it too. */
    fun strained(sizeBytes: Long?, durationMillis: Long?, connection: ShareConnection): Boolean {
        val bps = bitrate(sizeBytes, durationMillis) ?: return false
        return verdict(bps, bps, connection) != ShareVerdict.FINE
    }
}
