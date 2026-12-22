package com.nuvio.tv.data.repository

/** What each subtitle add-on was asked and what it answered, kept for the next playback report. */
object AddonSubtitleTrace {
    internal const val MAX_LINES = 24
    private const val MAX_PATH_CHARS = 320
    private const val PREFIX = "ADDON_SUBS"
    private val lines = ArrayDeque<String>()

    fun note(line: String) {
        synchronized(lines) {
            if (lines.size >= MAX_LINES) lines.removeFirst()
            lines.addLast(line)
        }
    }

    fun drain(): List<String> = synchronized(lines) {
        lines.toList().also { lines.clear() }
    }

    fun skipped(addonName: String, type: String, id: String, types: List<String>, prefixes: List<String>?): String =
        "$PREFIX skip addon=$addonName asked=$type/$id types=$types idPrefixes=${prefixes.orEmpty()}"

    fun noAddons(enabledCount: Int, type: String, id: String): String =
        "$PREFIX none enabled=$enabledCount asked=$type/$id"

    fun answered(addonName: String, items: Int, kept: Int, ms: Long, path: String, exact: Int = 0): String =
        "$PREFIX addon=$addonName result=ok items=$items kept=$kept exact=$exact ms=$ms path=${shortPath(path)}"

    fun failed(addonName: String, result: String, ms: Long, path: String): String =
        "$PREFIX addon=$addonName result=$result ms=$ms path=${shortPath(path)}"

    fun timedOut(addonName: String, ms: Long): String =
        "$PREFIX addon=$addonName result=timeout ms=$ms"

    fun off(): String = "$PREFIX off"

    private fun shortPath(path: String): String =
        if (path.length > MAX_PATH_CHARS) path.take(MAX_PATH_CHARS) + "..." else path
}
