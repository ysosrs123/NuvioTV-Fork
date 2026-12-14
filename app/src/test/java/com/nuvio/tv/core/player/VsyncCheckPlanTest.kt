package com.nuvio.tv.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VsyncCheckPlanTest {
    @Test
    fun switchCountStarts25SecondsAfterTheSwitch() {
        assertEquals(25_000L, VsyncCheckPlan.afterSwitchDelayMs() + 4_000L)
    }

    @Test
    fun resumeCountWaitsTenSeconds() {
        assertEquals(10_000L, VsyncCheckPlan.afterResumeDelayMs(pausedForMs = 8_000, nowMs = 100_000, lastResumeCheckMs = null))
    }

    @Test
    fun veryShortPauseIsNotChecked() {
        assertNull(VsyncCheckPlan.afterResumeDelayMs(pausedForMs = 500, nowMs = 100_000, lastResumeCheckMs = null))
    }

    @Test
    fun atMostOneResumeCountPerMinute() {
        assertNull(VsyncCheckPlan.afterResumeDelayMs(5_000, nowMs = 130_000, lastResumeCheckMs = 100_000))
        assertNull(VsyncCheckPlan.afterResumeDelayMs(5_000, nowMs = 159_999, lastResumeCheckMs = 100_000))
        assertEquals(10_000L, VsyncCheckPlan.afterResumeDelayMs(5_000, nowMs = 160_000, lastResumeCheckMs = 100_000))
    }

    @Test
    fun onlyRunsWhileVideoPlays() {
        assertTrue(VsyncCheckPlan.runsNow(isPlaying = true, hasVideo = true))
        assertFalse(VsyncCheckPlan.runsNow(isPlaying = false, hasVideo = true))
        assertFalse(VsyncCheckPlan.runsNow(isPlaying = true, hasVideo = false))
    }

    @Test
    fun checkLineKeepsTheFieldsOfTheSwitchLine() {
        val reading = DisplayRefreshMeter.Reading(24.124f, 23.976f, seamless = true, ticks = 97, reliable = false)
        assertEquals(
            "vsync_check moment=after_switch_25s measured hz=24.124 androidHz=23.976 seamless=true differs=false reliable=false ticks=97 irregular=31%",
            DisplayRefreshMeter.checkLine(VsyncMoment.AFTER_SWITCH, reading, 97, 31)
        )
        assertEquals(
            "vsync_check moment=after_resume measured hz=n/a ticks=12 irregular=0%",
            DisplayRefreshMeter.checkLine(VsyncMoment.AFTER_RESUME, null, 12, 0)
        )
    }
}
