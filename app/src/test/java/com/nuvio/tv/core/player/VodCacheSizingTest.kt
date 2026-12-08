package com.nuvio.tv.core.player

import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.VodCacheSizeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VodCacheSizingTest {
    private val mb = 1024L * 1024L
    private val gb = 1024L * mb
    private val hardMax = PlayerSettings.MAX_VOD_CACHE_SIZE_MB * mb

    private fun auto(free: Long) = VodCacheSizing.resolveMaxBytes(free, VodCacheSizeMode.AUTO, 500)
    private fun manual(free: Long, sizeMb: Int) = VodCacheSizing.resolveMaxBytes(free, VodCacheSizeMode.MANUAL, sizeMb)

    @Test fun `no cache at or below the reserve`() {
        for (free in listOf(0L, 500L * mb, 950L * mb, gb)) {
            assertEquals(0L, VodCacheSizing.runtimeUpperBoundBytes(free, hardMax))
            assertEquals(0L, auto(free))
            assertEquals(0L, manual(free, 500))
        }
    }

    @Test fun `no cache until the minimum fits above the reserve`() {
        assertEquals(0L, auto(gb + 99L * mb))
        assertEquals(100L * mb, auto(gb + 100L * mb))
        assertEquals(0L, manual(gb + 50L * mb, 500))
    }

    @Test fun `the ceiling rises smoothly above the reserve`() {
        var previous = 0L
        for (freeMb in 900L..1300L step 10L) {
            val ceiling = VodCacheSizing.runtimeUpperBoundBytes(freeMb * mb, hardMax)
            assertTrue("free=$freeMb", ceiling >= previous && ceiling - previous <= 10L * mb)
            previous = ceiling
        }
    }

    @Test fun `always leaves the reserve free`() {
        for (freeMb in listOf(1124L, 1500L, 3000L, 8000L)) {
            val free = freeMb * mb
            assertTrue(free - auto(free) >= gb)
            assertTrue(free - manual(free, 65_536) >= gb)
        }
    }

    @Test fun `the manual slider uses the same ceiling`() {
        assertEquals(PlayerSettings.MIN_VOD_CACHE_SIZE_MB, VodCacheSizing.manualMaxMb(950L * mb))
        assertEquals(PlayerSettings.MIN_VOD_CACHE_SIZE_MB, VodCacheSizing.manualMaxMb(gb + 50L * mb))
        assertEquals(500, VodCacheSizing.manualMaxMb(gb + 500L * mb))
        assertEquals(PlayerSettings.MAX_VOD_CACHE_SIZE_MB, VodCacheSizing.manualMaxMb(200L * gb))
    }
}
