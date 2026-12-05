package com.nuvio.tv.data.repository

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AddonLanesTest {

    /** Each add-on's request start time, in virtual milliseconds. */
    private suspend fun starts(lanes: AddonLanes, answerMs: List<Long>, now: () -> Long): List<Long> {
        val started = LongArray(answerMs.size)
        coroutineScope {
            answerMs.forEachIndexed { i, ms ->
                launch {
                    val lane = lanes.acquire(this)
                    started[i] = now()
                    try {
                        delay(ms)
                    } finally {
                        lane.release()
                    }
                }
            }
        }
        return started.toList()
    }

    @Test
    fun `quick answers hand the lane on as soon as they are read`() = runTest {
        val started = starts(AddonLanes(lanes = 2, holdMs = 4_000), listOf(500, 500, 500, 500)) { currentTime }
        assertEquals(listOf(0L, 0L, 500L, 500L), started)
    }

    @Test
    fun `an add-on that does not answer gives its lane up after the hold time`() = runTest {
        val started = starts(AddonLanes(lanes = 2, holdMs = 4_000), listOf(60_000, 60_000, 500)) { currentTime }
        assertEquals(listOf(0L, 0L, 4_000L), started)
    }

    @Test
    fun `releasing twice gives back one lane only`() = runTest {
        val lanes = AddonLanes(lanes = 1, holdMs = 4_000)
        val started = mutableListOf<Long>()
        coroutineScope {
            launch {
                val lane = lanes.acquire(this)
                started += currentTime
                lane.release()
                lane.release()
                delay(1_000)
            }
            launch {
                delay(10)
                val lane = lanes.acquire(this)
                started += currentTime
                delay(2_000)
                lane.release()
            }
            launch {
                delay(20)
                val lane = lanes.acquire(this)
                started += currentTime
                lane.release()
            }
        }
        assertEquals(listOf(0L, 10L, 2_010L), started)
    }
}
