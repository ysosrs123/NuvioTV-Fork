package com.nuvio.tv.core.player.thumbnail

/**
 * How many frames a film drops by itself: drops per minute over the playing seconds with no thumbnail decode of any kind
 * nearby (the film's own pass and a lighter copy's), within the last [WINDOW_MS]. Some films drop frames with nothing
 * else running (a 90+ Mbit/s 4K Blu-ray remux on a small box), and those drops are not the decodes' fault.
 */
internal class FilmDropRate {
    companion object {
        /** Clean playing time needed before the rate is trusted. */
        const val MIN_CLEAN_MS = 60_000L
        const val WINDOW_MS = 5L * 60 * 1000
        private const val MAX_STEP_MS = 5_000L
    }

    /** (time, ms since the previous second, drops, 1 when a decode was near). */
    private val seconds = ArrayDeque<LongArray>()
    private var lastAt = 0L

    /** Once per playing second that is not excluded (seek, pause, buffering). */
    fun note(nowMs: Long, drops: Int, decodeNear: Boolean) {
        val step = if (lastAt > 0L) (nowMs - lastAt).coerceIn(0L, MAX_STEP_MS) else 0L
        lastAt = nowMs
        seconds.addLast(longArrayOf(nowMs, step, drops.toLong(), if (decodeNear) 1L else 0L))
        while (seconds.isNotEmpty() && nowMs - seconds.first()[0] > WINDOW_MS) seconds.removeFirst()
    }

    /** An excluded second breaks the run, so the next step is not counted across it. */
    fun gap(nowMs: Long) {
        lastAt = nowMs
    }

    /** Drops per minute with no decode near, from seconds after [sinceMs]; null until [MIN_CLEAN_MS] of them. */
    fun perMinute(sinceMs: Long = Long.MIN_VALUE): Double? {
        var ms = 0L
        var drops = 0L
        for (s in seconds) if (s[0] > sinceMs && s[3] == 0L) { ms += s[1]; drops += s[2] }
        return if (ms < MIN_CLEAN_MS) null else drops * 60_000.0 / ms
    }

    /** Playing time with a decode near, from seconds after [sinceMs]. */
    fun nearMs(sinceMs: Long): Long {
        var ms = 0L
        for (s in seconds) if (s[0] > sinceMs && s[3] == 1L) ms += s[1]
        return ms
    }

    /** How many of [drops] near decodes since [sinceMs] the film would have dropped anyway, with [margin] to spare. */
    fun expectedNear(sinceMs: Long, margin: Double): Long {
        val rate = perMinute() ?: return 0L
        return kotlin.math.ceil(rate * nearMs(sinceMs) / 60_000.0 * margin).toLong()
    }
}
