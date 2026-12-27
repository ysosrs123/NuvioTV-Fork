package com.nuvio.tv.ui.screens.player

import java.util.concurrent.atomic.AtomicLong

/**
 * A link that had been sending the film is refused while a part of it is still loaded. The refusal may pass: a proxy
 * add-on's link leads to a new debrid link once the old one is gone. So the loader asks again with growing waits while
 * the loaded part plays, instead of giving up at once and leaving the player to stop at its end.
 */
internal class RefusedLinkRetry {
    private val startedAtMs = AtomicLong(0L)
    private val waitingUntilMs = AtomicLong(0L)

    /** The wait before asking again after the [errorCount]th refusal in a row, or null after [GIVE_UP_MS] of them. */
    fun nextWaitMs(errorCount: Int, nowMs: Long): Long? {
        if (!waiting(nowMs)) startedAtMs.set(nowMs)
        if (nowMs - startedAtMs.get() >= GIVE_UP_MS) {
            waitingUntilMs.set(0L)
            return null
        }
        val waitMs = WAITS_MS[(errorCount - 1).coerceIn(0, WAITS_MS.lastIndex)]
        waitingUntilMs.set(nowMs + waitMs + ANSWER_MS)
        return waitMs
    }

    /** Between a refusal and the answer to the next try. */
    fun waiting(nowMs: Long): Boolean = nowMs < waitingUntilMs.get()

    companion object {
        const val GIVE_UP_MS = 180_000L
        private const val ANSWER_MS = 15_000L
        private val WAITS_MS = longArrayOf(2_000L, 4_000L, 8_000L, 15_000L, 30_000L)

        /** [wholeFile]: one file from start to end, not the pieces or lists of an HLS or DASH stream. */
        fun applies(
            code: Int,
            evidence: RefusalEvidence,
            firstPictureShown: Boolean,
            wholeFile: Boolean,
            ownOrGrowing: Boolean
        ): Boolean = firstPictureShown && wholeFile && !ownOrGrowing && PlayerErrorCauses.ranOutWhilePlaying(code, evidence)
    }
}
