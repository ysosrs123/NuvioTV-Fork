package com.nuvio.tv.ui.screens.player.iec

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IecOutputStallWatchTest {

    private class Box(val needsFrames: Long) {
        var head = 0L
        var written = 0L
        val queued: Long get() = written - head
        var stoppedMs = 0L

        fun runFor(ms: Long) {
            repeat(ms.toInt()) {
                if (queued >= needsFrames && queued > 0L) head += minOf(FRAMES_PER_MS, queued) else stoppedMs++
            }
        }
    }

    private class Memory : IecOutputStallWatch.Memory {
        override var floorMs: Long = 0L
        override var routeKey: String? = null
        override var playCapMs: Long = 0L
        override var playCapRate: Int = 0
    }

    /** A pause as the sink runs it: a tick every 10 ms that writes padding frames while under the level. */
    private fun hold(box: Box, watch: IecOutputStallWatch, fromMs: Long, forMs: Long): Long {
        var now = fromMs
        var fillerFrames = 0L
        while (now < fromMs + forMs) {
            box.runFor(TICK_MS)
            now += TICK_MS
            var wrote = 0
            while (wrote < 16) {
                watch.note(box.head, box.queued, RATE, now * NANOS_PER_MS)
                if (box.queued >= watch.heldLevel(box.queued, LOW_WATER, HELD_MAX, RATE, now * NANOS_PER_MS)) break
                box.written += MAT_FRAMES
                fillerFrames++
                wrote++
            }
        }
        return fillerFrames
    }

    private fun played(box: Box, watch: IecOutputStallWatch, queuedFrames: Long): Long {
        box.written = 5_932_955L + queuedFrames
        box.head = 5_932_955L - 1_920L
        watch.note(box.head, box.queued, RATE, 0L)
        box.head += 1_920L
        watch.note(box.head, box.queued, RATE, 10L * NANOS_PER_MS)
        return 10L
    }

    @Test
    fun formulerZ12_stopsAt185Ms_getsAFloorAndThenNeverStopsAgain() {
        // Inbox 510: head=27274521 written=27310080 queuedMs=185 filler=2, unchanged for 25 s.
        val box = Box(needsFrames = 190L * FRAMES_PER_MS)
        val memory = Memory()
        val watch = IecOutputStallWatch(memory)
        val start = played(box, watch, 27_310_080L - 27_274_521L + 60L * FRAMES_PER_MS)

        hold(box, watch, start, 2_000L)
        assertTrue("floor ${memory.floorMs}", memory.floorMs in 200L..260L)
        assertTrue("three short stops while learning, ${box.stoppedMs} ms", box.stoppedMs in 800L..1_400L)

        val stoppedBefore = box.stoppedMs
        hold(box, watch, start + 2_000L, 25_000L)
        assertEquals("the output runs through the rest of the pause", stoppedBefore, box.stoppedMs)
        assertTrue("queue stays near the floor", box.queued * 1000L / RATE < memory.floorMs + 40L)
    }

    @Test
    fun formulerZ11_stopsAt279Ms_getsAFloorAboveIt() {
        // Inbox 382 / fork 87: head=5932955 written=5986560 queuedMs=279 filler=0, unchanged for 10 s.
        val box = Box(needsFrames = 290L * FRAMES_PER_MS)
        val memory = Memory()
        val watch = IecOutputStallWatch(memory)
        val start = played(box, watch, 5_986_560L - 5_932_955L + 100L * FRAMES_PER_MS)

        hold(box, watch, start, 2_000L)
        assertTrue("floor ${memory.floorMs}", memory.floorMs in 300L..360L)
        val stoppedBefore = box.stoppedMs
        hold(box, watch, start + 2_000L, 10_000L)
        assertEquals(stoppedBefore, box.stoppedMs)
    }

    @Test
    fun aNewFilmOnTheSameBox_startsWithTheFloor() {
        val memory = Memory().apply { floorMs = 229L }
        val box = Box(needsFrames = 190L * FRAMES_PER_MS)
        val watch = IecOutputStallWatch(memory)
        val start = played(box, watch, 250L * FRAMES_PER_MS)
        hold(box, watch, start, 5_000L)
        assertEquals("no stop at all", 0L, box.stoppedMs)
    }

    @Test
    fun am9_headKeepsMoving_levelIsTheLowWaterMarkEveryTime() {
        val box = Box(needsFrames = 0L)
        val memory = Memory()
        val watch = IecOutputStallWatch(memory)
        var now = played(box, watch, 240L * FRAMES_PER_MS)
        repeat(3_000) {
            box.runFor(TICK_MS)
            now += TICK_MS
            watch.note(box.head, box.queued, RATE, now * NANOS_PER_MS)
            assertEquals(LOW_WATER, watch.heldLevel(box.queued, LOW_WATER, HELD_MAX, RATE, now * NANOS_PER_MS))
            if (box.queued < LOW_WATER) box.written += MAT_FRAMES
        }
        assertEquals(0L, memory.floorMs)
        assertEquals(0L, box.stoppedMs)
    }

    @Test
    fun anOutputThatIsGone_getsALittlePaddingAndNoFloor() {
        // The TV is switched off during a pause: the head stops and no top-up brings it back.
        val box = Box(needsFrames = Long.MAX_VALUE)
        val memory = Memory()
        val watch = IecOutputStallWatch(memory)
        val start = played(box, watch, 100L * FRAMES_PER_MS)
        val filler = hold(box, watch, start, 10_000L)
        assertEquals(0L, memory.floorMs)
        assertTrue(
            "no more than the probe reach above where it stopped, ${box.queued}",
            box.queued <= (100L + 100L + 20L) * FRAMES_PER_MS
        )
        assertTrue("filler $filler", filler in 1L..6L)
    }

    @Test
    fun oneBlip_thatEndsRightAfterATopUp_isNotAFloor() {
        val box = Box(needsFrames = 0L)
        val memory = Memory()
        val watch = IecOutputStallWatch(memory)
        var now = played(box, watch, 100L * FRAMES_PER_MS)
        // The head stands still for 320 ms, one top-up is written, then it runs again and never stops.
        now += 320L
        watch.note(box.head, box.queued, RATE, now * NANOS_PER_MS)
        assertTrue(watch.heldLevel(box.queued, LOW_WATER, HELD_MAX, RATE, now * NANOS_PER_MS) > box.queued)
        box.written += MAT_FRAMES
        hold(box, watch, now, 20_000L)
        assertEquals(0L, memory.floorMs)
    }

    @Test
    fun beforeTheHeadEverMoved_nothingIsJudged() {
        val watch = IecOutputStallWatch(Memory())
        watch.note(0L, 100L * FRAMES_PER_MS, RATE, 0L)
        watch.note(0L, 100L * FRAMES_PER_MS, RATE, 5_000L * NANOS_PER_MS)
        assertFalse(watch.stalled(5_000L * NANOS_PER_MS))
        assertEquals(
            LOW_WATER,
            watch.heldLevel(100L * FRAMES_PER_MS, LOW_WATER, HELD_MAX, RATE, 5_000L * NANOS_PER_MS)
        )
    }

    @Test
    fun capMovesAboveAFloorOnly() {
        val buffer = RATE.toLong()
        assertEquals(IecKeepAliveLevels.capFrames(RATE, buffer), IecKeepAliveLevels.capFrames(RATE, buffer, 0L))
        assertEquals(
            (229L + 80L) * FRAMES_PER_MS,
            IecKeepAliveLevels.capFrames(RATE, buffer, 229L * FRAMES_PER_MS)
        )
        assertEquals(
            "a floor well under the usual cap leaves it alone",
            240L * FRAMES_PER_MS,
            IecKeepAliveLevels.capFrames(RATE, buffer, 100L * FRAMES_PER_MS)
        )
        assertEquals(
            "never more than three quarters of a small track",
            30_000L,
            IecKeepAliveLevels.capFrames(RATE, 40_000L, 229L * FRAMES_PER_MS)
        )
        assertEquals(480L * FRAMES_PER_MS, IecKeepAliveLevels.heldMaxFrames(RATE, buffer))
    }

    private companion object {
        const val RATE = 192_000
        const val FRAMES_PER_MS = 192L
        const val MAT_FRAMES = 3_840L
        const val TICK_MS = 10L
        const val NANOS_PER_MS = 1_000_000L
        const val LOW_WATER = 80L * FRAMES_PER_MS
        const val HELD_MAX = 480L * FRAMES_PER_MS
    }
}
