package com.nuvio.tv.ui.screens.home

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContinueWatchingBuildUnchangedTest {
    private data class Inputs(val progress: List<String>, val profile: Int, val trigger: Int)

    @Test fun backOnHomeWithNothingChangedKeepsTheRow() {
        assertTrue(continueWatchingBuildUnchanged(Inputs(listOf("a"), 1, 0), Inputs(listOf("a"), 1, 0), rowShown = true))
    }

    @Test fun anyChangeBuildsAgain() {
        val last = Inputs(listOf("a"), 1, 0)
        assertFalse(continueWatchingBuildUnchanged(Inputs(listOf("a", "b"), 1, 0), last, rowShown = true))
        assertFalse(continueWatchingBuildUnchanged(Inputs(listOf("a"), 2, 0), last, rowShown = true))
        assertFalse(continueWatchingBuildUnchanged(Inputs(listOf("a"), 1, 1), last, rowShown = true))
    }

    @Test fun theFirstBuildAndAnEmptyRowAlwaysBuild() {
        assertFalse(continueWatchingBuildUnchanged(Inputs(listOf("a"), 1, 0), null, rowShown = true))
        assertFalse(continueWatchingBuildUnchanged(Inputs(listOf("a"), 1, 0), Inputs(listOf("a"), 1, 0), rowShown = false))
    }
}
