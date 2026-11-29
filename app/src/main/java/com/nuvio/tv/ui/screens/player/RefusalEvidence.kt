package com.nuvio.tv.ui.screens.player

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
) {
    /**
     * What counts for the stream that is playing. Arc keeps a media server session and a live channel going itself,
     * so a refusal after a pause there is not proof of a link that ran out.
     */
    fun forStream(ownAddress: Boolean, serverOrLive: Boolean): RefusalEvidence = when {
        ownAddress -> RefusalEvidence(ownAddress = true)
        serverOrLive -> copy(quietLongPause = false, answeredBefore = false)
        else -> this
    }

    companion object {
        val NONE = RefusalEvidence()
    }
}

/** Collects [RefusalEvidence] from the playback requests and the pauses of one start. */
internal class RefusalWatch(private val longPauseMs: Long = LONG_PAUSE_MS) {
    private var rangeless416 = 0
    private var ranged416 = 0
    private var answered = false
    private var pausedAtMs: Long? = null
    private var quietPauseMs: Long? = null

    @Synchronized
    fun onAnswer(code: Int, hadRange: Boolean, nowMs: Long) {
        when {
            code == 416 -> if (hadRange) ranged416++ else rangeless416++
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
        return RefusalEvidence(
            rangeless416 = rangeless416 > 0 && ranged416 == 0,
            quietLongPause = pause != null,
            answeredBefore = answered
        )
    }

    @Synchronized
    fun reset() {
        rangeless416 = 0
        ranged416 = 0
        answered = false
        pausedAtMs = null
        quietPauseMs = null
    }

    private fun longPause(ms: Long): Long? = ms.takeIf { answered && it >= longPauseMs }

    companion object {
        const val LONG_PAUSE_MS = 30L * 60L * 1_000L
    }
}
