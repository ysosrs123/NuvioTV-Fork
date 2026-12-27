package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PickerPanelTest {
    @Test
    fun `text shrinks from the usual interface scale up, and never on a smaller one`() {
        assertTrue(pickerTextShrinks(screenWidthDp = 960, scalePercent = 100))
        assertTrue(pickerTextShrinks(screenWidthDp = 960, scalePercent = 115))
        assertFalse(pickerTextShrinks(screenWidthDp = 960, scalePercent = 95))
        assertFalse(pickerTextShrinks(screenWidthDp = 960, scalePercent = 75))
        assertFalse("a box with a finer screen", pickerTextShrinks(screenWidthDp = 1280, scalePercent = 100))
        assertTrue(pickerTextShrinks(screenWidthDp = 1280, scalePercent = 135))
    }
}
