package com.nuvio.tv.core.player

enum class VsyncMoment(val label: String) {
    AFTER_SWITCH("after_switch_25s"),
    AFTER_RESUME("after_resume")
}

/** When the screen's tick count is repeated during playback. */
object VsyncCheckPlan {
    private const val SWITCH_CHECK_AT_MS = 25_000L
    private const val SWITCH_READING_MS = 4_000L
    private const val RESUME_DELAY_MS = 10_000L
    private const val MIN_PAUSE_MS = 2_000L
    private const val MIN_RESUME_GAP_MS = 60_000L

    /** Delay from the finished switch reading, which ends four seconds after the switch, so the count starts 25 s after it. */
    fun afterSwitchDelayMs(): Long = SWITCH_CHECK_AT_MS - SWITCH_READING_MS

    /** Delay before the count after a resume, or null for a pause too short to matter or a count already taken within a minute. */
    fun afterResumeDelayMs(pausedForMs: Long, nowMs: Long, lastResumeCheckMs: Long?): Long? {
        if (pausedForMs < MIN_PAUSE_MS) return null
        if (lastResumeCheckMs != null && nowMs - lastResumeCheckMs < MIN_RESUME_GAP_MS) return null
        return RESUME_DELAY_MS
    }

    fun runsNow(isPlaying: Boolean, hasVideo: Boolean): Boolean = isPlaying && hasVideo
}
