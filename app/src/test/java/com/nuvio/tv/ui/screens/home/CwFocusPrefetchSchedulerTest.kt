package com.nuvio.tv.ui.screens.home

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CwFocusPrefetchSchedulerTest {

    private class Harness(scope: TestScope) {
        val started = mutableListOf<String>()
        val finished = mutableListOf<String>()
        val gates = mutableMapOf<String, CompletableDeferred<Unit>>()
        var active = 0
        var maxActive = 0
        val scheduler = CwFocusPrefetchScheduler<String>(scope.backgroundScope, REST) { target ->
            started += target
            active++
            maxActive = maxOf(maxActive, active)
            try {
                gates.getOrPut(target) { CompletableDeferred() }.await()
                finished += target
            } finally {
                active--
            }
        }

        fun finish(target: String) {
            gates.getOrPut(target) { CompletableDeferred() }.complete(Unit)
        }
    }

    @Test fun `a card passed over is never searched`() = runTest {
        val h = Harness(this)
        h.scheduler.onFocused("a")
        advanceTimeBy(REST - 1)
        h.scheduler.onFocused("b")
        advanceTimeBy(REST - 1)
        runCurrent()
        assertTrue(h.started.isEmpty())
    }

    @Test fun `a card starts only once focus has rested the full time`() = runTest {
        val h = Harness(this)
        h.scheduler.onFocused("a")
        advanceTimeBy(REST - 1)
        runCurrent()
        assertTrue(h.started.isEmpty())
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf("a"), h.started)
    }

    @Test fun `refocusing the same card does not restart the rest`() = runTest {
        val h = Harness(this)
        h.scheduler.onFocused("a")
        advanceTimeBy(REST - 100)
        h.scheduler.onFocused("a")
        advanceTimeBy(100)
        runCurrent()
        assertEquals(listOf("a"), h.started)
    }

    @Test fun `moving on does not cancel a started search`() = runTest {
        val h = Harness(this)
        h.scheduler.onFocused("a")
        advanceTimeBy(REST)
        runCurrent()
        h.scheduler.onFocused("b")
        advanceTimeBy(REST / 2)
        runCurrent()
        h.finish("a")
        runCurrent()
        assertEquals(listOf("a"), h.finished)
    }

    @Test fun `only one search runs and the latest settled card wins`() = runTest {
        val h = Harness(this)
        h.scheduler.onFocused("a")
        advanceTimeBy(REST)
        runCurrent()
        for (card in listOf("b", "c", "d")) {
            h.scheduler.onFocused(card)
            advanceTimeBy(REST)
            runCurrent()
        }
        assertEquals(listOf("a"), h.started)
        h.finish("a")
        runCurrent()
        assertEquals(listOf("a", "d"), h.started)
        h.finish("d")
        runCurrent()
        assertEquals(listOf("a", "d"), h.started)
        assertEquals(listOf("a", "d"), h.finished)
        assertEquals(1, h.maxActive)
    }

    @Test fun `settling back on the running card queues nothing`() = runTest {
        val h = Harness(this)
        h.scheduler.onFocused("a")
        advanceTimeBy(REST)
        runCurrent()
        h.scheduler.onFocused("b")
        advanceTimeBy(REST)
        h.scheduler.onFocused("a")
        advanceTimeBy(REST)
        runCurrent()
        h.finish("a")
        runCurrent()
        assertEquals(listOf("a"), h.started)
    }

    @Test fun `leaving Home drops the pending card and the resting one`() = runTest {
        val h = Harness(this)
        h.scheduler.onFocused("a")
        advanceTimeBy(REST)
        runCurrent()
        h.scheduler.onFocused("b")
        advanceTimeBy(REST)
        h.scheduler.onFocused("c")
        advanceTimeBy(REST / 2)
        h.scheduler.clearPending()
        h.finish("a")
        advanceTimeBy(REST * 2)
        runCurrent()
        assertEquals(listOf("a"), h.started)
    }

    @Test fun `the same card can be searched again after returning to Home`() = runTest {
        val h = Harness(this)
        h.scheduler.onFocused("a")
        advanceTimeBy(REST)
        runCurrent()
        h.finish("a")
        runCurrent()
        h.scheduler.clearPending()
        h.scheduler.onFocused("a")
        advanceTimeBy(REST)
        runCurrent()
        assertEquals(listOf("a", "a"), h.started)
    }

    @Test fun `a failed search still lets the next card start`() = runTest {
        val started = mutableListOf<String>()
        val scheduler = CwFocusPrefetchScheduler<String>(backgroundScope, REST) { target ->
            started += target
            if (target == "a") error("boom")
        }
        scheduler.onFocused("a")
        advanceTimeBy(REST)
        runCurrent()
        scheduler.onFocused("b")
        advanceTimeBy(REST)
        runCurrent()
        assertEquals(listOf("a", "b"), started)
    }

    private companion object {
        const val REST = HomeViewModel.CW_FOCUS_PREFETCH_REST_MS
    }
}
