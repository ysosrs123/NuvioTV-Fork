package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreparingLimitTest {
    @Test fun firesOnlyForTheSameStartStillOnScreenWithNothingShown() {
        assertTrue(PreparingLimit.shouldFire(sameStart = true, firstFrame = false, errorShown = false, inBackground = false))
        assertFalse(PreparingLimit.shouldFire(sameStart = false, firstFrame = false, errorShown = false, inBackground = false))
        assertFalse(PreparingLimit.shouldFire(sameStart = true, firstFrame = true, errorShown = false, inBackground = false))
        assertFalse(PreparingLimit.shouldFire(sameStart = true, firstFrame = false, errorShown = true, inBackground = false))
        assertFalse(PreparingLimit.shouldFire(sameStart = true, firstFrame = false, errorShown = false, inBackground = true))
    }

    @Test fun theLimitEndsTheStartItWasArmedForOnce() {
        val mark = PreparingLimitMark()
        mark.arm(7)
        assertTrue(mark.fire(7))
        assertFalse(mark.fire(7))
    }

    @Test fun aBuildBeforeTheLimitGoesAheadAndTheLimitCanNoLongerFire() {
        val mark = PreparingLimitMark()
        mark.arm(7)
        assertFalse(mark.passBuild(7))
        assertFalse(mark.fire(7))
    }

    @Test fun aStartThatWakesUpAfterTheLimitDoesNotBuild() {
        val mark = PreparingLimitMark()
        mark.arm(7)
        mark.fire(7)
        assertTrue(mark.passBuild(7))
    }

    @Test fun aNewerStartIsNotEndedByTheOldLimitAndBuildsFreely() {
        val mark = PreparingLimitMark()
        mark.arm(7)
        assertFalse(mark.fire(6))
        mark.fire(7)
        mark.arm(8)
        assertFalse(mark.passBuild(8))
        assertFalse(mark.passBuild(7))
    }
}
