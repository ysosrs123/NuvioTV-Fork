package com.nuvio.tv.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MemoryHoldersTest {
    @Test fun `every holder that is known gets its part`() {
        assertEquals(
            "images 48 of 96 MB, home rows 14 / 1180 items, sources 312, watched 11104, progress 597",
            MemoryHolders.format(48L shl 20, 96L shl 20, 14, 1180, 312, 11104, 597)
        )
    }

    @Test fun `unknown holders are left out`() {
        assertEquals("images 0 MB, sources 0", MemoryHolders.format(0L, null, null, 50, 0, null, -1))
        assertEquals("home rows 3", MemoryHolders.format(null, 96L shl 20, 3, null, null, null, null))
    }

    @Test fun `nothing known gives no line`() {
        assertNull(MemoryHolders.format(null, null, null, null, null, null, null))
        assertNull(MemoryHolders.format(-1L, -1L, -1, -1, -1, -1, -1))
    }
}
