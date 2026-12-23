package com.nuvio.tv.data.trailer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrailerPageFallbackTest {
    private val mb = 1024L * 1024L

    @Test
    fun `two gigabyte stick gets no page fallback`() {
        assertFalse(TrailerPageFallback.allowed(1900 * mb, 900 * mb, lowMemory = false))
    }

    @Test
    fun `larger box with room keeps the fallback`() {
        assertTrue(TrailerPageFallback.allowed(3800 * mb, 1500 * mb, lowMemory = false))
    }

    @Test
    fun `larger box short of memory skips it`() {
        assertFalse(TrailerPageFallback.allowed(3800 * mb, 300 * mb, lowMemory = false))
        assertFalse(TrailerPageFallback.allowed(3800 * mb, 1500 * mb, lowMemory = true))
    }

    @Test
    fun `unknown memory keeps the fallback`() {
        assertTrue(TrailerPageFallback.allowed(0L, 0L, lowMemory = false))
    }
}
