package com.nuvio.tv.core.util

import com.nuvio.tv.core.network.ArcHttpDispatchers
import com.nuvio.tv.core.player.thumbnail.MemoryGovernor
import com.nuvio.tv.ui.screens.player.ParallelRangeDataSource
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProcessLimitsTest {
    private val mb = 1024L * 1024

    private fun assertSameAs32Bit(full: Boolean, totalMb: Long) {
        assertEquals(ParallelRangeDataSource.playbackWorkerCount(false), ParallelRangeDataSource.playbackWorkerCount(full))
        assertEquals(ParallelRangeDataSource.playbackWorkerKeepAliveSeconds(false),
            ParallelRangeDataSource.playbackWorkerKeepAliveSeconds(full))
        assertEquals(ArcHttpDispatchers.maxRequestsFor(false, 64, ArcHttpDispatchers.SMALL_SHARED_REQUESTS),
            ArcHttpDispatchers.maxRequestsFor(full, 64, ArcHttpDispatchers.SMALL_SHARED_REQUESTS))
        assertEquals(MemoryGovernor.strongHardware(false, totalMb * mb, 512 * mb),
            MemoryGovernor.strongHardware(full, totalMb * mb, 512 * mb))
        assertEquals(ArcDispatchers.budgetFor(false, totalMb), ArcDispatchers.budgetFor(true, totalMb, fullLimits = full))
    }

    @Test
    fun `a 3 GB box the update moved from 32-bit gets the 32-bit limits`() {
        val dir = Files.createTempDirectory("limits").toFile()
        assertFalse(ProcessLimits.switchedFrom32Bit(dir, is64Bit = false, totalMb = 2_950))
        val switched = ProcessLimits.switchedFrom32Bit(dir, is64Bit = true, totalMb = 2_950)
        assertTrue(switched)
        val full = ProcessLimits.usesFullLimits(is64Bit = true, totalMb = 2_950, switchedFrom32Bit = switched)
        assertFalse(full)
        assertSameAs32Bit(full, 2_950)
    }

    @Test
    fun `a 3 GB box already on the 64-bit APK keeps what it has`() {
        val dir = Files.createTempDirectory("limits").toFile()
        val switched = ProcessLimits.switchedFrom32Bit(dir, is64Bit = true, totalMb = 2_950)
        assertFalse(switched)
        val full = ProcessLimits.usesFullLimits(is64Bit = true, totalMb = 2_950, switchedFrom32Bit = switched)
        assertTrue(full)
        assertEquals(24, ParallelRangeDataSource.playbackWorkerCount(full))
        assertTrue(MemoryGovernor.strongHardware(full, 2_950 * mb, 512 * mb))
        assertEquals(ThreadBudget(null, 16), ArcDispatchers.budgetFor(true, 2_950, fullLimits = full))
    }

    @Test
    fun `a fresh 64-bit install on a 3 GB box gets the full limits`() {
        val dir = Files.createTempDirectory("limits").toFile()
        assertFalse(ProcessLimits.switchedFrom32Bit(dir, is64Bit = true, totalMb = 2_950))
        assertFalse(ProcessLimits.switchedFrom32Bit(null, is64Bit = true, totalMb = 2_950))
        assertTrue(ProcessLimits.usesFullLimits(is64Bit = true, totalMb = 2_950, switchedFrom32Bit = false))
    }

    @Test
    fun `a 4 GB box moved from 32-bit and 2 GB boxes keep the full 64-bit limits`() {
        val full4 = ProcessLimits.usesFullLimits(is64Bit = true, totalMb = 3_712, switchedFrom32Bit = true)
        assertTrue(full4)
        assertEquals(24, ParallelRangeDataSource.playbackWorkerCount(full4))
        assertTrue(MemoryGovernor.strongHardware(full4, 3_712 * mb, 384 * mb))
        assertEquals(ThreadBudget(null, 16), ArcDispatchers.budgetFor(true, 3_712, fullLimits = full4))
        assertTrue(ProcessLimits.usesFullLimits(is64Bit = true, totalMb = 1_941, switchedFrom32Bit = true))
        assertTrue(ProcessLimits.usesFullLimits(is64Bit = true, totalMb = 0, switchedFrom32Bit = true))
        assertFalse(ProcessLimits.usesFullLimits(is64Bit = false, totalMb = 3_712, switchedFrom32Bit = false))
    }
}
