package com.nuvio.tv.ui.screens.player.iec

/**
 * Some outputs only take data while more than a certain amount is queued, well above the keep-alive low-water mark:
 * the play head stops with that much still waiting and moves again as soon as a little more is written. Judged by the
 * head alone: it has moved on this track, then stood still for [IDLE_NANOS] with data queued, and moved again right
 * after a top-up, [CONFIRMATIONS_NEEDED] times in a row at about the same level, while paused. Only then is a floor
 * remembered for that route type; the keep-alive holds the queue above it and the play cap sits above that. Head stops
 * while playing teach nothing. An output whose head keeps moving never gets a floor, so its levels stay as they are.
 * An output that underruns while playing gets a higher play cap instead, remembered for its route and sample rate.
 */
internal class IecOutputStallWatch(private val memory: Memory = SharedMemory) {

    interface Memory {
        var floorMs: Long
        var routeKey: String?
        var playCapMs: Long
        var playCapRate: Int
    }

    object SharedMemory : Memory {
        @Volatile
        override var floorMs: Long = 0L

        @Volatile
        override var routeKey: String? = null

        @Volatile
        override var playCapMs: Long = 0L

        @Volatile
        override var playCapRate: Int = 0
    }

    class LocalMemory : Memory {
        override var floorMs: Long = 0L
        override var routeKey: String? = null
        override var playCapMs: Long = 0L
        override var playCapRate: Int = 0
    }

    private var lastHead = NO_HEAD
    private var lastMoveNanos = 0L
    private var moved = false

    /** The head has moved on this track since it started. */
    val hasMoved: Boolean
        get() = moved
    private var stalledAtFrames = NONE
    private var probeNanos = 0L
    private var queuedBeforeMove = 0L
    private var firstStallFrames = NONE
    private var confirmations = 0
    private var confirmedNanos = 0L

    val floorMs: Long
        get() = memory.floorMs

    fun reset() {
        lastHead = NO_HEAD
        moved = false
        stalledAtFrames = NONE
        firstStallFrames = NONE
        confirmations = 0
    }

    /** A floor belongs to the route type it was learned on (another receiver on the same port keeps it). */
    fun useRoute(routeKey: String?) {
        if (routeKey == memory.routeKey) return
        memory.floorMs = 0L
        memory.playCapMs = 0L
        memory.routeKey = routeKey
    }

    fun forget() {
        memory.floorMs = 0L
        memory.playCapMs = 0L
    }

    /** The play cap learned at this rate, or 0. */
    fun playCapFrames(sampleRate: Int): Long =
        if (memory.playCapRate == sampleRate) memory.playCapMs * sampleRate / 1000L else 0L

    /** The play cap at this rate cannot be raised any more. */
    fun playCapAtTop(sampleRate: Int): Boolean =
        memory.playCapRate == sampleRate && memory.playCapMs + PLAY_CAP_STEP_MS > PLAY_CAP_MAX_MS

    /** One step more after an underrun while playing. Returns the new cap in ms, or 0 at the top. */
    fun raisePlayCap(sampleRate: Int): Long {
        val now = if (memory.playCapRate == sampleRate) memory.playCapMs else 0L
        val next = maxOf(now, IecPassthroughAudioSink.KEEP_ALIVE_CAP_MS) + PLAY_CAP_STEP_MS
        if (next > PLAY_CAP_MAX_MS) return 0L
        memory.playCapRate = sampleRate
        memory.playCapMs = next
        return next
    }

    fun floorFrames(sampleRate: Int): Long = memory.floorMs * sampleRate / 1000L

    /**
     * Every head reading goes through here. Returns the floor in ms when this reading settled one, else 0.
     * [learn] is false while playing: a head that stops then is not judged.
     */
    fun note(head: Long, queued: Long, sampleRate: Int, nowNanos: Long, learn: Boolean = true): Long {
        var learned = 0L
        if (head != lastHead) {
            if (lastHead != NO_HEAD) {
                moved = true
                if (learn && stalledAtFrames != NONE && nowNanos - probeNanos <= CONFIRM_NANOS) {
                    learned = confirm(stalledAtFrames, queuedBeforeMove, sampleRate, nowNanos)
                }
                stalledAtFrames = NONE
            }
            lastHead = head
            lastMoveNanos = nowNanos
        }
        queuedBeforeMove = queued
        return learned
    }

    fun stalled(nowNanos: Long): Boolean = moved && nowNanos - lastMoveNanos >= IDLE_NANOS

    /** Content or filler is about to be written onto a stalled output holding [queued] frames. */
    fun noteProbe(queued: Long, nowNanos: Long) {
        if (stalledAtFrames == NONE) stalledAtFrames = queued
        probeNanos = nowNanos
    }

    /**
     * The level the held queue is topped up to: [lowWaterFrames], or the remembered floor, or one small step more
     * while the output stands still with that much queued. Never above [maxFrames].
     */
    fun heldLevel(queued: Long, lowWaterFrames: Long, maxFrames: Long, sampleRate: Int, nowNanos: Long): Long {
        val base = maxOf(lowWaterFrames, minOf(floorFrames(sampleRate), maxFrames))
        if (queued < base || queued >= maxFrames || !stalled(nowNanos)) return base
        if (stalledAtFrames != NONE && nowNanos - probeNanos < PROBE_STEP_NANOS) return base
        if (stalledAtFrames != NONE && queued >= stalledAtFrames + PROBE_REACH_MS * sampleRate / 1000L) return base
        noteProbe(queued, nowNanos)
        return minOf(queued + PROBE_STEP_MS * sampleRate / 1000L, maxFrames)
    }

    private fun confirm(stalledAt: Long, queuedBeforeMove: Long, sampleRate: Int, nowNanos: Long): Long {
        val near = SAME_LEVEL_MS * sampleRate / 1000L
        val follows = firstStallFrames != NONE && nowNanos - confirmedNanos <= REPEAT_NANOS &&
            kotlin.math.abs(stalledAt - firstStallFrames) <= near
        if (follows) {
            confirmations++
        } else {
            firstStallFrames = stalledAt
            confirmations = 1
        }
        confirmedNanos = nowNanos
        if (confirmations < CONFIRMATIONS_NEEDED) return 0L
        firstStallFrames = NONE
        confirmations = 0
        val reach = stalledAt + PROBE_REACH_MS * sampleRate / 1000L
        val floorFrames = minOf(maxOf(queuedBeforeMove, stalledAt), reach) + MARGIN_MS * sampleRate / 1000L
        val ms = minOf(floorFrames * 1000L / sampleRate, MAX_FLOOR_MS)
        if (ms <= memory.floorMs) return 0L
        memory.floorMs = ms
        return ms
    }

    companion object {
        const val IDLE_NANOS = 300_000_000L
        const val CONFIRM_NANOS = 300_000_000L
        const val REPEAT_NANOS = 4_000_000_000L
        const val PROBE_STEP_NANOS = 40_000_000L
        const val PROBE_STEP_MS = 20L
        const val PROBE_REACH_MS = 100L
        const val MARGIN_MS = 20L
        const val SAME_LEVEL_MS = 40L
        const val MAX_FLOOR_MS = 480L
        const val CONFIRMATIONS_NEEDED = 3
        const val PLAY_CAP_STEP_MS = 100L
        const val PLAY_CAP_MAX_MS = 440L
        private const val NO_HEAD = Long.MIN_VALUE
        private const val NONE = -1L
    }
}
