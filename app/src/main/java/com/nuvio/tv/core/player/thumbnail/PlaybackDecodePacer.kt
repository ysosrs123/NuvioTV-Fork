package com.nuvio.tv.core.player.thumbnail

/**
 * Paces 4K thumbnail decodes during playback so playback comes first. Dropped frames near a decode double the pause
 * between pictures and finally stop the coverage pass, and a stall near a decode stops decoding (one retry). Every window counts only drops since the last pace change.
 * Drops the film makes by itself ([FilmDropRate]) are taken off first, and a stop for drops is lifted when the film keeps
 * dropping as much with no decodes.
 */
internal class PlaybackDecodePacer(private val basePaceMs: Long = 4_000L) {
    enum class Event { NONE, SLOWER, FASTER, STOPPED_DROPS, STOPPED_STALL, RESUMED_AFTER_STALL, RESUMED_AFTER_DROPS }

    companion object {
        const val MAX_LEVEL = 2
        const val BURST_WINDOW_MS = 20_000L
        const val BURST_DROPS = 3
        const val SUSTAINED_WINDOW_MS = 60_000L
        const val SUSTAINED_DROPS = 5
        const val STOP_DROPS_PER_MIN = 10
        const val ATTRIBUTION_MS = 20_000L
        const val RECOVER_MS = 120_000L
        const val STALL_RETRY_QUIET_MS = 5L * 60 * 1000
        const val MAX_STALL_STOPS = 2
        /** Uneven seconds near a decode within [UNEVEN_WINDOW_MS] that slow the pace by one level. */
        const val UNEVEN_SECONDS = 3
        const val UNEVEN_WINDOW_MS = 10_000L
        /** A pace that starts at no pause slows to this, then doubles. */
        const val FIRST_STEP_MS = 1_000L
        private const val MAX_DECODE_WINDOWS = 8
        /** Drops near decodes count only above the film's own rate times this. */
        const val OWN_RATE_MARGIN = 1.5
        /** A stop for drops is lifted once the film, with no decodes, drops this share of the rate that stopped it. */
        const val LIFT_SHARE = 0.5
        const val MAX_DROP_LIFTS = 3
    }

    private val filmRate = FilmDropRate()
    private var dropStopAt = 0L
    private var dropStopPerMinute = 0.0
    var dropLifts = 0
        private set

    /** 0 = [basePaceMs], each level doubles it. */
    var level = 0
        private set
    /** Pause after each picture. */
    val paceMs: Long get() = basePaceMs shl level

    /** Pause after each picture for a path whose own pace is [baseMs]; 0 stays 0 until frames suffer. */
    fun paceFor(baseMs: Long): Long = when {
        baseMs > 0L -> baseMs shl level
        level == 0 -> 0L
        else -> FIRST_STEP_MS shl (level - 1)
    }

    private val unevenSeconds = ArrayDeque<Long>()

    /**
     * Once a second: [uneven] when that second's frames reached the player tight or late (see [FilmFrameCadence]). [excluded] as for
     * [observeDrops]. Treated like dropped frames, so the pace slows, recovers and finally stops the same way.
     */
    fun observeUneven(nowMs: Long, uneven: Boolean, excluded: Boolean): Event {
        if (uneven && !excluded && nearDecode(nowMs)) {
            unevenSeconds.addLast(nowMs)
            lastCountedDropAt = nowMs
        }
        while (unevenSeconds.isNotEmpty() && nowMs - unevenSeconds.first() > UNEVEN_WINDOW_MS) unevenSeconds.removeFirst()
        if (stoppedByDrops) return Event.NONE
        val recent = unevenSeconds.count { it > levelChangedAt }
        if (recent < UNEVEN_SECONDS) return recover(nowMs)
        val why = "uneven frames in $recent of ${UNEVEN_WINDOW_MS / 1000} s"
        if (level >= MAX_LEVEL) {
            stoppedByDrops = true
            lastNote = why
            return Event.STOPPED_DROPS
        }
        level++
        levelChangedAt = nowMs
        lastNote = why
        return Event.SLOWER
    }
    val levelPaceMs: Long get() = basePaceMs shl level
    var stoppedByDrops = false
        private set
    var stoppedByStall = false
        private set
    var stallStops = 0
        private set
    var countedDrops = 0
        private set
    var ignoredDrops = 0
        private set
    /** Reason for the last event, for the log. */
    var lastNote = ""
        private set

    private var baseline = -1
    private var levelChangedAt = 0L
    private var lastCountedDropAt = 0L
    /** (time, drops) within the last [SUSTAINED_WINDOW_MS]. */
    private val drops = ArrayDeque<LongArray>()
    /** [start, end], end = -1 while decoding. */
    private val decodes = ArrayDeque<LongArray>()
    private var lastStallSeen = 0L
    private var stallStoppedAt = 0L

    /** [settleTarget]: the frame the user settled on, drops do not stop it. */
    fun allows(settleTarget: Boolean): Boolean = !stoppedByStall && (settleTarget || !stoppedByDrops)

    fun decodeStarted(nowMs: Long) {
        decodes.addLast(longArrayOf(nowMs, -1L))
        while (decodes.size > MAX_DECODE_WINDOWS) decodes.removeFirst()
    }

    fun decodeEnded(nowMs: Long) {
        decodes.lastOrNull()?.takeIf { it[1] < 0 }?.set(1, nowMs)
    }

    /** A decode of this pacer's is running, or ended within [ATTRIBUTION_MS] of [t]. */
    fun decodeNear(t: Long): Boolean = nearDecode(t)

    private fun nearDecode(t: Long): Boolean = decodes.any { w ->
        t >= w[0] && (w[1] < 0 || t - w[1] <= ATTRIBUTION_MS)
    }

    /**
     * [dropped]: the player's cumulative counter, < 0 = unknown. [excluded]: not playing, buffering, or just after a
     * seek or resume. [otherDecodeNear]: another pass's decode is near, so this second does not show the film's own rate.
     */
    fun observeDrops(nowMs: Long, dropped: Int, excluded: Boolean, otherDecodeNear: Boolean = false): Event {
        if (dropped < 0) {
            baseline = -1
            filmRate.gap(nowMs)
            return recover(nowMs)
        }
        // The counter restarts from 0 when the video renderer is re-enabled.
        if (baseline < 0 || dropped < baseline) {
            baseline = dropped
            filmRate.gap(nowMs)
            return recover(nowMs)
        }
        val d = dropped - baseline
        baseline = dropped
        val near = nearDecode(nowMs)
        if (excluded) filmRate.gap(nowMs) else filmRate.note(nowMs, d, near || otherDecodeNear)
        if (d > 0) {
            if (!excluded && near) {
                drops.addLast(longArrayOf(nowMs, d.toLong()))
                countedDrops += d
                lastCountedDropAt = nowMs
            } else {
                ignoredDrops += d
            }
        }
        while (drops.isNotEmpty() && nowMs - drops.first()[0] > SUSTAINED_WINDOW_MS) drops.removeFirst()
        if (stoppedByDrops) return liftDropStop(nowMs)
        val sustainedFrom = maxOf(levelChangedAt, nowMs - SUSTAINED_WINDOW_MS)
        val burstFrom = maxOf(levelChangedAt, nowMs - BURST_WINDOW_MS)
        val counted = drops.filter { it[0] > levelChangedAt }.sumOf { it[1] }
        val sustained = beyondOwn(counted, sustainedFrom)
        val own = filmRate.perMinute()?.let { String.format(java.util.Locale.ROOT, ", %.1f a minute without decodes", it) } ?: ""
        if (sustained > STOP_DROPS_PER_MIN) {
            stopForDrops(nowMs, counted, sustainedFrom)
            lastNote = "$sustained dropped frames in ${SUSTAINED_WINDOW_MS / 1000} s$own"
            return Event.STOPPED_DROPS
        }
        val burst = beyondOwn(drops.filter { it[0] > levelChangedAt && nowMs - it[0] <= BURST_WINDOW_MS }.sumOf { it[1] }, burstFrom)
        if (burst > BURST_DROPS || sustained > SUSTAINED_DROPS) {
            val why = if (burst > BURST_DROPS) "$burst dropped frames in ${BURST_WINDOW_MS / 1000} s"
            else "$sustained dropped frames in ${SUSTAINED_WINDOW_MS / 1000} s"
            if (level >= MAX_LEVEL) {
                stopForDrops(nowMs, counted, sustainedFrom)
                lastNote = "$why at ${paceMs / 1000} s$own"
                return Event.STOPPED_DROPS
            }
            level++
            levelChangedAt = nowMs
            lastNote = why
            return Event.SLOWER
        }
        return recover(nowMs)
    }

    /** [counted] drops near decodes since [sinceMs], less those the film would have dropped anyway. */
    private fun beyondOwn(counted: Long, sinceMs: Long): Long =
        (counted - filmRate.expectedNear(sinceMs, OWN_RATE_MARGIN)).coerceAtLeast(0L)

    private fun stopForDrops(nowMs: Long, counted: Long, sinceMs: Long) {
        stoppedByDrops = true
        dropStopAt = nowMs
        dropStopPerMinute = counted * 60_000.0 / filmRate.nearMs(sinceMs).coerceAtLeast(1_000L)
    }

    /** Decodes stopped for drops start again at the slowest pace when the film drops nearly as much without them. */
    private fun liftDropStop(nowMs: Long): Event {
        if (dropStopAt <= 0L || dropLifts >= MAX_DROP_LIFTS) return Event.NONE
        val own = filmRate.perMinute(sinceMs = dropStopAt) ?: return Event.NONE
        if (own < dropStopPerMinute * LIFT_SHARE) return Event.NONE
        stoppedByDrops = false
        dropStopAt = 0L
        dropLifts++
        level = MAX_LEVEL
        levelChangedAt = nowMs
        drops.clear()
        lastNote = String.format(java.util.Locale.ROOT,
            "the film drops %.1f a minute without decodes, %.1f with them (%d of %d)",
            own, dropStopPerMinute, dropLifts, MAX_DROP_LIFTS)
        return Event.RESUMED_AFTER_DROPS
    }

    private fun recover(nowMs: Long): Event {
        if (stoppedByDrops || level == 0) return Event.NONE
        if (nowMs - maxOf(lastCountedDropAt, levelChangedAt) < RECOVER_MS) return Event.NONE
        level--
        levelChangedAt = nowMs
        lastNote = "${RECOVER_MS / 1000} s without dropped frames"
        return Event.FASTER
    }

    /** [stallAtMs]: start of the most recent stall, <= 0 = none. Each new stall is judged once. */
    fun observeStall(nowMs: Long, stallAtMs: Long): Event {
        if (stallAtMs > lastStallSeen) {
            lastStallSeen = stallAtMs
            if (!stoppedByStall && stallStops < MAX_STALL_STOPS && nearDecode(stallAtMs)) {
                stallStops++
                stoppedByStall = true
                stallStoppedAt = nowMs
                lastNote = "stall during or within ${ATTRIBUTION_MS / 1000} s after a decode ($stallStops of $MAX_STALL_STOPS)"
                return Event.STOPPED_STALL
            }
        }
        if (stoppedByStall && stallStops < MAX_STALL_STOPS &&
            nowMs - maxOf(stallStoppedAt, lastStallSeen) >= STALL_RETRY_QUIET_MS
        ) {
            stoppedByStall = false
            level = MAX_LEVEL
            levelChangedAt = nowMs
            lastNote = "${STALL_RETRY_QUIET_MS / 60_000} min without a stall - retrying at the slowest pace"
            return Event.RESUMED_AFTER_STALL
        }
        return Event.NONE
    }
}
