package com.nuvio.tv.core.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameRateRestoreAfterDecoderTest {

    @Test
    fun aDelayedRestoreRuns_whenNothingChanged() {
        assertTrue(FrameRateUtils.restoreStillWanted(askedAtSchedule = 1_000L, askedNow = 1_000L, activityGone = false))
    }

    @Test
    fun aModeAnotherFilmAskedFor_isLeftAlone() {
        assertFalse(FrameRateUtils.restoreStillWanted(askedAtSchedule = 1_000L, askedNow = 1_450L, activityGone = false))
    }

    @Test
    fun noRestore_onceTheActivityIsGone() {
        assertFalse(FrameRateUtils.restoreStillWanted(askedAtSchedule = 1_000L, askedNow = 1_000L, activityGone = true))
    }
}
