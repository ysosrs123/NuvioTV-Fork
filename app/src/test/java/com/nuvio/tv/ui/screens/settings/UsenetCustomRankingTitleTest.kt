package com.nuvio.tv.ui.screens.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class UsenetCustomRankingTitleTest {

    private val presets = listOf("Current sorting", "Balanced", "Best Quality", "Smaller Files", "1080p / SDR")

    @Test
    fun aCustomProfileNamedLikeAPresetReadsAsCustom() {
        assertEquals("Custom profile", customRankingTitle("Best Quality", presets, "Custom profile"))
        assertEquals("Custom profile", customRankingTitle(" best quality ", presets, "Custom profile"))
    }

    @Test
    fun aBlankNameReadsAsCustom() {
        assertEquals("Custom profile", customRankingTitle("  ", presets, "Custom profile"))
    }

    @Test
    fun anOwnNameIsKept() {
        assertEquals("Anime remuxes", customRankingTitle("Anime remuxes", presets, "Custom profile"))
    }
}
