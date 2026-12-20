package com.nuvio.tv.ui.screens.player

/**
 * Some boxes leave tunnelled video stopped after a seek while sound and position run on; a pause and play
 * restarts it. One try per seek, only once the picture is overdue and the clock is clearly moving.
 */
internal object PlayerTunnelSeekRecoverPolicy {

    const val PROPERTY = "debug.nuvio.tunnel_seek_recover"
    const val CHECK_MS = 250L
    const val NO_PICTURE_MS = 3_000L
    const val MIN_ADVANCE_MS = 1_500L
    const val WATCH_LIMIT_MS = 60_000L
    const val PAUSE_MS = 300L
    const val RESULT_WAIT_MS = 5_000L

    fun enabled(property: String?): Boolean =
        property?.trim()?.lowercase() !in setOf("0", "off", "false")

    data class State(
        val watchedMs: Long = 0L,
        val readyPlayingMs: Long = 0L,
        val advancedMs: Long = 0L,
        val lastPositionMs: Long? = null,
    )

    data class Sample(
        val tunneled: Boolean,
        val hasVideo: Boolean,
        val framesReportedBefore: Boolean,
        val pictureSinceSeek: Boolean,
        val ready: Boolean,
        val playWhenReady: Boolean,
        val userPaused: Boolean,
        val positionMs: Long,
    )

    enum class Decision { Continue, Stop, Recover }

    data class Step(val state: State, val decision: Decision)

    fun step(state: State, sample: Sample, intervalMs: Long = CHECK_MS): Step {
        if (!sample.tunneled || !sample.hasVideo || !sample.framesReportedBefore || sample.pictureSinceSeek) {
            return Step(state, Decision.Stop)
        }
        val watchedMs = state.watchedMs + intervalMs
        if (watchedMs > WATCH_LIMIT_MS) return Step(state.copy(watchedMs = watchedMs), Decision.Stop)
        if (!sample.ready || !sample.playWhenReady || sample.userPaused) {
            return Step(State(watchedMs = watchedMs), Decision.Continue)
        }
        val last = state.lastPositionMs
        val moved = if (last == null) 0L else sample.positionMs - last
        val advancedMs = state.advancedMs + if (moved in 1L..(4 * intervalMs)) moved else 0L
        val readyPlayingMs = state.readyPlayingMs + intervalMs
        val next = State(watchedMs, readyPlayingMs, advancedMs, sample.positionMs)
        val overdue = readyPlayingMs >= NO_PICTURE_MS && advancedMs >= MIN_ADVANCE_MS
        return Step(next, if (overdue) Decision.Recover else Decision.Continue)
    }
}
