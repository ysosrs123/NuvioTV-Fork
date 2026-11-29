package com.nuvio.tv.core.player

/**
 * How soon a buffer cut by memory warnings may grow back. One warning in a film keeps the usual cool-down. A second
 * cut in the same film shows the box is short for good: the cool-down is three times as long and the buffer comes
 * back one step a minute instead of one every check.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object WarningRegrow {
    const val REPEAT_COOL_DOWN_MS = 3 * BufferMemoryKeeper.WARNING_COOL_DOWN_MS
    const val REPEAT_STEP_GAP_MS = 60_000L

    fun coolDownMs(cuts: Int): Long =
        if (cuts >= 2) REPEAT_COOL_DOWN_MS else BufferMemoryKeeper.WARNING_COOL_DOWN_MS

    fun coolDownOver(nowMs: Long, lastWarningAtMs: Long, cuts: Int): Boolean =
        nowMs - lastWarningAtMs >= coolDownMs(cuts)

    /** Whether the warning cap may lift a step now; [lastStepAtMs] is when it last did. */
    fun mayStepUp(nowMs: Long, lastWarningAtMs: Long, cuts: Int, lastStepAtMs: Long): Boolean =
        coolDownOver(nowMs, lastWarningAtMs, cuts) && (cuts < 2 || nowMs - lastStepAtMs >= REPEAT_STEP_GAP_MS)
}
