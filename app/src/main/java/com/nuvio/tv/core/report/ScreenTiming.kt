package com.nuvio.tv.core.report

import java.util.concurrent.atomic.AtomicIntegerArray

/** Upper edges in ms of how long after its due time a frame was reported on screen; early frames in the first bands. */
internal val SHOWN_DELAY_EDGES_MS = listOf(-20, -8, -2, 2, 8, 20, 42, 84)
internal const val SHOWN_GAP_BANDS = 4
internal const val PHASE_BANDS = 10

/** Where each kind of number sits in a sample's row. */
internal const val TIMING_SHOWN_GAP = 0
internal const val TIMING_SHOWN_DELAY = TIMING_SHOWN_GAP + SHOWN_GAP_BANDS
internal const val TIMING_PHASE = TIMING_SHOWN_DELAY + 9
internal const val TIMING_TICK_SHIFT = TIMING_PHASE + PHASE_BANDS
internal const val TIMING_SOUND_PUSH = TIMING_TICK_SHIFT + 1
internal const val SCREEN_TIMING_COUNT = TIMING_SOUND_PUSH + 1

internal fun shownDelayIndex(delayNs: Long): Int {
    for (i in SHOWN_DELAY_EDGES_MS.indices) if (delayNs < SHOWN_DELAY_EDGES_MS[i] * 1_000_000L) return i
    return SHOWN_DELAY_EDGES_MS.size
}

/** Tenths of a screen tick between the last tick and [timeNs]; frames near 0 or 9 can land on the wrong tick. */
internal fun tickPhaseBand(timeNs: Long, tickNs: Long, periodNs: Long): Int =
    (Math.floorMod(timeNs - tickNs, periodNs) * PHASE_BANDS / periodNs).toInt().coerceIn(0, PHASE_BANDS - 1)

/** How far, in thousandths of a tick, the screen's ticks moved off an even beat between two of them; 0 to 500. */
internal fun tickShift(fromNs: Long, toNs: Long, periodNs: Long): Int {
    val off = Math.floorMod(toNs - fromNs, periodNs)
    return (minOf(off, periodNs - off) * 1000L / periodNs).toInt()
}

/**
 * What the screen did with the frames, next to what the player asked for. Counts only, no allocation per frame: the
 * frame and sound calls come from one thread each, the reader drains them once a sample.
 */
internal class ScreenTimingCounter {
    private val counts = AtomicIntegerArray(SCREEN_TIMING_COUNT)
    private val dueTimes = java.util.concurrent.atomic.AtomicLongArray(PENDING * 2)
    private var nextDue = 0
    private var lastDueNs = 0L
    private var wantedNs = 0L
    private var readAgeUs = 0L
    private var unevenLines = 0

    @Volatile var framePeriodNs = 0L
    @Volatile private var lastShownNs = 0L
    @Volatile private var tickNs = 0L
    @Volatile private var tickPeriodNs = 0L
    @Volatile private var tickShift = RECORDER_UNKNOWN
    @Volatile private var soundLowUs = Long.MAX_VALUE
    @Volatile private var soundHighUs = Long.MIN_VALUE

    /** Before the player fits a frame to the screen: when the sound alone would show it, and how old that position is. */
    fun onWanted(wantedNs: Long, readAgeUs: Long) {
        this.wantedNs = wantedNs
        this.readAgeUs = readAgeUs
    }

    /** The player hands a frame over, due on screen at [dueNs]; a line for the report when it isn't one film frame after the last. */
    fun onHandedOver(presentationUs: Long, dueNs: Long): String? {
        if (dueNs <= 0L) return null
        val lastDue = lastDueNs
        lastDueNs = dueNs
        val slot = nextDue
        nextDue = (slot + 1) % PENDING
        dueTimes.set(slot * 2 + 1, 0L)
        dueTimes.set(slot * 2, presentationUs)
        dueTimes.set(slot * 2 + 1, dueNs)
        val period = tickPeriodNs
        if (period > 0L) counts.incrementAndGet(TIMING_PHASE + tickPhaseBand(dueNs, tickNs, period))
        val film = framePeriodNs
        if (lastDue == 0L || film <= 0L || dueNs < lastDue || releaseGapIndex(dueNs - lastDue, film) == 1) return null
        if (unevenLines >= UNEVEN_LINES_MAX) return null
        unevenLines++
        val phase = if (period > 0L) Math.floorMod(dueNs - tickNs, period) / 1_000L else RECORDER_UNKNOWN.toLong()
        return "gapUs=${(dueNs - lastDue) / 1_000L} filmUs=${film / 1_000L} wantedMinusDueUs=${(wantedNs - dueNs) / 1_000L} " +
            "readAgeUs=$readAgeUs afterTickUs=$phase tickUs=${period / 1_000L}"
    }

    fun startRecording() {
        unevenLines = 0
    }

    /** The decoder reports that a frame reached the screen at [shownNs]. */
    fun onShown(presentationUs: Long, shownNs: Long) {
        val last = lastShownNs
        lastShownNs = shownNs
        val period = framePeriodNs
        if (last != 0L && period > 0L && shownNs >= last) counts.incrementAndGet(TIMING_SHOWN_GAP + releaseGapIndex(shownNs - last, period))
        for (i in 0 until PENDING) {
            if (dueTimes.get(i * 2) != presentationUs) continue
            val due = dueTimes.get(i * 2 + 1)
            if (due > 0L) counts.incrementAndGet(TIMING_SHOWN_DELAY + shownDelayIndex(shownNs - due))
            return
        }
    }

    fun onTick(timeNs: Long, periodNs: Long) {
        val last = tickNs
        if (last != 0L && periodNs == tickPeriodNs && timeNs > last) tickShift = tickShift(last, timeNs, periodNs)
        tickPeriodNs = periodNs
        tickNs = timeNs
    }

    /** The sound position the picture follows, read at [nowNs]: only its wander against the system clock is kept. */
    fun onSoundPosition(positionUs: Long, nowNs: Long) {
        val offset = positionUs - nowNs / 1_000L
        if (offset < soundLowUs) soundLowUs = offset
        if (offset > soundHighUs) soundHighUs = offset
    }

    /** A start, pause, seek or new player: the next frame has nothing to be compared with. */
    fun restart() {
        lastShownNs = 0L
        lastDueNs = 0L
        tickNs = 0L
        tickPeriodNs = 0L
        tickShift = RECORDER_UNKNOWN
        soundLowUs = Long.MAX_VALUE
        soundHighUs = Long.MIN_VALUE
    }

    fun drainInto(out: IntArray) {
        for (i in 0 until TIMING_TICK_SHIFT) out[i] = counts.getAndSet(i, 0)
        out[TIMING_TICK_SHIFT] = tickShift
        tickShift = RECORDER_UNKNOWN
        val low = soundLowUs
        val high = soundHighUs
        soundLowUs = Long.MAX_VALUE
        soundHighUs = Long.MIN_VALUE
        out[TIMING_SOUND_PUSH] = if (high < low) RECORDER_UNKNOWN else (high - low).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    private companion object {
        /** More frames than are ever between the hand-over and the screen. */
        const val PENDING = 16
        /** A film with an uneven frame rate of its own would fill the event list. */
        const val UNEVEN_LINES_MAX = 100
    }
}
