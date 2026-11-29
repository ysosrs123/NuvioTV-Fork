package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PiecesPastNextTest {

    private fun dropped(pieces: LongRange, reader: Long, opened: Long) =
        pieces.filter { ParallelRangeDataSource.pastNext(it, reader, opened) }

    @Test
    fun `playing on, everything but the piece being read and the next goes`() {
        assertEquals(listOf(10L, 11L, 14L, 15L, 16L), dropped(10L..16L, reader = 12L, opened = 12L))
    }

    @Test
    fun `a forward seek not read from yet keeps the pieces at its target`() {
        val kept = (10L..60L).filterNot { ParallelRangeDataSource.pastNext(it, reader = 12L, opened = 50L) }
        assertEquals(listOf(12L, 13L, 50L, 51L), kept)
    }

    @Test
    fun `a backward seek not read from yet keeps the pieces at its target`() {
        assertFalse(ParallelRangeDataSource.pastNext(3L, reader = 40L, opened = 3L))
        assertFalse(ParallelRangeDataSource.pastNext(4L, reader = 40L, opened = 3L))
        assertTrue(ParallelRangeDataSource.pastNext(5L, reader = 40L, opened = 3L))
    }

    @Test
    fun `with no open recorded only the reader counts`() {
        assertTrue(ParallelRangeDataSource.pastNext(20L, reader = 12L, opened = -1L))
        assertFalse(ParallelRangeDataSource.pastNext(13L, reader = 12L, opened = -1L))
    }
}
