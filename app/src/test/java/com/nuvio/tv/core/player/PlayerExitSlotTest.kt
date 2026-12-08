package com.nuvio.tv.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerExitSlotTest {

    private class Posted(val delayMs: Long, val work: Runnable)

    private var clock = 10_000L
    private val posted = ArrayList<Posted>()
    private val lines = ArrayList<String>()
    private val slot = PlayerExitSlot(
        schedule = { delayMs, work -> posted += Posted(delayMs, work) },
        now = { clock },
        log = { lines += it }
    )

    @Test
    fun `a held release waits until something runs it`() {
        var runs = 0
        slot.hold("film", 1_500L) { _, _ -> runs++ }

        assertEquals(0, runs)
        assertTrue(slot.isHeld)
        assertEquals(1_500L, posted.single().delayMs)
    }

    @Test
    fun `the next player runs the held release first and only once`() {
        val order = ArrayList<String>()
        slot.hold("film", 1_500L) { by, _ -> order += "release by $by" }
        clock += 900L

        assertTrue(slot.runNow(PlayerExitSlot.BY_NEXT_PLAYER))
        order += "next player builds"
        assertFalse(slot.runNow(PlayerExitSlot.BY_CLEARED))
        posted.forEach { it.work.run() }

        assertEquals(listOf("release by next_player", "next player builds"), order)
        assertFalse(slot.isHeld)
        assertTrue(lines.single().contains("heldMs=900"))
    }

    @Test
    fun `the fallback runs a release nothing else ran`() {
        var by: String? = null
        slot.hold("film", 1_500L) { reason, _ -> by = reason }

        posted.single().work.run()

        assertEquals(PlayerExitSlot.BY_TIMER, by)
    }

    @Test
    fun `an old fallback does not run a newer release`() {
        val runs = ArrayList<String>()
        slot.hold("first", 1_500L) { by, _ -> runs += "first:$by" }
        val firstTimer = posted.single()
        slot.hold("second", 1_500L) { by, _ -> runs += "second:$by" }

        firstTimer.work.run()

        assertEquals(listOf("first:next_exit"), runs)
        assertTrue(slot.isHeld)
    }

    @Test
    fun `run soon posts the release behind the current frame`() {
        var runs = 0
        slot.hold("film", 1_500L) { _, _ -> runs++ }
        posted.clear()

        slot.runSoon(PlayerExitSlot.BY_SCREEN)

        assertEquals(0, runs)
        assertEquals(0L, posted.single().delayMs)
        posted.single().work.run()
        assertEquals(1, runs)
    }

    @Test
    fun `run soon with nothing held posts nothing`() {
        slot.runSoon(PlayerExitSlot.BY_SCREEN)

        assertTrue(posted.isEmpty())
    }

    @Test
    fun `display mode restore waits for the held release`() {
        val order = ArrayList<String>()
        slot.hold("film", 1_500L) { _, _ -> order += "decoder released" }

        slot.afterRelease { order += "display mode restored" }
        assertTrue(order.isEmpty())
        slot.runNow(PlayerExitSlot.BY_SCREEN)

        assertEquals(listOf("decoder released", "display mode restored"), order)
    }

    @Test
    fun `with nothing held the restore runs at once`() {
        var restored = false

        slot.afterRelease { restored = true }

        assertTrue(restored)
    }

    @Test
    fun `a release that asks for itself again does not run twice`() {
        var runs = 0
        slot.hold("film", 1_500L) { _, _ ->
            runs++
            assertFalse(slot.runNow(PlayerExitSlot.BY_CLEARED))
        }

        slot.runNow(PlayerExitSlot.BY_SCREEN)

        assertEquals(1, runs)
    }

    @Test
    fun `a failing release still frees the slot and runs the waiting work`() {
        var restored = false
        slot.hold("film", 1_500L) { _, _ -> throw IllegalStateException("boom") }
        slot.afterRelease { restored = true }

        assertTrue(slot.runNow(PlayerExitSlot.BY_SCREEN))

        assertFalse(slot.isHeld)
        assertTrue(restored)
    }

    @Test
    fun `the teardown line of a held release names the back press part`() {
        var at = 0L
        val now = PlayerTeardownTiming(PlayerTeardownTiming.SITE_EXIT) { at }
        at = 12L
        now.mark("flush")
        at = 40L
        now.mark("pause")
        val later = PlayerTeardownTiming(PlayerTeardownTiming.SITE_EXIT) { at }
        later.releasedLater(now, heldMs = 310L, by = PlayerExitSlot.BY_SCREEN)
        at = 140L
        later.mark("release")

        val line = later.line(finished = true)

        assertTrue(line, line.endsWith("now=flush:12,pause:28 nowMs=40 heldMs=310 by=screen"))
        assertFalse(later.line(finished = false).contains("heldMs"))
    }

    @Test
    fun `exit state flushes once and ends released`() {
        val state = PlayerExitState()

        assertFalse(state.skipFlush())
        assertTrue(state.begin())
        assertFalse(state.begin())
        state.flushed()
        assertTrue(state.pending)
        assertTrue(state.skipFlush())
        state.finished()

        assertFalse(state.pending)
        assertTrue(state.released)
        assertTrue(state.skipFlush())
        assertFalse(state.begin())
    }

    @Test
    fun `the early part runs on its own message before the release`() {
        val order = ArrayList<String>()
        slot.hold("film", 1_500L, early = { order += "session" }) { by, _ -> order += "release by $by" }

        assertEquals(listOf(PlayerExitSlot.EARLY_MS, 1_500L), posted.map { it.delayMs })
        posted[0].work.run()
        assertEquals(listOf("session"), order)
        assertTrue(slot.isHeld)

        slot.runNow(PlayerExitSlot.BY_CLEARED)

        assertEquals(listOf("session", "release by cleared"), order)
        assertTrue(lines.first(), lines.first().startsWith("PLAYER_EXIT_EARLY: label=film"))
    }

    @Test
    fun `a release that comes first runs the early part first and only once`() {
        val order = ArrayList<String>()
        slot.hold("film", 1_500L, early = { order += "session" }) { _, _ -> order += "release" }

        slot.runNow(PlayerExitSlot.BY_NEXT_PLAYER)
        posted.forEach { it.work.run() }

        assertEquals(listOf("session", "release"), order)
    }

    @Test
    fun `an early part of an older exit does not run under a newer one`() {
        val order = ArrayList<String>()
        slot.hold("first", 1_500L, early = { order += "first session" }) { _, _ -> order += "first release" }
        slot.hold("second", 1_500L, early = { order += "second session" }) { _, _ -> order += "second release" }

        posted[0].work.run()

        assertEquals(listOf("first session", "first release"), order)
    }

    @Test
    fun `a failing early part still lets the release run`() {
        var released = false
        slot.hold("film", 1_500L, early = { error("session") }) { _, _ -> released = true }

        posted[0].work.run()
        slot.runNow(PlayerExitSlot.BY_SCREEN)

        assertTrue(released)
        assertTrue(lines.any { it.contains("failed IllegalStateException") })
    }

    @Test
    fun `the release waits for the exit flush and sees what it did`() {
        val queued = ArrayList<Runnable>()
        val flush = PlayerExitFlush(execute = { queued += it })
        var saved = 0
        flush.start { saved++ }

        assertFalse(flush.isDone)
        assertFalse(flush.await(1L))
        queued.single().run()

        assertTrue(flush.await(1L))
        assertEquals(1, saved)
        assertTrue(flush.spentMs >= 0L)
    }

    @Test
    fun `a failing exit flush is kept for the log and still counts as done`() {
        val flush = PlayerExitFlush(execute = { it.run() })

        flush.start { throw IllegalStateException("store") }

        assertTrue(flush.await(0L))
        assertEquals("store", flush.failure?.message)
    }

    @Test
    fun `an exit flush the thread refuses runs in place`() {
        val flush = PlayerExitFlush(execute = { throw java.util.concurrent.RejectedExecutionException() })
        var saved = false

        flush.start { saved = true }

        assertTrue(saved)
        assertTrue(flush.isDone)
    }

    @Test
    fun `the exit flush runs on another thread by default`() {
        val flush = PlayerExitFlush()
        var ranOn: Thread? = null

        flush.start { ranOn = Thread.currentThread() }

        assertTrue(flush.await(5_000L))
        assertEquals("player-exit-flush", ranOn?.name)
    }

    @Test
    fun `slow calls are listed for the back press line`() {
        var at = 0L
        val now = PlayerTeardownTiming(PlayerTeardownTiming.SITE_EXIT) { at }
        now.measure("pauselistener") { at += 40L }
        now.measure("prewarm") { at += 2L }
        now.mark("pause")

        assertEquals("calls=pauselistener:40", now.slowCalls())
        assertEquals("", PlayerTeardownTiming(PlayerTeardownTiming.SITE_EXIT) { 0L }.slowCalls())
    }

    @Test
    fun `a waiting tracker start sees Back from the moment it is pressed`() {
        val state = PlayerExitState()

        assertFalse(state.left)
        state.begin()
        assertTrue(state.left)
        state.finished()
        assertTrue(state.left)
    }
}
