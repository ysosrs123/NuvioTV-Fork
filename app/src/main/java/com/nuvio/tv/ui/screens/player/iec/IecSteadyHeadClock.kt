package com.nuvio.tv.ui.screens.player.iec

import kotlin.math.abs

/**
 * The head position averaged over a few seconds, so a driver that reports it in big steps still gives the picture a
 * steady clock. Lossless streams use it from the start; on others it watches the position and takes over once it keeps
 * jumping against the wall clock.
 */
internal class IecSteadyHeadClock(
    /**
     * `adb shell setprop debug.nuvio.iec.steady 1` starts it engaged on every guarded track; `off` declines the start
     * engage, so only the jump watch can take over, as before lossless sound started steady. Read once per track.
     */
    private val setting: () -> String? = ::propertySetting
) {
    var forcedForTrack = false
        private set

    var offForTrack = false
        private set

    @Volatile
    var engaged = false
        private set

    /** Engaged from the start by choice or by the setting, not because the position proved jumpy. */
    @Volatile
    var engagedAtStart = false
        private set

    init {
        readSetting()
    }

    private var settleFromUs = UNSET
    private var windowStartUs = UNSET
    private var windowStartPositionUs = UNSET
    private val rough = ArrayDeque<Boolean>()

    private val offsets = LongArray(OFFSET_SAMPLES)
    private var offsetCount = 0
    private var offsetNext = 0
    private var lastOffsetAtUs = UNSET
    private var lastHeadUs = UNSET
    private var stillHeadUs = UNSET
    private var headMovedAtUs = UNSET

    /** Lossless streams take the steady clock from their first position: the plain one hands frames over unevenly. */
    fun engageAtStart() {
        if (engaged || offForTrack) return
        engaged = true
        engagedAtStart = true
    }

    fun observe(nowUs: Long, positionUs: Long, playing: Boolean) {
        if (engaged) return
        if (!playing) {
            resetWatch()
            return
        }
        if (settleFromUs == UNSET) settleFromUs = nowUs + SETTLE_US
        if (nowUs < settleFromUs) return
        if (windowStartUs == UNSET) {
            windowStartUs = nowUs
            windowStartPositionUs = positionUs
            return
        }
        val wallUs = nowUs - windowStartUs
        if (wallUs < WINDOW_US) return
        val driftUs = abs((positionUs - windowStartPositionUs) - wallUs)
        windowStartUs = nowUs
        windowStartPositionUs = positionUs
        // A gap this big is a stall or a seek, not a jumpy clock.
        if (driftUs > IMPLAUSIBLE_DRIFT_US || wallUs > 2 * WINDOW_US) return
        rough.addLast(driftUs >= ROUGH_DRIFT_US)
        if (rough.size > WINDOWS) rough.removeFirst()
        if (rough.count { it } >= ROUGH_WINDOWS_TO_ENGAGE) engaged = true
    }

    fun positionUs(nowUs: Long, headUs: Long, playing: Boolean): Long {
        if (!playing) {
            clearOffsets()
            return headUs
        }
        val last = lastHeadUs
        if (last != UNSET && abs(headUs - last) > SNAP_US) clearOffsets()
        if (headUs != lastHeadUs || headMovedAtUs == UNSET) headMovedAtUs = nowUs
        // A dropout mid-play: the head stops for longer than any driver step, so start over instead of running on.
        if (offsetCount > 0 && nowUs - headMovedAtUs > STALL_US) clearOffsets()
        lastHeadUs = headUs
        // While the output starts after a reset the head stands still as the wall clock runs on; averaging those
        // reads would put the picture ahead of the sound for seconds, so follow the head until it moves.
        if (offsetCount == 0) {
            if (stillHeadUs == UNSET) stillHeadUs = headUs
            if (headUs == stillHeadUs) return headUs.coerceAtLeast(0L)
        }
        if (lastOffsetAtUs == UNSET || nowUs - lastOffsetAtUs >= OFFSET_INTERVAL_US) {
            offsets[offsetNext] = headUs - nowUs
            offsetNext = (offsetNext + 1) % OFFSET_SAMPLES
            if (offsetCount < OFFSET_SAMPLES) offsetCount++
            lastOffsetAtUs = nowUs
        }
        var sum = 0L
        for (i in 0 until offsetCount) sum += offsets[i]
        return (nowUs + sum / offsetCount).coerceAtLeast(0L)
    }

    /** A pause or a seek: the watch and the average start over, the decision stands. */
    fun reset() {
        resetWatch()
        clearOffsets()
    }

    fun release() {
        reset()
        rough.clear()
        readSetting()
    }

    private fun readSetting() {
        val value = setting()
        forcedForTrack = value == "1"
        offForTrack = value == "off"
        engaged = forcedForTrack
        engagedAtStart = forcedForTrack
    }

    private fun resetWatch() {
        settleFromUs = UNSET
        windowStartUs = UNSET
        windowStartPositionUs = UNSET
    }

    private fun clearOffsets() {
        offsetCount = 0
        offsetNext = 0
        lastOffsetAtUs = UNSET
        lastHeadUs = UNSET
        stillHeadUs = UNSET
        headMovedAtUs = UNSET
    }

    companion object {
        private const val FORCE_PROPERTY = "debug.nuvio.iec.steady"

        fun propertySetting(): String? = runCatching {
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                .invoke(null, FORCE_PROPERTY) as? String
        }.getOrNull()

        private const val UNSET = Long.MIN_VALUE
        const val SETTLE_US = 5_000_000L
        const val WINDOW_US = 1_000_000L
        const val WINDOWS = 8
        const val ROUGH_WINDOWS_TO_ENGAGE = 4
        const val ROUGH_DRIFT_US = 100_000L
        const val IMPLAUSIBLE_DRIFT_US = 2_000_000L
        const val SNAP_US = 2_000_000L
        const val STALL_US = 1_500_000L
        const val OFFSET_INTERVAL_US = 100_000L
        const val OFFSET_SAMPLES = 40
    }
}
