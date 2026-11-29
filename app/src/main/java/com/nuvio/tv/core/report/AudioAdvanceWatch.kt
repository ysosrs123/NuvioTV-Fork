package com.nuvio.tv.core.report

/**
 * Whether the sound output's position moves while the film plays, from the audio position each sample already reads.
 * One line when that is first known and one each time it changes; a position that stands still for [stillSamples]
 * samples in a row counts as not advancing.
 */
internal class AudioAdvanceWatch(
    private val stillSamples: Int = 2,
    private val longestGapMs: Long = 3_000L
) {
    private var lastPositionMs = RECORDER_UNKNOWN
    private var lastAtMs = 0L
    private var still = 0
    private var reported: Boolean? = null

    fun reset() {
        lastPositionMs = RECORDER_UNKNOWN
        lastAtMs = 0L
        still = 0
        reported = null
    }

    fun update(nowMs: Long, playing: Boolean, positionMs: Int): String? {
        val previous = lastPositionMs
        val fresh = lastAtMs == 0L || nowMs - lastAtMs > longestGapMs
        lastAtMs = nowMs
        if (!playing || positionMs < 0) {
            lastPositionMs = RECORDER_UNKNOWN
            still = 0
            return null
        }
        lastPositionMs = positionMs
        if (fresh || previous < 0) {
            still = 0
            return null
        }
        if (positionMs != previous) {
            still = 0
            return verdict(true, positionMs)
        }
        still += 1
        return if (still >= stillSamples) verdict(false, positionMs) else null
    }

    private fun verdict(advancing: Boolean, positionMs: Int): String? {
        if (reported == advancing) return null
        reported = advancing
        return "audioAdvancing=$advancing audioPositionMs=$positionMs"
    }
}
