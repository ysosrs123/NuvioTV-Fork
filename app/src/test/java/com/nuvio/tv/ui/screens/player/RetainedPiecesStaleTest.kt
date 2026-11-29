package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RetainedPiecesStaleTest {
    @Test
    fun `pieces nobody read for 45 s go once no reader is left`() {
        assertTrue(ParallelRangeDataSource.staleSession(nowMs = 700_000L, lastUsedAtMs = 100_000L, openReaders = 0))
        assertTrue(ParallelRangeDataSource.staleSession(nowMs = 145_001L, lastUsedAtMs = 100_000L, openReaders = 0))
    }

    @Test
    fun `pieces a rebuild of the same film can still take over stay`() {
        assertFalse(ParallelRangeDataSource.staleSession(nowMs = 145_000L, lastUsedAtMs = 100_000L, openReaders = 0))
        assertFalse(ParallelRangeDataSource.staleSession(nowMs = 101_000L, lastUsedAtMs = 100_000L, openReaders = 0))
    }

    @Test
    fun `pieces with a reader on them stay however old`() {
        assertFalse(ParallelRangeDataSource.staleSession(nowMs = 700_000L, lastUsedAtMs = 100_000L, openReaders = 1))
    }

    @Test
    fun `the check runs after the 45 s have passed`() {
        assertTrue(PlayerMemoryRules.STALE_CHECK_MS > 45_000L)
    }
}
