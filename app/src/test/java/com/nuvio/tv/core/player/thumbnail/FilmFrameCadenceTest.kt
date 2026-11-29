package com.nuvio.tv.core.player.thumbnail

import com.nuvio.tv.core.player.thumbnail.PlaybackDecodePacer.Event
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Frame gaps that leave off the usual beat, and the pace that follows them. */
class FilmFrameCadenceTest {
    private val vsync60Ns = 16_683_350L

    /**
     * [count] frames at [fps] shown on a [displayHz] screen: each frame's release time is the next vsync after its own
     * time, and the player hands it over [leadNs] before that (0 to 50 ms early in the real player).
     */
    private fun FrameCadenceCounter.play(count: Int, fps: Double, displayHz: Double, lead: (Int) -> Long) {
        val vsync = 1e9 / displayHz
        for (i in 0 until count) {
            val due = 10_000_000_000.0 + i * 1e9 / fps
            val release = (kotlin.math.ceil(due / vsync) * vsync).toLong()
            onFrame(release - lead(i), release)
        }
    }

    private fun FrameCadenceCounter.judge(): Boolean = drain().let { FilmFrameCadence.uneven(it[0], it[1]) }

    @Test fun aFilmOnTimeIsEvenWhateverTheScreenRate() {
        val c = FrameCadenceCounter()
        val lead = { i: Int -> 38_000_000L + (i * 7_919L % 12_000_000L) } // 38 to 50 ms early, as the player hands them over
        for ((fps, hz) in listOf(24_000 / 1001.0 to 24_000 / 1001.0, 24_000 / 1001.0 to 60.0, 25.0 to 60.0, 50.0 to 60.0, 24.0 to 50.0)) {
            c.play(48, fps, hz, lead)
            val w = c.drain()
            assertEquals("$fps on $hz", 48, w[0])
            assertEquals("$fps on $hz", 0, w[1])
        }
    }

    @Test fun framesHandedOverTooLateMakeTheSecondUneven() {
        val c = FrameCadenceCounter()
        // A held-up player thread: two frames of 24 reach it 5 ms before their vsync, one after it.
        c.play(24, 24_000 / 1001.0, 60.0) { i -> if (i == 5) 5_000_000L else if (i == 17) -3_000_000L else 45_000_000L }
        assertTrue(c.judge())
        c.play(24, 24_000 / 1001.0, 60.0) { i -> if (i == 5) 5_000_000L else 45_000_000L }
        assertFalse(c.judge())
    }

    @Test fun theMedianLeadIsKeptPerPlaybackInTwoMillisecondSteps() {
        val c = FrameCadenceCounter()
        assertEquals(-1 to 0, c.takeMedianLead())
        c.play(48, 24_000 / 1001.0, 60.0) { i -> if (i < 10) 5_000_000L else 44_500_000L }
        assertEquals(44 to 48, c.takeMedianLead())
        assertEquals(-1 to 0, c.takeMedianLead())
        c.play(3, 24.0, 24.0) { i -> if (i == 0) -4_000_000L else 300_000_000L }
        assertEquals(100 to 3, c.takeMedianLead())
    }

    @Test fun framesWithNoReleaseTimeAreNotCounted() {
        val c = FrameCadenceCounter()
        repeat(30) { c.onFrame(1_000_000_000L + it * vsync60Ns, 0L) }
        assertEquals(0, c.drain()[0])
    }

    @Test fun tooFewFramesSayNothing() {
        assertFalse(FilmFrameCadence.uneven(9, 9))
        assertTrue(FilmFrameCadence.uneven(20, 2))
        assertFalse(FilmFrameCadence.uneven(20, 1))
    }

    @Test fun unevenSecondsNearDecodesSlowThePaceThenStopIt() {
        val p = PlaybackDecodePacer()
        var now = 100_000L
        p.decodeStarted(now)
        assertEquals(0L, p.paceFor(0L))
        assertEquals(2_000L, p.paceFor(2_000L))
        assertEquals(Event.NONE, p.observeUneven(now, uneven = true, excluded = false))
        assertEquals(Event.NONE, p.observeUneven(now + 1_000, uneven = true, excluded = false))
        assertEquals(Event.SLOWER, p.observeUneven(now + 2_000, uneven = true, excluded = false))
        assertEquals(1, p.level)
        assertEquals(1_000L, p.paceFor(0L))
        assertEquals(4_000L, p.paceFor(2_000L))
        now += 3_000
        repeat(2) { assertEquals(Event.NONE, p.observeUneven(now + it * 1_000L, uneven = true, excluded = false)) }
        assertEquals(Event.SLOWER, p.observeUneven(now + 2_000, uneven = true, excluded = false))
        assertEquals(2_000L, p.paceFor(0L))
        now += 3_000
        repeat(2) { p.observeUneven(now + it * 1_000L, uneven = true, excluded = false) }
        assertEquals(Event.STOPPED_DROPS, p.observeUneven(now + 2_000, uneven = true, excluded = false))
        assertFalse(p.allows(settleTarget = false))
        assertTrue(p.allows(settleTarget = true))
    }

    @Test fun unevenSecondsAwayFromDecodesOrAroundASeekAreNotBlamed() {
        val p = PlaybackDecodePacer()
        repeat(10) { assertEquals(Event.NONE, p.observeUneven(100_000L + it * 1_000L, uneven = true, excluded = false)) }
        p.decodeStarted(200_000L)
        repeat(10) { assertEquals(Event.NONE, p.observeUneven(200_000L + it * 1_000L, uneven = true, excluded = true)) }
        assertEquals(0, p.level)
    }

    @Test fun theNoPausePaceComesBackAfterQuietMinutes() {
        val p = PlaybackDecodePacer()
        p.decodeStarted(100_000L)
        repeat(3) { p.observeUneven(100_000L + it * 1_000L, uneven = true, excluded = false) }
        assertEquals(1, p.level)
        assertEquals(Event.NONE, p.observeUneven(150_000L, uneven = false, excluded = false))
        assertEquals(Event.FASTER, p.observeUneven(102_000L + PlaybackDecodePacer.RECOVER_MS, uneven = false, excluded = false))
        assertEquals(0L, p.paceFor(0L))
    }
}
