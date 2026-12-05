package com.nuvio.tv.core.util

import org.junit.Assert.assertEquals
import org.junit.Test

class ArcDispatchersTest {

    @Test
    fun `a 32-bit process keeps IO and the lanes within 24 threads whatever the memory`() {
        listOf(0L, 1_900L, 4_096L).forEach { mb ->
            val budget = ArcDispatchers.budgetFor(is64Bit = false, totalMb = mb, lowRam = mb == 1_900L)
            assertEquals(ThreadBudget(16, 8), budget)
            assertEquals(24, budget.ioParallelism!! + budget.backgroundLanes)
        }
    }

    @Test
    fun `boxes up to two and a half gigabytes get the small budget`() {
        assertEquals(ThreadBudget(24, 8), ArcDispatchers.budgetFor(is64Bit = true, totalMb = 1_900))
        assertEquals(ThreadBudget(24, 8), ArcDispatchers.budgetFor(is64Bit = true, totalMb = 2_560))
        assertEquals(ThreadBudget(24, 8), ArcDispatchers.budgetFor(is64Bit = true, totalMb = 3_800, lowRam = true))
    }

    @Test
    fun `bigger 64-bit boxes keep the default IO pool`() {
        assertEquals(ThreadBudget(null, 16), ArcDispatchers.budgetFor(is64Bit = true, totalMb = 3_277))
        assertEquals(ThreadBudget(null, 16), ArcDispatchers.budgetFor(is64Bit = true, totalMb = 3_800))
    }

    @Test
    fun `a 3 GB box moved from the 32-bit APK gets the same budget as the 32-bit APK`() {
        listOf(2_561L, 2_950L, 3_276L).forEach { mb ->
            val full = ProcessLimits.usesFullLimits(is64Bit = true, totalMb = mb, switchedFrom32Bit = true)
            assertEquals(ArcDispatchers.budgetFor(is64Bit = false, totalMb = mb),
                ArcDispatchers.budgetFor(is64Bit = true, totalMb = mb, fullLimits = full))
        }
    }

    @Test
    fun `a 3 GB box installed as 64-bit keeps the default IO pool`() {
        val full = ProcessLimits.usesFullLimits(is64Bit = true, totalMb = 2_950, switchedFrom32Bit = false)
        assertEquals(ThreadBudget(null, 16), ArcDispatchers.budgetFor(is64Bit = true, totalMb = 2_950, fullLimits = full))
    }

    @Test
    fun `unknown memory on a 64-bit box is not treated as small`() {
        assertEquals(ThreadBudget(null, 16), ArcDispatchers.budgetFor(is64Bit = true, totalMb = 0))
    }
}
