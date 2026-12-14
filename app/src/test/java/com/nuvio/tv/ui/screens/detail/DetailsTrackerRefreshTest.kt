package com.nuvio.tv.ui.screens.detail

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailsTrackerRefreshTest {
    @Test fun firstOpenAsksNothing() {
        assertFalse(trackerRefreshOnReturn(playbackStopsWhenLeft = null, playbackStopsNow = 3))
    }

    @Test fun backWithoutPlayingAsksNothing() {
        assertFalse(trackerRefreshOnReturn(playbackStopsWhenLeft = 3, playbackStopsNow = 3))
    }

    @Test fun backFromThePlayerAsksTheTrackers() {
        assertTrue(trackerRefreshOnReturn(playbackStopsWhenLeft = 3, playbackStopsNow = 4))
    }
}
