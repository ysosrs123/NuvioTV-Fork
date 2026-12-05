package com.nuvio.tv.ui.screens.player

/**
 * How early frames were released over the last few seconds, from the decoder's running totals.
 * A seek starts a new window once the frames passed over to reach the new position are done.
 */
internal class FrameLeadWindow(
    private val windowMs: Long = 5_000L,
    private val settleMs: Long = 1_500L
) {
    private class Sample(val atMs: Long, val totalUs: Long, val count: Int)

    private val samples = ArrayDeque<Sample>()
    private var seenSeekAtMs = 0L
    private var leadUs: Long? = null

    fun update(totalUs: Long, count: Int, nowMs: Long, lastSeekAtMs: Long): Long? {
        if (lastSeekAtMs != seenSeekAtMs) {
            seenSeekAtMs = lastSeekAtMs
            samples.clear()
        }
        val newest = samples.lastOrNull()
        if (newest != null && count < newest.count) {
            samples.clear()
            leadUs = null
        } else if (newest != null && nowMs - newest.atMs > windowMs) {
            samples.clear()
        }
        if (lastSeekAtMs > 0L && nowMs - lastSeekAtMs < settleMs) return leadUs

        samples.addLast(Sample(nowMs, totalUs, count))
        while (samples.size > 2 && samples[1].atMs <= nowMs - windowMs) samples.removeFirst()
        val oldest = samples.first()
        val frames = count - oldest.count
        if (frames > 0) leadUs = (totalUs - oldest.totalUs) / frames
        return leadUs
    }

    fun reset() {
        samples.clear()
        seenSeekAtMs = 0L
        leadUs = null
    }
}
