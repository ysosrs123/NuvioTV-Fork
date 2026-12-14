package com.nuvio.tv.data.repository

/**
 * The torrent engine's own log lines, with every info-hash, torrent and stream id, file or title name and peer or
 * tracker address swapped for a neutral label (torrent-1, stream-1, file-1, host-1), numbered in the order they first
 * appear in one read.
 */
internal object TorrentLogScrub {
    const val LINE_MAX_CHARS = 420
    private val TAGS = listOf("/NuvioP2PDiag", "/PlayerTorrent", "/TorrentService")
    private val ID_KEY = Regex("""\b(hash|torrent|stream)=([^\s,;]+)""")
    private val HEX_HASH = Regex("""(?<![\w-])(?=[0-9a-fA-F]*[a-fA-F])(?=[0-9a-fA-F]*\d)[0-9a-fA-F]{8,}(?![\w-])""")
    private val BASE32_HASH = Regex("""(?<![\w-])(?=[A-Za-z2-7]*[2-7])[A-Za-z2-7]{32}(?![\w-])""")
    private val QUOTED = Regex(""""[^"]{1,200}"|(?<!\w)'[^']{1,200}'(?!\w)""")
    private val NAME_TOKEN = Regex("""[^\s,;=]*[/\\.][^\s,;=]*""")
    private val EXTENSION = Regex("""\.[A-Za-z][A-Za-z0-9]{1,4}\)?:?$""")
    private val NUMBERS = Regex("""[\d.:()]+""")
    private val IPV4 = Regex("""(?<![\w.])((?:25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)(?:\.(?:25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)){3})(?::\d{1,5})?(?!\w|\.\d)""")
    private val IPV6 = Regex("""\[([0-9A-Fa-f]*:[0-9A-Fa-f:.]*)](?::\d{1,5})?""")
    private val LOOPBACK = setOf("127.0.0.1", "::1", "0.0.0.0", "::")
    private val LABEL = Regex("""(torrent|stream|file|host)-\d+""")
    private val CODE_ROOTS = setOf("java", "javax", "kotlin", "kotlinx", "android", "androidx", "com", "org", "net", "io", "dalvik", "libcore")

    fun isTorrentLine(line: String): Boolean = TAGS.any { it in line }

    fun apply(lines: List<String>): List<String> {
        val labels = Labels()
        return lines.map { scrub(it, labels) }
    }

    fun scrub(line: String, labels: Labels): String {
        val torrent = isTorrentLine(line)
        if (!torrent && "hash=" !in line) return line
        val split = line.indexOf("): ").let { if (it < 0) 0 else it + 3 }
        var body = line.substring(split)
        body = ID_KEY.replace(body) { match ->
            val (key, value) = match.destructured
            when {
                value == "none" || LABEL.matches(value) || (!torrent && key != "hash") -> match.value
                key == "stream" -> "stream=${labels.stream(value)}"
                else -> "$key=${labels.torrent(value)}"
            }
        }
        if (torrent) {
            body = IPV4.replace(body) { host(it, labels) }
            body = IPV6.replace(body) { host(it, labels) }
            body = HEX_HASH.replace(body) { labels.torrent(it.value) }
            body = BASE32_HASH.replace(body) { labels.torrent(it.value) }
            body = QUOTED.replace(body) { labels.file(it.value) }
            body = NAME_TOKEN.replace(body) { if (looksLikeName(it.value)) labels.file(it.value) else it.value }
        }
        return line.substring(0, split) + body
    }

    private fun host(match: MatchResult, labels: Labels): String {
        val address = match.groupValues[1].lowercase()
        return if (address in LOOPBACK) match.value else labels.host(address)
    }

    private fun looksLikeName(token: String): Boolean {
        if (token.startsWith("[") || NUMBERS.matches(token)) return false
        if ('/' in token || '\\' in token) return true
        if (token.substringBefore('.').lowercase() in CODE_ROOTS) return false
        return EXTENSION.containsMatchIn(token) || token.count { it == '.' } >= 2
    }

    class Labels {
        private val torrents = HashMap<String, String>()
        private val streams = HashMap<String, String>()
        private val files = HashMap<String, String>()
        private val hosts = HashMap<String, String>()

        fun torrent(id: String): String = torrents.getOrPut(id.lowercase().take(8)) { "torrent-${torrents.size + 1}" }
        fun stream(id: String): String = streams.getOrPut(id) { "stream-${streams.size + 1}" }
        fun file(name: String): String = files.getOrPut(name) { "file-${files.size + 1}" }
        fun host(address: String): String = hosts.getOrPut(address) { "host-${hosts.size + 1}" }
    }
}

/** One of Arc's own log lines as a report carries it; the engine's sample lines are longer and keep their last numbers. */
internal fun reportLogLine(line: String): String? =
    ReportText.eventLine(line, if (TorrentLogScrub.isTorrentLine(line)) TorrentLogScrub.LINE_MAX_CHARS else RECORDER_LINE_MAX_CHARS)

/**
 * One state line per torrent in [quietMs]: an engine that cannot read a piece can send hundreds of errors in a second,
 * and each line would push the start of the playback out of the report.
 */
internal class TorrentStateLineGate(private val quietMs: Long = QUIET_MS) {
    private var lastKey: String? = null
    private var lastAtMs: Long? = null

    @Synchronized
    fun take(torrentKey: String?, nowMs: Long): Boolean {
        val last = lastAtMs
        if (last != null && torrentKey == lastKey && nowMs - last in 0 until quietMs) return false
        lastKey = torrentKey
        lastAtMs = nowMs
        return true
    }

    companion object {
        const val QUIET_MS = 10_000L
    }
}

/** A start can fail before the engine gives the torrent an id, so the requested info hash stands in for it. */
internal fun torrentStateGateKey(torrentId: String?, infoHash: String): String =
    torrentId ?: infoHash.trim().lowercase()

/** What the engine knew when a torrent failed: counts and sizes only. A value it could not read shows as "?". */
internal fun torrentStateLine(
    fileCount: Int?,
    selectedFile: Int?,
    fileBytes: Long?,
    verifiedBytes: Long?,
    deliveredBytes: Long?,
    readyBytes: Long?,
    cacheUsedBytes: Long?,
    cacheProtectedBytes: Long?,
    cacheLimitBytes: Long?,
    cacheEvictions: Long?,
    cacheOverBudget: Boolean?,
    freeBytes: Long?,
    cacheFolder: Boolean? = null
): String {
    fun mb(bytes: Long?) = bytes?.takeIf { it >= 0L }?.let { (it shr 20).toString() } ?: "?"
    val place = when {
        fileCount == null || selectedFile == null || selectedFile !in 0 until fileCount -> "?"
        fileCount == 1 -> "only"
        selectedFile == 0 -> "first"
        selectedFile == fileCount - 1 -> "last"
        else -> "middle"
    }
    return "torrent_state files=${fileCount ?: "?"} selected=${selectedFile ?: "?"} ($place) fileMb=${mb(fileBytes)} " +
        "verifiedMb=${mb(verifiedBytes)} deliveredMb=${mb(deliveredBytes)} readyMb=${mb(readyBytes)} " +
        "cacheMb=${mb(cacheUsedBytes)} protectedMb=${mb(cacheProtectedBytes)} limitMb=${mb(cacheLimitBytes)} " +
        "evictions=${cacheEvictions ?: "?"} overBudget=${cacheOverBudget?.let { if (it) "yes" else "no" } ?: "?"} freeMb=${mb(freeBytes)}" +
        (cacheFolder?.let { " cacheFolder=${if (it) "yes" else "no"}" } ?: "")
}
