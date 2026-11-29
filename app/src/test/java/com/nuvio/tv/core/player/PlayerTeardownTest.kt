package com.nuvio.tv.core.player

import kotlinx.coroutines.Job
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerTeardownTest {

    private class Clock(var at: Long = 1_000L) {
        fun now(): Long = at
    }

    @Test
    fun `leaving the screen asks for no surface detach`() {
        val steps = PlayerTeardownOrder.beforeRelease(leavingScreen = true)

        assertEquals(listOf(TeardownStep.PAUSE, TeardownStep.STOP), steps)
        assertFalse(TeardownStep.DETACH_SURFACE in steps)
    }

    @Test
    fun `a player that hands its surface on detaches it after the stop`() {
        assertEquals(
            listOf(TeardownStep.PAUSE, TeardownStep.STOP, TeardownStep.DETACH_SURFACE),
            PlayerTeardownOrder.beforeRelease(leavingScreen = false)
        )
    }

    @Test
    fun `steps run in order and a failing step does not stop the rest`() {
        val ran = mutableListOf<TeardownStep>()

        PlayerTeardownOrder.run(PlayerTeardownOrder.beforeRelease(leavingScreen = false), timing = null) { step ->
            ran += step
            if (step == TeardownStep.STOP) error("engine refused")
        }

        assertEquals(listOf(TeardownStep.PAUSE, TeardownStep.STOP, TeardownStep.DETACH_SURFACE), ran)
    }

    @Test
    fun `each step is timed on its own`() {
        val clock = Clock()
        val timing = PlayerTeardownTiming(PlayerTeardownTiming.SITE_SWITCH, clock::now)

        PlayerTeardownOrder.run(PlayerTeardownOrder.beforeRelease(leavingScreen = false), timing) { step ->
            clock.at += when (step) {
                TeardownStep.PAUSE -> 1L
                TeardownStep.STOP -> 40L
                TeardownStep.DETACH_SURFACE -> 2_000L
            }
        }

        assertEquals("PLAYER_TEARDOWN site=switch pause=1ms stop=40ms detach=2000ms total=2041ms", timing.line(true))
    }

    @Test
    fun `the line before the engine is asked shows what was spent so far`() {
        val clock = Clock()
        val timing = PlayerTeardownTiming(PlayerTeardownTiming.SITE_EXIT, clock::now)
        clock.at += 3_900L
        timing.mark("prep")
        clock.at += 750L
        timing.mark("flush")

        assertEquals("PLAYER_TEARDOWN site=exit prep=3900ms flush=750ms engine=next", timing.line(false))
    }

    @Test
    fun `the finished exit line carries every part and the total`() {
        val clock = Clock()
        val timing = PlayerTeardownTiming(PlayerTeardownTiming.SITE_EXIT, clock::now)
        for ((part, ms) in listOf("prep" to 12L, "flush" to 30L, "release" to 1_000L, "close" to 5L)) {
            clock.at += ms
            timing.mark(part)
        }

        assertEquals(
            "PLAYER_TEARDOWN site=exit prep=12ms flush=30ms release=1000ms close=5ms total=1047ms",
            timing.line(true)
        )
        assertEquals(1_047L, timing.totalMs())
    }

    @Test
    fun `a part marked twice adds up`() {
        val clock = Clock()
        val timing = PlayerTeardownTiming(PlayerTeardownTiming.SITE_SWITCH, clock::now)
        clock.at += 10L
        timing.mark("jobs")
        clock.at += 15L
        timing.mark("jobs")

        assertEquals("PLAYER_TEARDOWN site=switch jobs=25ms total=25ms", timing.line(true))
    }

    @Test
    fun `slow calls inside a step are named, quick ones left out`() {
        val clock = Clock()
        val timing = PlayerTeardownTiming(PlayerTeardownTiming.SITE_EXIT, clock::now)
        timing.measure("trackers") { clock.at += 80L }
        timing.measure("progress") { clock.at += 2L }
        timing.mark("flush")
        val result = timing.measure("mediasession") { clock.at += 200L; "released" }
        timing.mark("session")

        assertEquals("released", result)
        assertEquals(
            "PLAYER_TEARDOWN site=exit flush=82ms session=200ms total=282ms calls=trackers:80,mediasession:200",
            timing.line(true)
        )
        assertEquals("PLAYER_TEARDOWN site=exit flush=82ms session=200ms engine=next", timing.line(false))
    }

    @Test
    fun `a call that throws is still timed`() {
        val clock = Clock()
        val timing = PlayerTeardownTiming(PlayerTeardownTiming.SITE_EXIT, clock::now)
        runCatching { timing.measure("mpv") { clock.at += 30L; error("stuck") } }
        timing.mark("jobs")

        assertEquals("PLAYER_TEARDOWN site=exit jobs=30ms total=30ms calls=mpv:30", timing.line(true))
    }

    @Test
    fun `a quick teardown with no player leaves no line`() {
        val clock = Clock()
        val timing = PlayerTeardownTiming(PlayerTeardownTiming.SITE_EXIT, clock::now)
        clock.at += 20L
        timing.mark("flush")

        assertFalse(timing.worthKeeping())
    }

    @Test
    fun `a teardown that released a player or ran long is kept`() {
        val clock = Clock()
        val withPlayer = PlayerTeardownTiming(PlayerTeardownTiming.SITE_EXIT, clock::now)
        withPlayer.hadEngine = true
        val slow = PlayerTeardownTiming(PlayerTeardownTiming.SITE_SWITCH, clock::now)
        clock.at += PlayerTeardownTiming.SLOW_MS
        slow.mark("jobs")

        assertTrue(withPlayer.worthKeeping())
        assertTrue(slow.worthKeeping())
    }

    @Test
    fun `the exit line shows the screen thread time and the work handed off`() {
        val clock = Clock()
        val timing = PlayerTeardownTiming(PlayerTeardownTiming.SITE_EXIT, clock::now)
        for ((part, ms) in listOf("prep" to 12L, "release" to 400L, "close" to 1L)) {
            clock.at += ms
            timing.mark(part)
        }
        timing.offMain(38L, ranOnMain = false)

        assertEquals(
            "PLAYER_TEARDOWN site=exit prep=12ms release=400ms close=1ms total=413ms " +
                "mainMs=413 cancelOffMainMs=38 cancelOnMain=0",
            timing.line(true)
        )
        assertEquals("PLAYER_TEARDOWN site=exit prep=12ms release=400ms close=1ms engine=next", timing.line(false))
    }

    @Test
    fun `slow handed off work is kept`() {
        val timing = PlayerTeardownTiming(PlayerTeardownTiming.SITE_EXIT, Clock()::now)
        timing.offMain(PlayerTeardownTiming.SLOW_MS, ranOnMain = false)

        assertTrue(timing.worthKeeping())
    }

    @Test
    fun `a closing player starts no background list fill`() {
        assertFalse(ClosingPlayerWork.mayStartBackgroundLoad(background = true, sessionClosed = true))
        assertTrue(ClosingPlayerWork.mayStartBackgroundLoad(background = true, sessionClosed = false))
        assertTrue(ClosingPlayerWork.mayStartBackgroundLoad(background = false, sessionClosed = true))
    }

    @After
    fun restoreTeardownThread() {
        PlayerTeardownThread.execute = defaultExecute
    }

    private val defaultExecute = PlayerTeardownThread.execute

    @Test
    fun `jobs are cancelled on the teardown thread, not the caller`() {
        val queued = mutableListOf<Runnable>()
        PlayerTeardownThread.execute = { queued += it }
        val old = Job()
        val newer = Job()
        var spent: Long? = null

        PlayerTeardownThread.cancel(listOf(old)) { spent = it }

        assertTrue(old.isActive)
        assertEquals(1, queued.size)
        queued.single().run()
        assertTrue(old.isCancelled)
        assertTrue(newer.isActive)
        assertTrue(spent != null)
    }

    @Test
    fun `nothing to cancel and no report hands nothing off`() {
        val queued = mutableListOf<Runnable>()
        PlayerTeardownThread.execute = { queued += it }

        PlayerTeardownThread.cancel(emptyList())

        assertTrue(queued.isEmpty())
    }
}
