package com.nuvio.tv.ui.screens.player

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ScreenOnHoldTest {

    private class FakeView(var on: Boolean) {
        var writes = 0
        fun set(value: Boolean) {
            on = value
            writes++
        }
    }

    @Test
    fun `playing sets the flag at once`() = runTest {
        val view = FakeView(on = false)
        holdScreenOn(true, { view.on }, view::set)
        assertTrue(view.on)
        assertEquals(1, view.writes)
    }

    @Test
    fun `playing again with the flag already on writes nothing`() = runTest {
        val view = FakeView(on = true)
        holdScreenOn(true, { view.on }, view::set)
        assertEquals(0, view.writes)
    }

    @Test
    fun `pause clears the flag only after the delay`() = runTest {
        val view = FakeView(on = true)
        launch { holdScreenOn(false, { view.on }, view::set, releaseDelayMs = 15_000L) }
        advanceTimeBy(14_999L)
        runCurrent()
        assertTrue(view.on)
        advanceTimeBy(2L)
        runCurrent()
        assertFalse(view.on)
        assertEquals(1, view.writes)
    }

    @Test
    fun `short pause cancelled before the delay never touches the flag`() = runTest {
        val view = FakeView(on = true)
        val pending = launch { holdScreenOn(false, { view.on }, view::set, releaseDelayMs = 15_000L) }
        advanceTimeBy(3_000L)
        pending.cancel()
        holdScreenOn(true, { view.on }, view::set)
        advanceTimeBy(30_000L)
        runCurrent()
        assertTrue(view.on)
        assertEquals(0, view.writes)
    }

    @Test
    fun `stopped with the flag already off writes nothing`() = runTest {
        val view = FakeView(on = false)
        holdScreenOn(false, { view.on }, view::set)
        assertEquals(0, view.writes)
    }
}
