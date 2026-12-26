package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioSinkStuckDetectorTest {

    private val stuckAt = 1_207_858L

    @Test
    fun `three write errors in ten seconds at the same spot fall back once`() {
        val detector = AudioSinkStuckDetector()
        assertNull(detector.onRecoverableWriteError(0L, stuckAt))
        assertNull(detector.onRecoverableWriteError(550L, stuckAt))
        val trigger = detector.onRecoverableWriteError(1_100L, stuckAt)
        assertEquals(AudioSinkStuckDetector.Trigger(AudioSinkStuckDetector.Reason.RECOVERABLE_WRITE_ERRORS, 3), trigger)
        assertEquals("recoverable_write_errors", trigger!!.reason.label)
    }

    @Test
    fun `a single blip never falls back`() {
        val detector = AudioSinkStuckDetector()
        assertNull(detector.onRecoverableWriteError(0L, stuckAt))
        assertNull(detector.onRebuffer(200L, stuckAt, bufferedMs = 60_000L))
    }

    @Test
    fun `errors spread over more than ten seconds do not fall back`() {
        val detector = AudioSinkStuckDetector()
        assertNull(detector.onRecoverableWriteError(0L, stuckAt))
        assertNull(detector.onRecoverableWriteError(6_000L, stuckAt))
        assertNull(detector.onRecoverableWriteError(12_000L, stuckAt))
        assertNull(detector.onRecoverableWriteError(18_500L, stuckAt))
    }

    @Test
    fun `errors while the position moves do not fall back`() {
        val detector = AudioSinkStuckDetector()
        assertNull(detector.onRecoverableWriteError(0L, 10_000L))
        assertNull(detector.onRecoverableWriteError(1_000L, 11_000L))
        assertNull(detector.onRecoverableWriteError(2_000L, 12_000L))
        assertNull(detector.onRecoverableWriteError(3_000L, 13_000L))
    }

    @Test
    fun `errors after the position moved start a fresh count`() {
        val detector = AudioSinkStuckDetector()
        assertNull(detector.onRecoverableWriteError(0L, stuckAt))
        assertNull(detector.onRecoverableWriteError(500L, stuckAt))
        assertNull(detector.onRecoverableWriteError(1_000L, stuckAt + 2_000L))
        assertNull(detector.onRecoverableWriteError(1_500L, stuckAt + 2_000L))
        assertNotNull(detector.onRecoverableWriteError(2_000L, stuckAt + 2_000L))
    }

    private fun decide(
        outputReady: Boolean = true,
        recoveryRunning: Boolean = false,
        tunneling: Boolean = false,
        nowMs: Long = 100_000L,
        lastOutputChangeMs: Long = 0L
    ) = AudioSinkStuckDetector.decide(outputReady, recoveryRunning, tunneling, nowMs, lastOutputChangeMs)

    @Test
    fun `fires when the output is there and nothing else is recovering`() {
        assertEquals(AudioSinkStuckDetector.Decision.FIRE, decide())
        assertEquals(AudioSinkStuckDetector.Decision.FIRE, decide(lastOutputChangeMs = 100_000L - 8_000L))
    }

    @Test
    fun `a missing HDMI output resets instead of falling back`() {
        assertEquals(AudioSinkStuckDetector.Decision.RESET, decide(outputReady = false))
    }

    @Test
    fun `held while a recovery waits for the output`() {
        assertEquals(AudioSinkStuckDetector.Decision.SKIP, decide(recoveryRunning = true))
        assertEquals(AudioSinkStuckDetector.Decision.SKIP, decide(outputReady = false, recoveryRunning = true))
    }

    @Test
    fun `held for a few seconds after a display or output change`() {
        assertEquals(AudioSinkStuckDetector.Decision.SKIP, decide(lastOutputChangeMs = 100_000L - 2_000L))
        assertEquals(AudioSinkStuckDetector.Decision.SKIP, decide(lastOutputChangeMs = 100_000L - 7_999L))
    }

    @Test
    fun `never fires with tunnelling on`() {
        assertEquals(AudioSinkStuckDetector.Decision.SKIP, decide(tunneling = true))
    }

    @Test
    fun `rebuffer loop with a full buffer falls back once`() {
        val detector = AudioSinkStuckDetector()
        var trigger: AudioSinkStuckDetector.Trigger? = null
        var calls = 0
        for (i in 0 until 30) {
            calls++
            trigger = detector.onRebuffer(i * 550L, stuckAt, bufferedMs = 60_000L)
            if (trigger != null) break
        }
        assertEquals(AudioSinkStuckDetector.Trigger(AudioSinkStuckDetector.Reason.REBUFFER_LOOP, 21), trigger)
        assertEquals(21, calls)
        assertNull(detector.onRebuffer(30_000L, stuckAt, bufferedMs = 60_000L))
    }

    @Test
    fun `rebuffers with a thin buffer do not count`() {
        val detector = AudioSinkStuckDetector()
        for (i in 0 until 40) {
            assertNull(detector.onRebuffer(i * 500L, stuckAt, bufferedMs = 5_000L))
        }
    }

    @Test
    fun `rebuffers spread over more than thirty seconds do not fall back`() {
        val detector = AudioSinkStuckDetector()
        for (i in 0 until 60) {
            assertNull(detector.onRebuffer(i * 2_000L, stuckAt, bufferedMs = 60_000L))
        }
    }

    @Test
    fun `a seek clears the count`() {
        val detector = AudioSinkStuckDetector()
        assertNull(detector.onRecoverableWriteError(0L, stuckAt))
        assertNull(detector.onRecoverableWriteError(500L, stuckAt))
        detector.onSeek()
        assertNull(detector.onRecoverableWriteError(1_000L, stuckAt))
        assertNull(detector.onRecoverableWriteError(1_500L, stuckAt))
        assertNotNull(detector.onRecoverableWriteError(2_000L, stuckAt))
    }

    @Test
    fun `never fires twice until reset for a new stream`() {
        val detector = AudioSinkStuckDetector()
        detector.onRecoverableWriteError(0L, stuckAt)
        detector.onRecoverableWriteError(100L, stuckAt)
        assertNotNull(detector.onRecoverableWriteError(200L, stuckAt))
        for (i in 1..10) assertNull(detector.onRecoverableWriteError(200L + i * 100L, stuckAt))
        for (i in 0 until 30) assertNull(detector.onRebuffer(2_000L + i * 500L, stuckAt, bufferedMs = 60_000L))
        detector.onSeek()
        for (i in 0 until 5) assertNull(detector.onRecoverableWriteError(20_000L + i * 100L, stuckAt))

        detector.reset()
        assertNull(detector.onRecoverableWriteError(40_000L, 0L))
        assertNull(detector.onRecoverableWriteError(40_100L, 0L))
        assertNotNull(detector.onRecoverableWriteError(40_200L, 0L))
    }

    @Test
    fun anHdmiRouteWithNothingTakingTheStreamIsNotAnOutput() {
        assertFalse(AudioSinkStuckDetector.outputPresent(emptySet(), "type:hdmi|name:AM9"))
        assertTrue(AudioSinkStuckDetector.outputPresent(setOf(14), "type:hdmi|name:AM9"))
        assertTrue(AudioSinkStuckDetector.outputPresent(emptySet(), "type:built_in_speaker|name:smart_tv_pro"))
        assertFalse(AudioSinkStuckDetector.outputPresent(emptySet(), null))
    }

    @Test
    fun `sound through Arc's own output counts as undecoded, also while its track is closed`() {
        fun undecoded(android: Boolean = false, direct: Boolean = false, own: Boolean = false) =
            AudioSinkStuckDetector.goesOutUndecoded(androidPassthrough = android, sinkDirect = direct, ownOutputActive = own)

        assertTrue(undecoded(direct = true, own = true))
        assertTrue(undecoded(direct = true))
        assertTrue(undecoded(own = true))
        assertTrue(undecoded(android = true))
        assertFalse(undecoded())
    }

    @Test
    fun `a full buffer is not rebuilt while the TV is on another input`() {
        val ready = AudioSinkStuckDetector.outputReady(
            undecoded = true,
            listedFormatsBefore = true,
            live = emptySet(),
            routeKey = "type:hdmi|name:AM9"
        )
        assertEquals(
            AudioSinkStuckDetector.Decision.RESET,
            AudioSinkStuckDetector.decide(
                outputReady = ready,
                recoveryRunning = false,
                tunneling = false,
                nowMs = 100_000L,
                lastOutputChangeMs = 0L
            )
        )
    }

    @Test
    fun `an output that never listed a format in this film counts as there while it is a route`() {
        fun ready(undecoded: Boolean, before: Boolean, live: Set<Int>, route: String?) =
            AudioSinkStuckDetector.outputReady(undecoded, listedFormatsBefore = before, live = live, routeKey = route)
        val optical = "type:spdif|name:optical"

        assertTrue(ready(undecoded = true, before = false, live = emptySet(), route = optical))
        assertFalse(ready(undecoded = true, before = false, live = emptySet(), route = null))
        assertFalse(ready(undecoded = true, before = true, live = emptySet(), route = optical))
        assertTrue(ready(undecoded = true, before = true, live = setOf(14), route = "type:hdmi|name:AM9"))
        assertTrue(ready(undecoded = false, before = true, live = emptySet(), route = "type:hdmi|name:AM9"))
        assertFalse(ready(undecoded = false, before = true, live = emptySet(), route = null))
    }
}
