package com.nuvio.tv.core.formatcheck

/** Each clip's player has to be gone before the next one opens, or the run stops. */
object FormatCheckPlayerGuard {
    const val MAX_WAIT_MS = 8_000L
    const val MAX_LEFT = 2

    enum class Step { NEXT_CLIP, WAIT, STOP_RUN }

    fun step(playersLeft: Int, waitedMs: Long): Step = when {
        playersLeft <= 0 -> Step.NEXT_CLIP
        waitedMs < MAX_WAIT_MS -> Step.WAIT
        playersLeft > MAX_LEFT -> Step.STOP_RUN
        else -> Step.NEXT_CLIP
    }

    /** ExoPlayer playback threads and libmpv cores still alive after a clip closed. */
    fun playersLeft(exoThreads: Int, mpvCores: Int): Int = exoThreads.coerceAtLeast(0) + mpvCores.coerceAtLeast(0)

    fun stoppedLine(exoThreads: Int, mpvCores: Int) =
        "PLAYER_STRAYS format check stopped left=${playersLeft(exoThreads, mpvCores)} exo=$exoThreads mpv=$mpvCores"

    fun breadcrumb(clipId: String, mpv: Boolean) = "format_check clip=$clipId engine=${if (mpv) "mpv" else "exo"}"
}
