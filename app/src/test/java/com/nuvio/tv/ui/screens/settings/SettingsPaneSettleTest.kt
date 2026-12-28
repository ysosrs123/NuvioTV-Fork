package com.nuvio.tv.ui.screens.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsPaneSettleTest {
    @Test fun `moving along the menu waits before building the next options`() {
        assertEquals(
            SETTINGS_PANE_SETTLE_MS,
            settingsPaneSettleMs(SettingsCategory.APPEARANCE, SettingsCategory.LAYOUT, movingAlongMenu = true)
        )
    }

    @Test fun `opening a category shows its options at once`() {
        assertEquals(0L, settingsPaneSettleMs(SettingsCategory.APPEARANCE, SettingsCategory.LAYOUT, movingAlongMenu = false))
    }

    @Test fun `options already showing the category never wait`() {
        assertEquals(0L, settingsPaneSettleMs(SettingsCategory.PLAYBACK, SettingsCategory.PLAYBACK, movingAlongMenu = true))
    }

    @Test fun `quick presses begin no page between two of them`() {
        fun wait(since: Long) = settingsPaneSettleMs(SettingsCategory.APPEARANCE, SettingsCategory.LAYOUT, movingAlongMenu = true, sinceLastMove = since)
        assertEquals(SETTINGS_PANE_SETTLE_QUICK_MS, wait(120L))
        assertEquals(SETTINGS_PANE_SETTLE_MS, wait(250L))
        assertEquals(0L, settingsPaneSettleMs(SettingsCategory.PLAYBACK, SettingsCategory.PLAYBACK, movingAlongMenu = true, sinceLastMove = 50L))
    }

    @Test fun `the wait stays short enough to feel immediate`() {
        assert(SETTINGS_PANE_SETTLE_MS in 100L..200L)
    }

    @Test fun `options already showing the category take focus on the next frame`() {
        assertEquals(0L, settingsPaneFocusDelayMs(handover = false))
    }

    @Test fun `a page swapped inside the options keeps the short wait`() {
        assertEquals(SETTINGS_DETAIL_FOCUS_DELAY_MS, settingsPaneFocusDelayMs(handover = true))
    }
}
