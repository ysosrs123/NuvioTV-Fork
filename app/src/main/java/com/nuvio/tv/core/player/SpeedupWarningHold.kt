package com.nuvio.tv.core.player

import android.os.SystemClock

/**
 * Small boxes: a strong memory warning from Android while Arc is in front, with the box's own numbers backing it
 * ([BufferMemoryKeeper.warningStands]), holds the speed-up's read-ahead down for [HOLD_MS]. The pieces past the
 * reader's next one and the idle piece buffers go at once; while the hold lasts the read-ahead is 0, freed piece
 * buffers are not kept for reuse and the pieces already read go again every [RELEASE_EVERY_MS]. The downloads the
 * film needs and a new film's start are left alone. Each further warning that stands starts the hold again; it ends
 * when the player is let go.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class SpeedupWarningHold(
    private val smallBox: Boolean,
    private val fireOs: Boolean,
    private val inFront: () -> Boolean = { MemoryPressure.inFront },
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    /** Lets go of the pieces behind the reader and the idle piece buffers. */
    private val release: () -> Unit = {},
    /** Lets go of every piece but the one being read and the next, and the idle piece buffers. */
    private val releaseAhead: () -> Unit = release,
    /** Whether the box's own numbers back a warning now. */
    private val stands: () -> Boolean = { false },
) {
    @Volatile private var heldUntilMs = Long.MIN_VALUE
    @Volatile private var releasedAtMs = Long.MIN_VALUE / 2

    val active: Boolean get() = activeAt(clock())

    fun activeAt(nowMs: Long): Boolean = nowMs < heldUntilMs

    /** The room the read-ahead may count on: none while the hold lasts. */
    fun room(roomBytes: Long, nowMs: Long = clock()): Long {
        if (!activeAt(nowMs)) return roomBytes
        if (nowMs - releasedAtMs >= RELEASE_EVERY_MS) {
            releasedAtMs = nowMs
            runCatching(release)
        }
        return minOf(roomBytes, NO_ROOM_BYTES)
    }

    /** True when [level] started or renewed the hold. */
    fun onTrimMemory(level: Int): Boolean {
        if (!counts(level, smallBox, runCatching(inFront).getOrDefault(false), fireOs)) return false
        if (!runCatching(stands).getOrDefault(false)) return false
        val now = clock()
        heldUntilMs = now + HOLD_MS
        releasedAtMs = now
        runCatching(releaseAhead)
        return true
    }

    fun end() {
        heldUntilMs = Long.MIN_VALUE
    }

    companion object {
        /** The buffer's own cool-down after a warning. */
        const val HOLD_MS = BufferMemoryKeeper.WARNING_COOL_DOWN_MS
        /** Just under zero: the read-ahead gives back all its pieces. */
        const val NO_ROOM_BYTES = -1L
        const val RELEASE_EVERY_MS = 10_000L

        /** The warnings that cut the buffer of a film playing in front ([BufferMemoryKeeper.cutsOnWarning]). */
        fun counts(level: Int, smallBox: Boolean, inFront: Boolean, fireOs: Boolean): Boolean =
            smallBox && inFront && BufferMemoryKeeper.cutsOnWarning(level, fireOs)
    }
}
