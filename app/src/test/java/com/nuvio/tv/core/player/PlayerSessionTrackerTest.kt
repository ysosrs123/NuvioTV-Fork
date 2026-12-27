package com.nuvio.tv.core.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerSessionTrackerTest {

    private val defaultHandOff = PlayerSessionTracker.closeHandOff
    private val queued = mutableListOf<Runnable>()

    @Before
    fun closeInPlace() {
        PlayerSessionTracker.closeHandOff = { it.run() }
    }

    @After
    fun restoreTimerScope() {
        PlayerSessionTracker.timerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        PlayerSessionTracker.closeHandOff = defaultHandOff
    }

    private fun queueCloses() {
        PlayerSessionTracker.closeHandOff = { queued += it }
    }

    private fun runQueued() {
        val pending = queued.toList()
        queued.clear()
        pending.forEach { it.run() }
    }

    private val settled get() = PlayerSessionTracker.settled.value

    private fun TestScope.advance(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test
    fun `stays open until every overlapping session closes`() = runTest {
        val previous = PlayerSessionTracker.open()
        val next = PlayerSessionTracker.open()

        previous.close()
        assertTrue(PlayerSessionTracker.isSessionOpen.first())

        next.close()
        assertFalse(PlayerSessionTracker.isSessionOpen.first())
    }

    @Test
    fun `held work goes on a rest after the player closed, not between two episodes`() = runTest {
        PlayerSessionTracker.timerScope = backgroundScope
        var ran = 0
        val first = PlayerSessionTracker.open()
        backgroundScope.launch { PlayerSessionTracker.awaitClosed(); ran++ }
        advance(3 * 60 * 60_000L)
        first.close()
        advance(PlayerSessionTracker.CLOSED_REST_MS - 1)
        val next = PlayerSessionTracker.open()
        advance(60 * 60_000L)
        assertEquals(0, ran)
        next.close()
        advance(PlayerSessionTracker.CLOSED_REST_MS)
        assertEquals(1, ran)
        backgroundScope.launch { PlayerSessionTracker.awaitClosed(); ran++ }
        runCurrent()
        assertEquals(2, ran)
    }

    @Test
    fun `work that may also run in a long pause waits for the pause or the end, whichever comes first`() = runTest {
        PlayerSessionTracker.timerScope = backgroundScope
        val playing = MutableStateFlow(true)
        var ran = 0
        fun wait() = backgroundScope.launch { PlayerSessionTracker.awaitClosedOrIdle(playing, 60_000); ran++ }
        wait()
        runCurrent()
        assertEquals("no player", 1, ran)
        val film = PlayerSessionTracker.open()
        wait()
        advance(3 * 60 * 60_000L)
        assertEquals("a film that plays", 1, ran)
        playing.value = false
        advance(59_999)
        assertEquals(1, ran)
        advance(1)
        assertEquals("a long pause", 2, ran)
        playing.value = true
        wait()
        advance(60_000)
        film.close()
        advance(PlayerSessionTracker.CLOSED_REST_MS - 1)
        val next = PlayerSessionTracker.open()
        advance(60 * 60_000L)
        assertEquals("the next episode", 2, ran)
        next.close()
        advance(PlayerSessionTracker.CLOSED_REST_MS)
        assertEquals("the end", 3, ran)
    }

    @Test
    fun `work that comes due many times during a film runs once after it`() = runTest {
        PlayerSessionTracker.timerScope = backgroundScope
        var ran = 0
        val held = AfterPlayer(backgroundScope) { ran++; error("no network") }
        assertFalse(held.holds())
        val film = PlayerSessionTracker.open()
        repeat(20) { assertTrue(held.holds()); advance(60_000) }
        film.close()
        advance(PlayerSessionTracker.CLOSED_REST_MS)
        assertEquals(1, ran)
        val next = PlayerSessionTracker.open()
        assertTrue(held.holds())
        next.close()
        advance(PlayerSessionTracker.CLOSED_REST_MS)
        assertEquals(2, ran)
    }

    @Test
    fun `held jobs run one after the other, and one that fails or is cancelled lets the next go`() = runTest {
        PlayerSessionTracker.timerScope = backgroundScope
        val log = mutableListOf<String>()
        val failing = AfterPlayer(backgroundScope) { log += "a"; delay(60_000); log += "a failed"; error("no network") }
        val stoppedScope = CoroutineScope(backgroundScope.coroutineContext + Job())
        val stopped = AfterPlayer(stoppedScope) { log += "b"; delay(60_000); log += "b done" }
        val last = AfterPlayer(backgroundScope) { log += "c" }
        val film = PlayerSessionTracker.open()
        listOf(failing, stopped, last).forEach { it.holds() }
        film.close()
        advance(PlayerSessionTracker.CLOSED_REST_MS)
        assertEquals(listOf("a"), log)
        advance(60_000)
        assertEquals(listOf("a", "a failed", "b"), log)
        stoppedScope.cancel()
        runCurrent()
        assertEquals(listOf("a", "a failed", "b", "c"), log)
    }

    @Test
    fun `a held job whose turn comes when the next film is open waits for that one too`() = runTest {
        PlayerSessionTracker.timerScope = backgroundScope
        val log = mutableListOf<String>()
        val first = AfterPlayer(backgroundScope) { log += "a"; delay(60_000) }
        val second = AfterPlayer(backgroundScope) { log += "b" }
        val film = PlayerSessionTracker.open()
        first.holds()
        second.holds()
        film.close()
        advance(PlayerSessionTracker.CLOSED_REST_MS)
        val next = PlayerSessionTracker.open()
        advance(60 * 60_000L)
        assertEquals(listOf("a"), log)
        next.close()
        advance(PlayerSessionTracker.CLOSED_REST_MS)
        assertEquals(listOf("a", "b"), log)
    }

    @Test
    fun `closing a session twice does not close another one`() = runTest {
        val exited = PlayerSessionTracker.open()
        exited.close()
        val active = PlayerSessionTracker.open()

        exited.close()
        assertTrue(PlayerSessionTracker.isSessionOpen.first())

        active.close()
        assertFalse(PlayerSessionTracker.isSessionOpen.first())
    }

    @Test
    fun `settles a minute after the first frame`() = runTest {
        PlayerSessionTracker.timerScope = backgroundScope
        val session = PlayerSessionTracker.open()
        assertFalse(settled)

        advance(5_000)
        session.firstFrame()
        advance(PlayerSessionTracker.SETTLE_MS - 1)
        assertFalse(settled)
        advance(1)
        assertTrue(settled)

        session.close()
        assertTrue(settled)
    }

    @Test
    fun `first frame shown is set at the first frame and cleared by the next stream`() = runTest {
        PlayerSessionTracker.timerScope = backgroundScope
        val session = PlayerSessionTracker.open()
        assertFalse(PlayerSessionTracker.firstFrameShown)
        session.firstFrame()
        assertTrue(PlayerSessionTracker.firstFrameShown)
        advance(PlayerSessionTracker.SETTLE_MS)
        assertTrue(PlayerSessionTracker.firstFrameShown)
        session.streamStarting()
        assertFalse(PlayerSessionTracker.firstFrameShown)
        session.firstFrame()
        assertTrue(PlayerSessionTracker.firstFrameShown)
        session.close()
        assertFalse(PlayerSessionTracker.firstFrameShown)
    }

    @Test
    fun `a stream that never shows a frame settles after the longer wait`() = runTest {
        PlayerSessionTracker.timerScope = backgroundScope
        val session = PlayerSessionTracker.open()

        advance(PlayerSessionTracker.NO_FRAME_SETTLE_MS - 1)
        assertFalse(settled)
        advance(1)
        assertTrue(settled)

        session.close()
    }

    @Test
    fun `a new stream or session starts the wait again`() = runTest {
        PlayerSessionTracker.timerScope = backgroundScope
        val first = PlayerSessionTracker.open()
        first.firstFrame()
        advance(30_000)

        first.streamStarting()
        first.firstFrame()
        advance(40_000)
        assertFalse(settled)

        val next = PlayerSessionTracker.open()
        advance(30_000)
        assertFalse(settled)
        next.firstFrame()
        advance(PlayerSessionTracker.SETTLE_MS)
        assertTrue(settled)

        first.close()
        next.close()
    }

    @Test
    fun `closing settles at once, an older session closing does not`() = runTest {
        PlayerSessionTracker.timerScope = backgroundScope
        val previous = PlayerSessionTracker.open()
        previous.firstFrame()
        val next = PlayerSessionTracker.open()

        previous.close()
        assertFalse(settled)

        next.firstFrame()
        advance(10_000)
        next.close()
        assertTrue(settled)

        advance(PlayerSessionTracker.SETTLE_MS)
        assertTrue(settled)
    }

    @Test
    fun `a repeated first frame does not push the settle point back`() = runTest {
        PlayerSessionTracker.timerScope = backgroundScope
        val session = PlayerSessionTracker.open()
        session.firstFrame()
        advance(50_000)

        session.firstFrame()
        advance(PlayerSessionTracker.SETTLE_MS - 50_000)
        assertTrue(settled)

        session.close()
    }

    @Test
    fun `a closed session no longer unsettles`() = runTest {
        PlayerSessionTracker.timerScope = backgroundScope
        val session = PlayerSessionTracker.open()
        session.close()

        session.firstFrame()
        session.streamStarting()
        assertTrue(settled)
    }

    @Test
    fun `a close is handed off, the session counts as closed at once`() = runTest {
        PlayerSessionTracker.timerScope = backgroundScope
        val session = PlayerSessionTracker.open()
        queueCloses()

        assertTrue(session.close())
        assertTrue(session.isClosed)
        assertTrue(PlayerSessionTracker.isOpenNow)
        assertFalse(settled)

        runQueued()
        assertFalse(PlayerSessionTracker.isOpenNow)
        assertTrue(settled)
    }

    @Test
    fun `a second close hands nothing off`() = runTest {
        PlayerSessionTracker.timerScope = backgroundScope
        val session = PlayerSessionTracker.open()
        queueCloses()
        var reports = 0

        assertTrue(session.close { _, _ -> reports++ })
        assertFalse(session.close { _, _ -> reports++ })
        assertEquals(1, queued.size)
        runQueued()
        assertEquals(1, reports)
    }

    @Test
    fun `a late close of the old player does not settle one opened right after`() = runTest {
        PlayerSessionTracker.timerScope = backgroundScope
        val old = PlayerSessionTracker.open()
        old.firstFrame()
        queueCloses()
        old.close()

        val next = PlayerSessionTracker.open()
        runQueued()
        assertTrue(PlayerSessionTracker.isOpenNow)
        assertFalse(settled)

        next.close()
        runQueued()
        assertFalse(PlayerSessionTracker.isOpenNow)
        assertTrue(settled)
    }

    @Test
    fun `a waiter on settled does not run inside close`() = runTest {
        PlayerSessionTracker.timerScope = backgroundScope
        val session = PlayerSessionTracker.open()
        queueCloses()
        var resumed = false
        val waiter = backgroundScope.launch(Dispatchers.Unconfined) {
            PlayerSessionTracker.settled.first { it }
            resumed = true
        }

        session.close()
        assertFalse(resumed)
        runQueued()
        assertTrue(resumed)
        waiter.cancel()
    }
}
