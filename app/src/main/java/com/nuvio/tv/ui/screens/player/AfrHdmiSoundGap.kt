package com.nuvio.tv.ui.screens.player

import android.os.SystemClock
import kotlinx.coroutines.delay

/**
 * Some boxes (the Fire TV Stick) drop HDMI sound for about two seconds when the display mode changes. A player built
 * in that gap fixes no bitstream formats and has to be built again when the sound comes back. When this start asked
 * for a mode change, the TV took bitstream just before it and the formats are gone now, the build waits for them.
 * A box that keeps HDMI sound, a start without a mode change and a TV without bitstream never wait.
 */
internal object AfrHdmiSoundGap {
    const val MAX_HOLD_MS = 3_000L
    const val POLL_MS = 100L
    /** The formats must still be listed this long after they first read complete: HDMI can plug in twice. */
    const val FULL_CONFIRM_MS = 300L
    /** Formats that come back only in part are taken after this long; a receiver can list fewer after a re-sync. */
    const val PARTIAL_GRACE_MS = 400L
    /** On a box seen dropping, the drop follows the request within this time. */
    const val DROP_WINDOW_MS = 700L

    @Volatile private var seenDrop = false

    enum class Reason(val text: String) {
        NO_MODE_CHANGE("no mode change"),
        NO_BITSTREAM_BEFORE("no bitstream before the switch"),
        FORMATS_KEPT("formats kept"),
        RETURNED("sound back"),
        PARTIAL_SETTLED("sound back in part"),
        TIMED_OUT("not back, building anyway")
    }

    class Outcome(val waitedMs: Long, val formats: Set<Int>, val reason: Reason)

    fun shouldHold(switchedThisStart: Boolean, before: Set<Int>, now: Set<Int>): Boolean =
        switchedThisStart && before.isNotEmpty() && now.isEmpty()

    /** The formats are still listed, but this box dropped them after earlier switches and the drop may be coming. */
    fun mayStillDrop(switchedThisStart: Boolean, before: Set<Int>, now: Set<Int>, droppedBefore: Boolean, sinceRequestMs: Long): Boolean =
        switchedThisStart && droppedBefore && before.isNotEmpty() && now.isNotEmpty() && sinceRequestMs < DROP_WINDOW_MS

    /**
     * Waits, at most [MAX_HOLD_MS], until the formats read before the switch are back. [read] gives the formats the
     * output takes now; the caller keeps it off the main thread.
     */
    suspend fun awaitIfDropped(
        switchedThisStart: Boolean,
        before: Set<Int>,
        requestedAtElapsed: Long,
        read: suspend () -> Set<Int>,
        clock: () -> Long = { SystemClock.elapsedRealtime() },
        sleep: suspend (Long) -> Unit = { delay(it) },
        droppedBefore: Boolean = seenDrop
    ): Outcome {
        val start = clock()
        if (!switchedThisStart) return Outcome(0L, emptySet(), Reason.NO_MODE_CHANGE)
        if (before.isEmpty()) return Outcome(0L, emptySet(), Reason.NO_BITSTREAM_BEFORE)
        var now = read()
        if (mayStillDrop(true, before, now, droppedBefore, clock() - requestedAtElapsed)) {
            while (now.isNotEmpty() && clock() - requestedAtElapsed < DROP_WINDOW_MS) {
                sleep(POLL_MS)
                now = read()
            }
        }
        if (!shouldHold(true, before, now)) return Outcome(clock() - start, now, Reason.FORMATS_KEPT)
        seenDrop = true
        var fullSince: Long? = null
        var listedSince: Long? = null
        while (true) {
            val t = clock()
            when {
                now.isEmpty() -> {
                    fullSince = null
                    listedSince = null
                }
                now.containsAll(before) -> {
                    if (fullSince == null) fullSince = t
                    if (listedSince == null) listedSince = t
                }
                else -> {
                    fullSince = null
                    if (listedSince == null) listedSince = t
                }
            }
            val full = fullSince
            val listed = listedSince
            if (full != null && t - full >= FULL_CONFIRM_MS) return Outcome(t - start, now, Reason.RETURNED)
            if (full == null && listed != null && t - listed >= PARTIAL_GRACE_MS) {
                return Outcome(t - start, now, Reason.PARTIAL_SETTLED)
            }
            if (t - start >= MAX_HOLD_MS) return Outcome(t - start, now, Reason.TIMED_OUT)
            sleep(POLL_MS)
            now = read()
        }
    }

    internal fun forgetSeenDrop() {
        seenDrop = false
    }
}
