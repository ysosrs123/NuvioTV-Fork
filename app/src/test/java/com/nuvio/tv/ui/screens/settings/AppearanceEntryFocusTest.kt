package com.nuvio.tv.ui.screens.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceEntryFocusTest {
    @Test
    fun `Original page lands on the first row`() {
        assertTrue(experienceRowTakesEntryFocus(isV2 = false, returnToAtmosphere = false))
        assertTrue(experienceRowTakesEntryFocus(isV2 = false, returnToAtmosphere = true))
    }

    @Test
    fun `Arc page lands on the first row unless coming back from Atmosphere`() {
        assertTrue(experienceRowTakesEntryFocus(isV2 = true, returnToAtmosphere = false))
        assertFalse(experienceRowTakesEntryFocus(isV2 = true, returnToAtmosphere = true))
    }
}
