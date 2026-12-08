package com.nuvio.tv.ui.screens.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackHintSwitchTest {
    @Test fun `switch off offers to turn report buttons on`() {
        assertTrue(playbackHintNeedsSwitch(switchOn = false, reportsAvailable = true))
    }

    @Test fun `switch on keeps the plain hint`() {
        assertFalse(playbackHintNeedsSwitch(switchOn = true, reportsAvailable = true))
    }

    @Test fun `no offer when the build has no reports`() {
        assertFalse(playbackHintNeedsSwitch(switchOn = false, reportsAvailable = false))
        assertFalse(playbackHintNeedsSwitch(switchOn = true, reportsAvailable = false))
    }
}
