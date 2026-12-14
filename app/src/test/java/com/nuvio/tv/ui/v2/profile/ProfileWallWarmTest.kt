package com.nuvio.tv.ui.v2.profile

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileWallWarmTest {
    private val ids = listOf(1, 2, 3, 4, 5, 6)

    @Test fun `neighbours come first, next before previous, then one step further out`() {
        assertEquals(listOf(4, 2, 5, 1, 6), ProfileWallWarm.order(ids, 3, lowRam = false, walls = 10))
        assertEquals(listOf(2, 3, 4, 5, 6), ProfileWallWarm.order(ids, 1, lowRam = false, walls = 10))
        assertEquals(listOf(5, 4, 3, 2, 1), ProfileWallWarm.order(ids, 6, lowRam = false, walls = 10))
    }

    @Test fun `the wall budget keeps only the nearest profiles`() {
        assertEquals(listOf(4, 2), ProfileWallWarm.order(ids, 3, lowRam = false, walls = 2))
        assertEquals(emptyList<Int>(), ProfileWallWarm.order(ids, 3, lowRam = false, walls = 0))
    }

    @Test fun `a small heap warms only the direct neighbours`() {
        assertEquals(listOf(4, 2), ProfileWallWarm.order(ids, 3, lowRam = true, walls = 10))
        assertEquals(listOf(2), ProfileWallWarm.order(ids, 1, lowRam = true, walls = 10))
        assertEquals(listOf(2), ProfileWallWarm.order(listOf(1, 2), 1, lowRam = true, walls = 10))
    }

    @Test fun `an unknown focus warms nothing`() {
        assertEquals(emptyList<Int>(), ProfileWallWarm.order(ids, 9, lowRam = false, walls = 10))
    }

    @Test fun `walls take at most half the poster cache and nothing when memory is short`() {
        val wall = ProfileWallWarm.wallBytes(270)
        assertEquals(24L * 270 * 405 * 4, wall)
        assertEquals(1, ProfileWallWarm.walls(30L * 1024 * 1024, 270, memoryTight = false))
        assertEquals(3, ProfileWallWarm.walls(30L * 1024 * 1024, 180, memoryTight = false))
        assertEquals(0, ProfileWallWarm.walls(30L * 1024 * 1024, 180, memoryTight = true))
        assertEquals(0, ProfileWallWarm.walls(0L, 180, memoryTight = false))
        assertEquals(0, ProfileWallWarm.walls(30L * 1024 * 1024, 0, memoryTight = false))
    }

    @Test fun `memory counts as tight on the low memory flag or near the system line`() {
        assertTrue(ProfileWallWarm.memoryTight(lowMemory = true, availMb = 2000, thresholdMb = 200))
        assertTrue(ProfileWallWarm.memoryTight(lowMemory = false, availMb = 350, thresholdMb = 200))
        assertFalse(ProfileWallWarm.memoryTight(lowMemory = false, availMb = 500, thresholdMb = 200))
    }

    @Test fun `rest waits a second after the focused wall settled and a second without keys`() {
        assertEquals(1_000L, ProfileWallWarm.restWait(now = 10_000, lastKeyAt = null, settledAt = 10_000))
        assertEquals(1_000L, ProfileWallWarm.restWait(now = 20_000, lastKeyAt = 20_000, settledAt = 10_000))
        assertEquals(600L, ProfileWallWarm.restWait(now = 20_400, lastKeyAt = 20_000, settledAt = 10_000))
        assertEquals(800L, ProfileWallWarm.restWait(now = 21_000, lastKeyAt = 20_000, settledAt = 20_800))
        assertTrue(ProfileWallWarm.restWait(now = 21_000, lastKeyAt = 20_000, settledAt = 10_000) <= 0)
    }

    @Test fun `warming starts only once the focused wall has drawn its tiles and stopped swapping`() {
        assertNull(ProfileWallWarm.wallSettledAt(null, focusedId = 3, swapping = false))
        assertNull(ProfileWallWarm.wallSettledAt(WallSettled(2, 500L), focusedId = 3, swapping = false))
        assertNull(ProfileWallWarm.wallSettledAt(WallSettled(3, 500L), focusedId = 3, swapping = true))
        assertEquals(500L, ProfileWallWarm.wallSettledAt(WallSettled(3, 500L), focusedId = 3, swapping = false))
    }

    @Test fun `many open files stop the warming`() {
        val cache = 300L * 1024 * 1024
        assertTrue(ProfileWallWarm.walls(cache, 360, memoryTight = false, openFiles = 300) > 0)
        assertEquals(0, ProfileWallWarm.walls(cache, 360, memoryTight = false, openFiles = 560))
    }

    @Test fun `a key press stops the warming`() = runTest {
        val clock = MutableStateFlow(5L)
        val started = CompletableDeferred<Unit>()
        val result = async { ProfileWallWarm.untilKey(clock) { started.complete(Unit); awaitCancellation() } }
        started.await()
        clock.value = 6L
        runCurrent()
        assertNull(result.await())
    }

    @Test fun `without a key the warming finishes`() = runTest {
        val clock = MutableStateFlow(5L)
        assertEquals(24, ProfileWallWarm.untilKey(clock) { 24 })
        assertEquals(24, ProfileWallWarm.untilKey(null) { 24 })
    }
}
