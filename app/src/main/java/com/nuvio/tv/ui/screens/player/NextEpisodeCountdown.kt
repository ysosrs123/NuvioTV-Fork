package com.nuvio.tv.ui.screens.player

import kotlinx.coroutines.delay

/**
 * The auto-play card's clock. It starts when the card appears and the source is found and prepared while it runs, so
 * the viewer still gets [SECONDS] to cancel and the search no longer adds to them. Near the episode's end the clock
 * is shorter, but never under [LEAST_SECONDS], so the last picture doesn't stand longer than it has to.
 */
internal object NextEpisodeCountdown {
    const val SECONDS = 5
    const val LEAST_SECONDS = 3
    private const val SECOND_MS = 1_000L

    /** [positionMs] of an episode [durationMs] long; a length that isn't known counts as far from the end. */
    fun secondsFor(positionMs: Long, durationMs: Long): Int {
        if (durationMs <= 0L) return SECONDS
        val left = (durationMs - positionMs).coerceAtLeast(0L)
        return ((left + SECOND_MS - 1) / SECOND_MS).coerceIn(LEAST_SECONDS.toLong(), SECONDS.toLong()).toInt()
    }

    suspend fun run(seconds: Int = SECONDS, onSecond: (Int) -> Unit, onRunOut: () -> Unit) {
        for (remaining in seconds downTo 1) {
            onSecond(remaining)
            delay(SECOND_MS)
        }
        onRunOut()
    }

    fun tick(mode: PostPlayMode?, remaining: Int): PostPlayMode? =
        (mode as? PostPlayMode.AutoPlay)?.copy(countdownSec = remaining, gettingReady = false) ?: mode

    /** Out of time with the source not ready: the card says so. A ready source keeps its last second until the switch. */
    fun runOut(mode: PostPlayMode?): PostPlayMode? {
        val autoPlay = mode as? PostPlayMode.AutoPlay ?: return mode
        return if (autoPlay.searching) autoPlay.copy(countdownSec = null, gettingReady = true) else autoPlay
    }

    /** The clock has run out and the media server still has to open the episode: the card stays, so Cancel does too. */
    fun openingOnServer(mode: PostPlayMode?): PostPlayMode? =
        (mode as? PostPlayMode.AutoPlay)?.copy(searching = true, countdownSec = null, gettingReady = true) ?: mode

    fun sourceReady(mode: PostPlayMode?, sourceName: String): PostPlayMode? =
        (mode as? PostPlayMode.AutoPlay)?.copy(searching = false, sourceName = onOneLine(sourceName), gettingReady = false) ?: mode

    /** Add-ons spread a source's name over several lines; the card has one. */
    fun onOneLine(name: String): String = name.split(WHITESPACE).filter { it.isNotEmpty() }.joinToString(" ")

    /** The words before and after the name in "Playing via [NAME] in 5s"; the spaces beside it are kept when drawn. */
    fun aroundName(sentence: String): Pair<String, String> {
        val before = sentence.substringBefore(NAME, "")
        val after = sentence.substringAfter(NAME, sentence)
        return (if (before.endsWith(' ')) before.dropLast(1) + NO_BREAK else before) to
            (if (after.startsWith(' ')) NO_BREAK + after.drop(1) else after)
    }

    /** Stands in for the name while the sentence is put together. */
    const val NAME = "\uFFFC"
    private const val NO_BREAK = "\u00A0"
    private val WHITESPACE = Regex("\\s+")
}
