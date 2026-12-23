package com.nuvio.tv.ui.screens.player

import java.util.Locale

/**
 * Notices a sound output that plays much faster than asked, such as 48 kHz sound taken at 192 kHz. Every one of
 * [windowsNeeded] windows in a row has to be fast, so a clock that steps forward once is not one. Reports once.
 */
internal class RacingClockWatch(
    private val windowMs: Long = 1_000L,
    private val windowsNeeded: Int = 4,
    private val minRatio: Float = 1.5f
) {
    private var reported = false
    @Volatile
    private var started = false
    private var speed = 1f
    private var firstWallMs = 0L
    private var firstPositionMs = 0L
    private var windowWallMs = 0L
    private var windowPositionMs = 0L
    private var fastWindows = 0

    fun restart() {
        started = false
    }

    /** The measured rate, where 1 is normal speed, the first time the clock is found racing; null otherwise. */
    fun onReading(nowMs: Long, positionMs: Long, askedSpeed: Float): Float? {
        if (reported || askedSpeed <= 0f) return null
        if (!started || askedSpeed != speed || positionMs < windowPositionMs) {
            begin(nowMs, positionMs, askedSpeed)
            return null
        }
        val wallMs = nowMs - windowWallMs
        if (wallMs < windowMs) return null
        if (positionMs - windowPositionMs < wallMs * askedSpeed * minRatio) {
            begin(nowMs, positionMs, askedSpeed)
            return null
        }
        windowWallMs = nowMs
        windowPositionMs = positionMs
        fastWindows += 1
        if (fastWindows < windowsNeeded) return null
        reported = true
        return (positionMs - firstPositionMs).toFloat() / (nowMs - firstWallMs)
    }

    private fun begin(nowMs: Long, positionMs: Long, askedSpeed: Float) {
        started = true
        speed = askedSpeed
        firstWallMs = nowMs
        firstPositionMs = positionMs
        windowWallMs = nowMs
        windowPositionMs = positionMs
        fastWindows = 0
    }
}

/** [requestedRateHz] is the rate Android was asked for; the box's real output rate cannot be read. */
internal fun racingClockLine(
    rate: Float,
    askedSpeed: Float,
    requestedRateHz: Int?,
    outputEncoding: String?,
    msSinceOutputChange: Long?,
    msSinceProbe: Long?
): String = "racing rate=${String.format(Locale.US, "%.2f", rate)} asked=$askedSpeed " +
    "requestedRateHz=${requestedRateHz ?: "unknown"} encoding=${outputEncoding ?: "unknown"} " +
    "outputChangedMsAgo=${msSinceOutputChange ?: "never"} probeClosedMsAgo=${msSinceProbe ?: "never"}"
