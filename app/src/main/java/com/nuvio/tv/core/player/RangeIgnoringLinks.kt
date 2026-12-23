package com.nuvio.tv.core.player

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Links whose server has been seen answering a range request with the whole file. On such a link every jump means
 * reading through the file up to that point, so a film's index near its end is out of reach. A later partial answer
 * for the same link takes the mark away again: a resolve link can lead to a mirror that ignores ranges one time and
 * to one that serves them the next.
 */
object RangeIgnoringLinks {
    private const val MAX_LINKS = 32
    private val links = object : LinkedHashMap<String, Boolean>(MAX_LINKS, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean = size > MAX_LINKS
    }

    /** One answer to a playback request, sent to [originalUrl] and answered by [finalUrl] after any redirects. */
    fun onAnswer(
        originalUrl: String,
        finalUrl: String,
        rangeHeader: String?,
        code: Int,
        contentLength: Long,
        acceptRanges: String?,
        contentEncoding: String? = null,
    ) {
        when {
            code == 206 -> forget(originalUrl, finalUrl)
            answerIgnoresRange(rangeHeader, code, contentLength, acceptRanges, contentEncoding) ->
                note(originalUrl, finalUrl)
        }
    }

    fun note(vararg urls: String) {
        val keys = urls.mapNotNull(::key)
        if (keys.isEmpty()) return
        synchronized(links) { keys.forEach { if (!links.containsKey(it)) links[it] = false } }
    }

    fun forget(vararg urls: String) {
        val keys = urls.mapNotNull(::key)
        synchronized(links) { keys.forEach { links.remove(it) } }
    }

    fun contains(url: String?): Boolean {
        val key = url?.let(::key) ?: return false
        return synchronized(links) { links.containsKey(key) }
    }

    /** The film's reader on this marked link left the index out, so a stall there is not the index jump. */
    fun noteIndexSkipped(url: String) {
        val key = key(url) ?: return
        synchronized(links) { if (links.containsKey(key)) links[key] = true }
    }

    /** Marked, and the reader still went for the index: the one case the "can't jump" card is about. */
    fun indexJumpTried(url: String?): Boolean {
        val key = url?.let(::key) ?: return false
        return synchronized(links) { links[key] == false }
    }

    fun clear() = synchronized(links) { links.clear() }

    /** Arc's own servers on this box are left out: they all serve ranges, and a mistake there would cost seeking. */
    fun isOwnServer(url: String): Boolean {
        val host = url.toHttpUrlOrNull()?.host ?: return false
        return host == "127.0.0.1" || host == "::1" || host.equals("localhost", ignoreCase = true)
    }

    private fun key(url: String): String? {
        val parsed = url.toHttpUrlOrNull() ?: return null
        if (isOwnServer(url)) return null
        return parsed.toString()
    }

    /**
     * Whether one answer proves the server ignores ranges. A 206 never does, nor does any answer to a range counted
     * from the end ("bytes=-N"): some servers ignore only that form. "Accept-Ranges: none" does. A 200 does for a
     * range that starts past byte 0, and for a range from byte 0 only when the body is longer than the part asked
     * for (a whole file shorter than the range is a correct answer, and a compressed body's length says nothing
     * about the file). An open "bytes=0-" never does.
     */
    fun answerIgnoresRange(
        rangeHeader: String?,
        code: Int,
        contentLength: Long,
        acceptRanges: String?,
        contentEncoding: String? = null,
    ): Boolean {
        if (code == 206) return false
        if (countsFromTheEnd(rangeHeader)) return false
        if (code in 200..299 && acceptRanges?.trim().equals("none", ignoreCase = true)) return true
        if (code != 200) return false
        val spec = rangeHeader?.trim()?.takeIf { it.startsWith("bytes=", ignoreCase = true) }
            ?.substring(6)?.trim() ?: return false
        if (spec.contains(',')) return false
        val dash = spec.indexOf('-').takeIf { it >= 0 } ?: return false
        val startText = spec.substring(0, dash).trim()
        val endText = spec.substring(dash + 1).trim()
        val lengthIsTheFiles = contentEncoding.isNullOrBlank() || contentEncoding.trim().equals("identity", ignoreCase = true)
        val start = startText.toLongOrNull()?.takeIf { it >= 0L } ?: return false
        if (start > 0L) return true
        val end = endText.takeIf { it.isNotEmpty() }?.toLongOrNull() ?: return false
        return lengthIsTheFiles && end >= 0L && contentLength > end + 1L
    }

    private fun countsFromTheEnd(rangeHeader: String?): Boolean =
        rangeHeader?.trim()?.startsWith("bytes=-", ignoreCase = true) == true

    /**
     * The reader's own first answer says the server takes no ranges: "Accept-Ranges: none" on a whole-file answer
     * (no Content-Range) from a server that is not Arc's own.
     */
    fun firstAnswerSaysNoRanges(url: String, responseHeaders: Map<String, List<String>>): Boolean {
        if (isOwnServer(url)) return false
        fun header(name: String) = responseHeaders.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
        if (!header("Content-Range").isNullOrEmpty()) return false
        return header("Accept-Ranges").orEmpty().any { it.trim().equals("none", ignoreCase = true) }
    }
}
