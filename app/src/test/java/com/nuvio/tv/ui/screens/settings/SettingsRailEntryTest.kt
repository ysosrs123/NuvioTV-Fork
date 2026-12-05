package com.nuvio.tv.ui.screens.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsRailEntryTest {
    @Test
    fun rightOnAPageGoesToItsFirstRow() {
        assertEquals(RailEntry.FIRST_ROW, railSideEntry(pressedRight = true, isRtl = false, paneBehind = false, qualityRulesOpen = false))
    }

    @Test
    fun leftStaysWithTheMenu() {
        assertEquals(RailEntry.NONE, railSideEntry(pressedRight = false, isRtl = false, paneBehind = false, qualityRulesOpen = false))
    }

    @Test
    fun aPageStillCatchingUpIsShownFirst() {
        assertEquals(RailEntry.PENDING_PANE, railSideEntry(pressedRight = true, isRtl = false, paneBehind = true, qualityRulesOpen = true))
    }

    @Test
    fun openQualityRulesIsEnteredAtItsOwnFirstRow() {
        assertEquals(RailEntry.QUALITY_RULES, railSideEntry(pressedRight = true, isRtl = false, paneBehind = false, qualityRulesOpen = true))
    }

    @Test
    fun rightToLeftEntersWithLeft() {
        assertEquals(RailEntry.FIRST_ROW, railSideEntry(pressedRight = false, isRtl = true, paneBehind = false, qualityRulesOpen = false))
        assertEquals(RailEntry.NONE, railSideEntry(pressedRight = true, isRtl = true, paneBehind = false, qualityRulesOpen = false))
    }

    @Test
    fun anEntryWithItsOwnScreenKeepsFocusOnTheMenu() {
        assertEquals(
            RailEntry.STAY,
            railSideEntry(pressedRight = true, isRtl = false, paneBehind = false, qualityRulesOpen = false, opensOwnScreen = true)
        )
        assertEquals(
            RailEntry.NONE,
            railSideEntry(pressedRight = false, isRtl = false, paneBehind = false, qualityRulesOpen = false, opensOwnScreen = true)
        )
    }
}
