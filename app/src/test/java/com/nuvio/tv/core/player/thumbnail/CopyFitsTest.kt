package com.nuvio.tv.core.player.thumbnail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CopyFitsTest {
    private class Memory : HardwareFailureMemory {
        val map = HashMap<String, String>()
        override fun get(key: String): String? = map[key]
        override fun put(key: String, value: String) { map[key] = value }
    }

    private val mb = 1024L * 1024L

    @Test
    fun aCopyThatFittedComesFirstAndOnesThatDidNotComeLast() {
        val memory = Memory()
        val fits = CopyFits(memory) { 1L }
        fits.note("film", 1513L * mb + 12_345, true)
        fits.note("film", 2876L * mb, false)
        // Listed sizes are rounded.
        assertEquals(true, fits.fits("film", 1513L * mb))
        assertEquals(false, fits.fits("film", 2880L * mb))
        assertNull(fits.fits("film", 1202L * mb))
        assertNull(fits.fits("another film", 1513L * mb))
        assertNull(fits.fits("film", null))
        // Kept across runs.
        assertEquals(true, CopyFits(memory) { 2L }.fits("film", 1513L * mb))
    }
}
