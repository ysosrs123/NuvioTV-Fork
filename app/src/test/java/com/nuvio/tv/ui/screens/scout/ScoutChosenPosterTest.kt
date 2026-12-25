package com.nuvio.tv.ui.screens.scout

import org.junit.Assert.assertEquals
import org.junit.Test

class ScoutChosenPosterTest {
    @Test
    fun scoutsPosterStaysUnderneathOnlyUntilTheChosenOneIsReady() {
        assertEquals(listOf("scout", "own"), scoutPosterLayers(shown = "scout", wanted = "own"))
        assertEquals(listOf("own"), scoutPosterLayers(shown = "own", wanted = "own"))
    }

    @Test
    fun aTitleWithoutAPosterDrawsWhatThereIs() {
        assertEquals(listOf("own"), scoutPosterLayers(shown = null, wanted = "own"))
        assertEquals(emptyList<String>(), scoutPosterLayers(shown = null, wanted = null))
    }
}
