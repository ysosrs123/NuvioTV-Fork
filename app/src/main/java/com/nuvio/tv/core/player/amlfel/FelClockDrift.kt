package com.nuvio.tv.core.player.amlfel

/**
 * Judges how far the tsync clock is from the audio clock. The kernel advances pcrscr by one display period per
 * vsync, so a single read can sit up to a period (41.7 ms at 24p) off with nothing wrong. Drift is judged on the
 * mean of recent reads and corrected by that mean, which keeps the vsync step pattern and only removes the offset.
 * A read further off than any step re-sets the clock at once.
 */
internal class FelClockDrift(
    private val window: Int = 24,
    private val minReads: Int = 16,
    private val meanLimit90k: Int = 1_800,
    private val jumpLimit90k: Int = 5_000,
) {
    sealed interface Action {
        data object None : Action
        data object Resync : Action
        data class Shift(val by90k: Int) : Action
    }

    private val reads = IntArray(window)
    private var count = 0
    private var next = 0

    fun reset() {
        count = 0
        next = 0
    }

    /** [drift90k] is clock minus audio. A [Action.Shift] moves the clock by that much from the value just read. */
    fun judge(drift90k: Int): Action {
        if (drift90k >= jumpLimit90k || drift90k <= -jumpLimit90k) {
            reset()
            return Action.Resync
        }
        reads[next] = drift90k
        next = (next + 1) % window
        if (count < window) count++
        if (count < minReads) return Action.None
        var sum = 0L
        for (i in 0 until count) sum += reads[i]
        val mean = (sum / count).toInt()
        if (mean < meanLimit90k && mean > -meanLimit90k) return Action.None
        reset()
        return Action.Shift(-mean)
    }
}
