package com.nuvio.tv.ui.v2.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PopupWarmUpTest {
    @Test
    fun `warms up only on Home, with live blur, in Cinematic Glass, outside playback`() {
        assertTrue(PopupWarmUp.eligible(onHome = true, liveBlur = true, cinematic = true, playback = false))
        assertFalse(PopupWarmUp.eligible(onHome = false, liveBlur = true, cinematic = true, playback = false))
        assertFalse(PopupWarmUp.eligible(onHome = true, liveBlur = false, cinematic = true, playback = false))
        assertFalse(PopupWarmUp.eligible(onHome = true, liveBlur = true, cinematic = false, playback = false))
        assertFalse(PopupWarmUp.eligible(onHome = true, liveBlur = true, cinematic = true, playback = true))
    }

    @Test
    fun `it waits for Home to settle and stays short`() {
        assertTrue(PopupWarmUp.SETTLE_MS >= 2000L)
        assertTrue(PopupWarmUp.FRAMES in 1..5)
    }

    @Test
    fun `the Obsidian Live program is built only on Home with Obsidian where Live can run`() {
        assertTrue(PopupWarmUp.obsidianLiveEligible(onHome = true, obsidian = true, live = true))
        assertFalse(PopupWarmUp.obsidianLiveEligible(onHome = false, obsidian = true, live = true))
        assertFalse(PopupWarmUp.obsidianLiveEligible(onHome = true, obsidian = false, live = true))
        assertFalse(PopupWarmUp.obsidianLiveEligible(onHome = true, obsidian = true, live = false))
    }
}
