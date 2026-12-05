package com.nuvio.tv.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StreamAddonFanOutTest {
    private val mb = 1024L * 1024

    @Test
    fun `a 2 GB box with many add-ons asks eight at a time`() {
        assertEquals(8, StreamAddonFanOut.limit(1_900 * mb, 16))
        assertEquals(8, StreamAddonFanOut.limit(1_900 * mb, 30))
        assertEquals(8, StreamAddonFanOut.limit(2_559 * mb, 40))
    }

    @Test
    fun `up to fifteen add-ons are all asked at once on any box`() {
        assertNull(StreamAddonFanOut.limit(900 * mb, 15))
        assertNull(StreamAddonFanOut.limit(1_900 * mb, 5))
    }

    @Test
    fun `bigger boxes and unknown memory keep asking everything at once`() {
        assertNull(StreamAddonFanOut.limit(2_560 * mb, 30))
        assertNull(StreamAddonFanOut.limit(3_715 * mb, 60))
        assertNull(StreamAddonFanOut.limit(0, 30))
    }
}
