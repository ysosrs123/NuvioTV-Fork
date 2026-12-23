package com.nuvio.tv.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceBadgeRowFillTest {
    @Test fun `chips fill in from the first one and all are there at the end`() {
        for (index in 0..12) {
            assertEquals(0f, sourceChipAlpha(0f, index), 0f)
            assertEquals(1f, sourceChipAlpha(1f, index), 0.001f)
        }
        assertTrue(sourceChipAlpha(0.2f, 0) > sourceChipAlpha(0.2f, 1))
        assertTrue(sourceChipAlpha(0.2f, 1) > sourceChipAlpha(0.2f, 2))
    }

    @Test fun `the light is on the outline it passes and off the far ones`() {
        assertEquals(1f, sourceSweepLight(0.5f, 0.5f), 0f)
        assertEquals(0f, sourceSweepLight(0f, 0.5f), 0f)
        assertTrue(sourceSweepLight(0.45f, 0.5f) in 0.5f..1f)
    }
}
