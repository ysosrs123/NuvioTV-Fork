package com.nuvio.tv.ui.screens.player.iec

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IecFlushedHeadGuardTest {

    @Test
    fun notFlushed_passesTheHeadThrough() {
        val guard = IecFlushedHeadGuard()
        assertEquals(5_000L, guard.headFrames(5_000L, writtenFrames = 1_000L))
    }

    @Test
    fun headRestartingAfterTheFlush_isUsedAsItIs() {
        val guard = IecFlushedHeadGuard()
        guard.onFlush()
        assertEquals(0L, guard.headFrames(0L, writtenFrames = 0L))
        assertEquals(0L, guard.headFrames(0L, writtenFrames = 9_600L))
        assertEquals(1_920L, guard.headFrames(1_920L, writtenFrames = 9_600L))
        assertEquals(400_000L, guard.headFrames(400_000L, writtenFrames = 200_000L))
    }

    @Test
    fun headPinnedAtTheOldValue_isLeftOutUntilTheNewStreamPassesIt() {
        val guard = IecFlushedHeadGuard()
        guard.onFlush()
        assertNull(guard.headFrames(10_449_307L, writtenFrames = 852_480L))
        assertNull(guard.headFrames(10_449_307L, writtenFrames = 5_000_000L))
        assertNull(guard.headFrames(10_449_400L, writtenFrames = 9_000_000L))
        assertEquals(10_449_500L, guard.headFrames(10_449_500L, writtenFrames = 10_640_000L))
        assertEquals(10_640_000L, guard.headFrames(10_640_000L, writtenFrames = 10_830_000L))
    }

    @Test
    fun pinnedHead_isStillLeftOutOnceWrittenPassesIt_untilItMoves() {
        val guard = IecFlushedHeadGuard()
        guard.onFlush()
        assertNull(guard.headFrames(500_000L, writtenFrames = 100_000L))
        assertNull(guard.headFrames(500_000L, writtenFrames = 600_000L))
        assertNull(guard.headFrames(500_000L, writtenFrames = 690_000L))
        assertEquals(500_192L, guard.headFrames(500_192L, writtenFrames = 692_000L))
    }

    @Test
    fun headCountingOnFromTheOldValue_isMeasuredFromWhereItStood() {
        val guard = IecFlushedHeadGuard()
        guard.onFlush()
        assertNull(guard.headFrames(1_000_000L, writtenFrames = 192_000L))
        assertNull(guard.headFrames(1_019_200L, writtenFrames = 211_200L))
        assertEquals(96_000L, guard.headFrames(1_096_000L, writtenFrames = 288_000L))
        assertEquals(192_000L, guard.headFrames(1_192_000L, writtenFrames = 384_000L))
    }

    @Test
    fun newTrackOrNextFlush_startsOver() {
        val guard = IecFlushedHeadGuard()
        guard.onFlush()
        guard.headFrames(1_000_000L, writtenFrames = 0L)
        guard.headFrames(1_096_000L, writtenFrames = 192_000L)
        guard.clear()
        assertEquals(50L, guard.headFrames(50L, writtenFrames = 100L))
        guard.onFlush()
        assertNull(guard.headFrames(500_000L, writtenFrames = 100L))
    }
}
