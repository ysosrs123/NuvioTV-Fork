package com.nuvio.tv.core.player.thumbnail

import java.util.concurrent.atomic.AtomicIntegerArray
import java.util.concurrent.atomic.AtomicLong

/**
 * Counts the playing film's frames that the player handed over with less than [TIGHT_NS] left before their release
 * time, or after it. The player normally hands a frame over 40 to 50 ms early, whatever the display rate, so a 3:2
 * pattern on a 60 Hz output is not counted; only a player thread held up by other work is. One writer (the player's
 * frame callback), one reader draining it once a second.
 */
internal class FrameCadenceCounter {
    companion object {
        const val TIGHT_NS = 12_000_000L
        /** Hand-over lead in 2 ms steps up to 100 ms; late frames in the first, longer leads in the last. */
        const val LEAD_STEP_MS = 2
        const val LEAD_BUCKETS = 51
    }

    // frames in the high 32 bits, tight frames in the low 32
    private val window = AtomicLong(0L)
    private val leads = AtomicIntegerArray(LEAD_BUCKETS)

    /** [releaseTimeNs]: when the frame is due on screen, in [System.nanoTime] time; <= 0 when not known. */
    fun onFrame(nowNs: Long, releaseTimeNs: Long) {
        if (releaseTimeNs <= 0L) return
        val leadNs = releaseTimeNs - nowNs
        val tight = leadNs < TIGHT_NS
        window.addAndGet((1L shl 32) + if (tight) 1L else 0L)
        leads.incrementAndGet((leadNs / 1_000_000L / LEAD_STEP_MS).coerceIn(0L, LEAD_BUCKETS - 1L).toInt())
    }

    /** The median hand-over lead in ms since the last call and how many frames it covers (lead -1 with none); starts again. */
    fun takeMedianLead(): Pair<Int, Int> {
        val counts = IntArray(LEAD_BUCKETS) { leads.getAndSet(it, 0) }
        val total = counts.sum()
        if (total == 0) return -1 to 0
        var seen = 0
        for (i in counts.indices) {
            seen += counts[i]
            if (seen * 2 >= total) return i * LEAD_STEP_MS to total
        }
        return (LEAD_BUCKETS - 1) * LEAD_STEP_MS to total
    }

    /** Frames and tight frames since the last drain. */
    fun drain(): IntArray {
        val w = window.getAndSet(0L)
        return intArrayOf((w ushr 32).toInt(), (w and 0xFFFF_FFFFL).toInt())
    }
}

internal object FilmFrameCadence {
    /** A second is uneven when at least [MIN_TIGHT] of at least [MIN_FRAMES] frames came tight or late. */
    const val MIN_TIGHT = 2
    const val MIN_FRAMES = 10

    val counter = FrameCadenceCounter()

    fun uneven(frames: Int, tight: Int): Boolean = frames >= MIN_FRAMES && tight >= MIN_TIGHT
}
