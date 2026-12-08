package com.nuvio.tv.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Test

class DrawerNavigationDelayTest {

    @Test
    fun `v2 without live blur navigates after frames`() {
        assertEquals(0L, drawerNavigationDelayMs(isV2 = true, liveBlur = false, closeDurationMs = 385))
    }

    @Test
    fun `v2 with live blur waits for the menu to close`() {
        assertEquals(417L, drawerNavigationDelayMs(isV2 = true, liveBlur = true, closeDurationMs = 385))
    }

    @Test
    fun `original interface keeps the full wait`() {
        assertEquals(417L, drawerNavigationDelayMs(isV2 = false, liveBlur = false, closeDurationMs = 385))
    }
}
