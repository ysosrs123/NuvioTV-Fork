package com.nuvio.tv.ui.screens.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LatestSaveTest {

    @Test
    fun `quick presses write only the last value, once they pause`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        val save = LatestSave(scope, SUBTITLE_DELAY_SAVE_WAIT_MS)
        val written = mutableListOf<Int>()

        for (value in listOf(50, 100, 150, 200, 250)) {
            save.submit { written += value }
            advanceTimeBy(200)
        }
        assertEquals(emptyList<Int>(), written)

        advanceTimeBy(SUBTITLE_DELAY_SAVE_WAIT_MS)
        runCurrent()
        assertEquals(listOf(250), written)
    }

    @Test
    fun `presses further apart than the wait each write`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        val save = LatestSave(scope, SUBTITLE_DELAY_SAVE_WAIT_MS)
        val written = mutableListOf<Int>()

        save.submit { written += 1 }
        advanceTimeBy(SUBTITLE_DELAY_SAVE_WAIT_MS + 1)
        save.submit { written += 2 }
        advanceUntilIdle()

        assertEquals(listOf(1, 2), written)
    }

    @Test
    fun `closing the player right after a press still writes it`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        val save = LatestSave(scope, SUBTITLE_DELAY_SAVE_WAIT_MS)
        val written = mutableListOf<Int>()

        save.submit { written += 7 }
        runCurrent()
        scope.cancel()
        advanceUntilIdle()

        assertEquals(listOf(7), written)
    }
}
