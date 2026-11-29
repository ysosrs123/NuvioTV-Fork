package com.nuvio.tv.core.player

import org.junit.Assert.assertEquals
import org.junit.Test

class StableScanCacheTest {

    @Test
    fun `a stable scan runs once`() {
        var scans = 0
        val cache = StableScanCache { scans++; StableScanCache.Scan(listOf("c2.dv"), stable = true) }
        repeat(5) { assertEquals(listOf("c2.dv"), cache.get()) }
        assertEquals(1, scans)
    }

    @Test
    fun `an empty stable answer is kept too`() {
        var scans = 0
        val cache = StableScanCache { scans++; StableScanCache.Scan(emptyList<String>(), stable = true) }
        cache.get()
        cache.get()
        assertEquals(1, scans)
    }

    @Test
    fun `a scan with a failed probe is asked again until one is stable`() {
        var scans = 0
        val cache = StableScanCache {
            scans++
            if (scans < 3) StableScanCache.Scan(emptyList(), stable = false)
            else StableScanCache.Scan(listOf("c2.dv"), stable = true)
        }
        assertEquals(emptyList<String>(), cache.get())
        assertEquals(emptyList<String>(), cache.get())
        assertEquals(listOf("c2.dv"), cache.get())
        assertEquals(listOf("c2.dv"), cache.get())
        assertEquals(3, scans)
    }
}
