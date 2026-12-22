package com.nuvio.tv.ui.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AfterFrameLatestTest {
    private val queue = ArrayDeque<Runnable>()
    private val applied = mutableListOf<Boolean>()
    private val latest = AfterFrameLatest<Boolean>(
        schedule = { queue.addLast(it) },
        cancelScheduled = { queue.remove(it) },
        apply = { applied += it }
    )

    private fun runQueue() { while (queue.isNotEmpty()) queue.removeFirst().run() }

    @Test
    fun `nothing is applied until the frame has finished`() {
        latest.post(false)
        assertTrue(applied.isEmpty())
        runQueue()
        assertEquals(listOf(false), applied)
    }

    @Test
    fun `only the newest value is applied and in order`() {
        latest.post(false)
        latest.post(true)
        assertEquals(1, queue.size)
        runQueue()
        assertEquals(listOf(true), applied)
        latest.post(false)
        runQueue()
        assertEquals(listOf(true, false), applied)
    }

    @Test
    fun `a value applied now does not wait for a frame and replaces the waiting one`() {
        latest.post(false)
        latest.applyNow(false)
        assertEquals(listOf(false), applied)
        runQueue()
        assertEquals(listOf(false), applied)
        latest.post(true)
        latest.applyNow(false)
        runQueue()
        assertEquals(listOf(false, false), applied)
    }

    @Test
    fun `a cancelled value is never applied`() {
        latest.post(true)
        latest.cancel()
        runQueue()
        assertTrue(applied.isEmpty())
        latest.post(false)
        runQueue()
        assertEquals(listOf(false), applied)
    }
}
