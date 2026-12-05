package com.nuvio.tv.ui.screens.player

/**
 * The PCM step after Android's own route stayed silent following a slow IEC output. A gate that is only holding
 * for a while (a recovery running, an output change settling, a paused film) is waited out; a held step never
 * leaves the film frozen with nothing left to try.
 */
internal object IecFallbackPcmStep {
    enum class Action { DECODE, WAIT, STOP }

    const val RETRY_MS = 2_000L
    const val MAX_WAITS = 15
    const val MOVED_MS = 300L

    /**
     * [sameStream]: the stream and recovery generation are still the ones that froze; a source switch or the next
     * episode keeps the player but must not inherit the step. [movedMs] counts either way, so a seek also ends it.
     */
    fun next(
        sameStream: Boolean,
        pcmTried: Boolean,
        tunneling: Boolean,
        movedMs: Long,
        playing: Boolean,
        decision: AudioSinkStuckDetector.Decision,
        waits: Int
    ): Action = when {
        !sameStream || pcmTried || tunneling || kotlin.math.abs(movedMs) >= MOVED_MS -> Action.STOP
        !playing -> if (waits < MAX_WAITS) Action.WAIT else Action.STOP
        decision == AudioSinkStuckDetector.Decision.FIRE -> Action.DECODE
        waits < MAX_WAITS -> Action.WAIT
        decision == AudioSinkStuckDetector.Decision.SKIP -> Action.DECODE
        else -> Action.STOP
    }
}
