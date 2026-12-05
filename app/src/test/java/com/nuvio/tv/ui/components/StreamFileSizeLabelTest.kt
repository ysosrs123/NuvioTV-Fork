package com.nuvio.tv.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class StreamFileSizeLabelTest {

    @Test
    fun `counts in units of 1024 by default`() {
        assertEquals("54.2" to true, fileSizeBadgeNumber(58_200_000_000L))
        assertEquals("1.0" to true, fileSizeBadgeNumber(1024L * 1024 * 1024))
        assertEquals("512" to false, fileSizeBadgeNumber(512L * 1024 * 1024))
    }

    @Test
    fun `counts in units of 1000 for a source that writes sizes that way`() {
        assertEquals("58.2" to true, fileSizeBadgeNumber(58_200_000_000L, decimal = true))
        assertEquals("850" to false, fileSizeBadgeNumber(850_000_000L, decimal = true))
        assertEquals("1.0" to true, fileSizeBadgeNumber(1_000_000_000L, decimal = true))
    }
}
