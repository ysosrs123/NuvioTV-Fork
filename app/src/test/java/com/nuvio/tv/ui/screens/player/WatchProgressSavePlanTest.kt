package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Test

class WatchProgressSavePlanTest {
    @Test
    fun `first completed save marks the episode`() {
        assertEquals(WatchProgressSavePlan.MARK_COMPLETED, watchProgressSavePlan(completed = true, alreadyMarkedCompleted = false))
    }

    @Test
    fun `completed save after marking does not mark again`() {
        assertEquals(WatchProgressSavePlan.ALREADY_COMPLETED, watchProgressSavePlan(completed = true, alreadyMarkedCompleted = true))
    }

    @Test
    fun `in-progress save is stored while not marked`() {
        assertEquals(WatchProgressSavePlan.SAVE_IN_PROGRESS, watchProgressSavePlan(completed = false, alreadyMarkedCompleted = false))
    }

    @Test
    fun `stale in-progress save after marking is skipped`() {
        assertEquals(WatchProgressSavePlan.SKIP, watchProgressSavePlan(completed = false, alreadyMarkedCompleted = true))
    }

    @Test
    fun `an episode left past the watched mark is still marked after the player moved to the next one`() {
        assertEquals(
            WatchProgressSavePlan.MARK_COMPLETED,
            lateWatchProgressSavePlan(completed = true, sameItem = false, alreadyMarkedCompleted = false)
        )
        assertEquals(
            WatchProgressSavePlan.MARK_COMPLETED,
            lateWatchProgressSavePlan(completed = true, sameItem = false, alreadyMarkedCompleted = true)
        )
    }

    @Test
    fun `a late save for the item still playing follows its own mark`() {
        assertEquals(
            WatchProgressSavePlan.MARK_COMPLETED,
            lateWatchProgressSavePlan(completed = true, sameItem = true, alreadyMarkedCompleted = false)
        )
        assertEquals(
            WatchProgressSavePlan.ALREADY_COMPLETED,
            lateWatchProgressSavePlan(completed = true, sameItem = true, alreadyMarkedCompleted = true)
        )
        assertEquals(
            WatchProgressSavePlan.SKIP,
            lateWatchProgressSavePlan(completed = false, sameItem = true, alreadyMarkedCompleted = true)
        )
    }
}
