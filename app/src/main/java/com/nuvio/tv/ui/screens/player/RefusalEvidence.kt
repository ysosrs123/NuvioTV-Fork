package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.player.PlayerSessionTracker

/** What Arc saw around a refused request, for answers that are the server's own decision only with that proof. */
internal data class RefusalEvidence(
    /** Every 416 of this start answered a request that asked for no range. */
    val rangeless416: Boolean = false,
    /** The film sat paused for a long time after the link last answered, and it has not answered since. */
    val quietLongPause: Boolean = false,
    /** The link points at this box (the torrent engine): no answer from there is a source's. */
    val ownAddress: Boolean = false,
    /** The link answered with data earlier in this start. */
    val answeredBefore: Boolean = false,
    /**
     * Every ranged 416 of this start asked for a start past the length the same server gave for the file, or, before
     * the first frame, a start in the last [RefusalWatch.NEAR_END_BYTES] of it: the copy ends before that point.
     */
    val pastEnd416: Boolean = false,
    /** That length, and the last start Arc asked for, when [pastEnd416] holds. */
    val serverLength: Long? = null,
    val requestedStart: Long? = null,
) {
    /**
     * What counts for the stream that is playing. Arc keeps a media server session and a live channel going itself,
     * so a refusal after a pause there is not proof of a link that ran out. A [growing] stream (live, or one a media
     * server makes as it plays) has no final end either.
     */
    fun forStream(ownAddress: Boolean, serverOrLive: Boolean, growing: Boolean = serverOrLive): RefusalEvidence {
        if (ownAddress) return RefusalEvidence(ownAddress = true)
        val kept = if (serverOrLive) copy(quietLongPause = false, answeredBefore = false) else this
        return if (growing) kept.copy(pastEnd416 = false, serverLength = null, requestedStart = null) else kept
    }

    companion object {
        val NONE = RefusalEvidence()
    }
}

/** Collects [RefusalEvidence] from the playback requests and the pauses of one start. */
internal class RefusalWatch(
    private val longPauseMs: Long = LONG_PAUSE_MS,
    private val firstFrameShown: () -> Boolean = { PlayerSessionTracker.firstFrameShown },
) {
    private var rangeless416 = 0
    private var ranged416 = 0
    private var pastEnd416 = 0
    private val lengths = LinkedHashMap<String, Long>()
    private var serverLength: Long? = null
    private var pastEndStart: Long? = null
    private var answered = false
    /** A live stream or a media server stream made as it plays: it keeps growing, so its end is not final. */
    @Volatile var growingSource = false
    /**
     * A direct-play file on a media server: its end is fixed while the start reads its index, but a recording still
     * being written grows during play, so a 416 past the end counts only before the first frame.
     */
    @Volatile var endFixedUntilFirstFrame = false
    private var pausedAtMs: Long? = null
    private var quietPauseMs: Long? = null

    /**
     * [rangeStart] is the first byte the request to [url] asked for, [answerLength] the whole file's length as this
     * answer gives it (a 206 or 416 Content-Range total, or a 200's Content-Length).
     */
    @Synchronized
    fun onAnswer(
        code: Int,
        hadRange: Boolean,
        nowMs: Long,
        url: String? = null,
        rangeStart: Long? = null,
        answerLength: Long? = null,
    ) {
        val ownServer = url != null && isOwnServer(url)
        if (url != null && !ownServer && answerLength != null && answerLength > 0L) {
            lengths[url] = answerLength
            if (lengths.size > MAX_LENGTHS) lengths.remove(lengths.keys.first())
        }
        when {
            code == 416 -> if (hadRange) {
                ranged416++
                val length = url?.takeIf { !ownServer }?.let { lengths[it] }
                val beforeFirstFrame = !firstFrameShown()
                val pastEnd = startsPastEnd(rangeStart, length) && (beforeFirstFrame || !endFixedUntilFirstFrame)
                if (pastEnd || (startsNearEnd(rangeStart, length) && beforeFirstFrame)) {
                    pastEnd416++
                    serverLength = length
                    pastEndStart = rangeStart
                }
            } else {
                rangeless416++
            }
            code in 200..299 -> {
                answered = true
                quietPauseMs = null
                if (pausedAtMs != null) pausedAtMs = nowMs
            }
        }
    }

    @Synchronized
    fun onPlayWhenReady(playWhenReady: Boolean, nowMs: Long) {
        if (!playWhenReady) {
            if (pausedAtMs == null) pausedAtMs = nowMs
            return
        }
        val since = pausedAtMs ?: return
        pausedAtMs = null
        longPause(nowMs - since)?.let { quietPauseMs = it }
    }

    @Synchronized
    fun evidence(nowMs: Long): RefusalEvidence {
        val pause = quietPauseMs ?: pausedAtMs?.let { longPause(nowMs - it) }
        val pastEnd = !growingSource && pastEnd416 > 0 && pastEnd416 == ranged416
        return RefusalEvidence(
            rangeless416 = rangeless416 > 0 && ranged416 == 0,
            quietLongPause = pause != null,
            answeredBefore = answered,
            pastEnd416 = pastEnd,
            serverLength = serverLength.takeIf { pastEnd },
            requestedStart = pastEndStart.takeIf { pastEnd },
        )
    }

    @Synchronized
    fun reset() {
        rangeless416 = 0
        ranged416 = 0
        pastEnd416 = 0
        growingSource = false
        endFixedUntilFirstFrame = false
        lengths.clear()
        serverLength = null
        pastEndStart = null
        answered = false
        pausedAtMs = null
        quietPauseMs = null
    }

    private fun longPause(ms: Long): Long? = ms.takeIf { answered && it >= longPauseMs }

    companion object {
        const val LONG_PAUSE_MS = 30L * 60L * 1_000L
        private const val MAX_LENGTHS = 16

        /** Strictly past: a 416 exactly at the end can be a complete file's answer to a read of its last byte. */
        fun startsPastEnd(rangeStart: Long?, serverLength: Long?): Boolean =
            rangeStart != null && serverLength != null && serverLength > 0L && rangeStart > serverLength

        /**
         * The last bytes of a file hold the index of many films. A copy that cannot give them while its server
         * counts them in the length (a Usenet release missing its last articles) is cut short too.
         */
        const val NEAR_END_BYTES = 8L * 1024L * 1024L

        fun startsNearEnd(rangeStart: Long?, serverLength: Long?): Boolean =
            rangeStart != null && serverLength != null && serverLength > NEAR_END_BYTES &&
                rangeStart in serverLength - NEAR_END_BYTES until serverLength

        /** The torrent and Usenet engines on this box answer 416 for bytes they have not fetched yet. */
        fun isOwnServer(url: String): Boolean = PlayerMediaSourceFactory.isLoopbackUrl(url)

        /** The loader's own check, for a request to [url]: no more retries for a 416 past a remote copy's end. */
        fun loaderStopsOn416(code: Int, url: String?, evidence: RefusalEvidence): Boolean =
            code == 416 && (url == null || !isOwnServer(url)) && evidence.pastEnd416

        /** The first byte of a single "bytes=S-" or "bytes=S-E" range; null for a suffix, a list or anything else. */
        fun rangeStartOf(rangeHeader: String?): Long? {
            val spec = rangeHeader?.trim()?.takeIf { it.startsWith("bytes=", ignoreCase = true) }
                ?.substring(6)?.trim() ?: return null
            if (spec.contains(',')) return null
            return spec.substringBefore('-', missingDelimiterValue = "").trim().toLongOrNull()?.takeIf { it >= 0L }
        }

        /** The file's whole length from an answer: the total of a Content-Range, or a 200's Content-Length. */
        fun answerLengthOf(code: Int, contentRange: String?, contentLength: String?): Long? {
            val total = contentRange?.substringAfterLast('/', missingDelimiterValue = "")?.trim()?.toLongOrNull()
            if (total != null && total > 0L && (code == 206 || code == 416)) return total
            if (code == 200) return contentLength?.trim()?.toLongOrNull()?.takeIf { it > 0L }
            return null
        }
    }
}
