package com.nuvio.tv.ui.screens.player

import kotlin.math.abs

/**
 * Spots a sound output that keeps failing at the same spot: Media3 treats some write errors as recoverable and
 * resets the renderers at the same position again and again, so playback never moves on and no fatal error comes.
 * Fires at most once until [reset].
 */
internal class AudioSinkStuckDetector(
    private val writeErrorLimit: Int = 3,
    private val writeErrorWindowMs: Long = 10_000L,
    private val rebufferLimit: Int = 20,
    private val rebufferWindowMs: Long = 30_000L,
    private val minBufferedMs: Long = 20_000L,
    private val positionToleranceMs: Long = 500L
) {
    enum class Reason(val label: String) {
        RECOVERABLE_WRITE_ERRORS("recoverable_write_errors"),
        REBUFFER_LOOP("rebuffer_loop")
    }

    data class Trigger(val reason: Reason, val count: Int)

    enum class Decision { FIRE, SKIP, RESET }

    companion object {
        const val OUTPUT_CHANGE_SETTLE_MS = 8_000L

        /**
         * A lost HDMI output (TV on another input, CEC sleep, receiver off) gives the same repeated write errors,
         * so only fall back when the output is really there and nothing else is handling the stream.
         */
        /**
         * The sound output is really there: it takes a bitstream format now, or the sound goes to the TV's own
         * speakers, which cannot be unplugged. An HDMI route alone does not count: it stays HDMI while the TV is on
         * another input and nothing takes the stream.
         */
        fun outputPresent(live: Set<Int>, routeKey: String?): Boolean =
            live.isNotEmpty() || routeKey?.startsWith("type:built_in_speaker") == true

        /**
         * The sound goes to the TV or receiver undecoded. Arc's own output never reports its track to the player, and
         * may have none open while the output is away, so the sink is asked as well.
         */
        fun goesOutUndecoded(androidPassthrough: Boolean, sinkDirect: Boolean, ownOutputActive: Boolean): Boolean =
            androidPassthrough || sinkDirect || ownOutputActive

        /**
         * Whether the output can take the sound now. No listed format only means an undecoded output is away when it
         * listed some earlier in this film; an optical output, for one, may never list any.
         */
        fun outputReady(undecoded: Boolean, listedFormatsBefore: Boolean, live: Set<Int>, routeKey: String?): Boolean =
            if (undecoded && listedFormatsBefore) outputPresent(live, routeKey) else live.isNotEmpty() || routeKey != null

        fun decide(
            outputReady: Boolean,
            recoveryRunning: Boolean,
            tunneling: Boolean,
            nowMs: Long,
            lastOutputChangeMs: Long
        ): Decision = when {
            recoveryRunning || tunneling -> Decision.SKIP
            lastOutputChangeMs > 0L && nowMs - lastOutputChangeMs < OUTPUT_CHANGE_SETTLE_MS -> Decision.SKIP
            !outputReady -> Decision.RESET
            else -> Decision.FIRE
        }
    }

    private val writeErrorTimes = ArrayDeque<Long>()
    private val rebufferTimes = ArrayDeque<Long>()
    private var anchorPositionMs: Long? = null
    private var fired = false

    fun onRecoverableWriteError(nowMs: Long, positionMs: Long): Trigger? {
        if (fired) return null
        notePosition(positionMs)
        record(writeErrorTimes, nowMs, writeErrorWindowMs)
        if (writeErrorTimes.size >= writeErrorLimit) return fire(Reason.RECOVERABLE_WRITE_ERRORS, writeErrorTimes.size)
        return null
    }

    fun onRebuffer(nowMs: Long, positionMs: Long, bufferedMs: Long): Trigger? {
        if (fired) return null
        notePosition(positionMs)
        if (bufferedMs <= minBufferedMs) return null
        record(rebufferTimes, nowMs, rebufferWindowMs)
        if (rebufferTimes.size > rebufferLimit) return fire(Reason.REBUFFER_LOOP, rebufferTimes.size)
        return null
    }

    fun onSeek() {
        clearCounts()
        anchorPositionMs = null
    }

    fun reset() {
        onSeek()
        fired = false
    }

    private fun notePosition(positionMs: Long) {
        val anchor = anchorPositionMs
        if (anchor == null || abs(positionMs - anchor) > positionToleranceMs) {
            clearCounts()
            anchorPositionMs = positionMs
        }
    }

    private fun record(times: ArrayDeque<Long>, nowMs: Long, windowMs: Long) {
        times.addLast(nowMs)
        while (times.isNotEmpty() && nowMs - times.first() > windowMs) times.removeFirst()
    }

    private fun fire(reason: Reason, count: Int): Trigger {
        fired = true
        clearCounts()
        return Trigger(reason, count)
    }

    private fun clearCounts() {
        writeErrorTimes.clear()
        rebufferTimes.clear()
    }
}
