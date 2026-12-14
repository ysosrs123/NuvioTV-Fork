package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoSyncHasWorkTest {
    @Test fun nothingToTimeWithoutAddOnOrStreamSubtitles() {
        assertFalse(autoSyncHasWork(addonSubtitlesOn = false, streamBroughtSubtitles = false))
    }

    @Test fun addOnSubtitlesOrTheStreamsOwnArmIt() {
        assertTrue(autoSyncHasWork(addonSubtitlesOn = true, streamBroughtSubtitles = false))
        assertTrue(autoSyncHasWork(addonSubtitlesOn = false, streamBroughtSubtitles = true))
    }
}
