package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.ui.screens.player.AudioSinkStuckDetector.Reason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplugPassthroughRetryTest {

    /** The steps the player takes, in the order it takes them, for three write errors ending at [nowMs]. */
    private class Playback(var hdmiReturnedAtMs: Long = 0L, private var spent: Int = 0) {
        private val detector = AudioSinkStuckDetector()
        private var retriedReturnAtMs = 0L

        fun writeErrorsEndingAt(nowMs: Long): String? {
            val trigger = (2 downTo 0).firstNotNullOfOrNull { detector.onRecoverableWriteError(nowMs - it * 100L, 1_095_808L) }
                ?: return null
            val left = autoRecoveriesLeft(spent)
            if (ReplugPassthroughRetry.allowed(trigger.reason, nowMs, hdmiReturnedAtMs, retriedReturnAtMs, left)) {
                spent += 1
                retriedReturnAtMs = hdmiReturnedAtMs
                detector.reset()
                return "passthrough"
            }
            if (left == 0) return "refused"
            spent += 1
            return "decode"
        }
    }

    @Test
    fun `errors after a replug try passthrough once, then decode`() {
        val playback = Playback(hdmiReturnedAtMs = 100_000L)
        assertEquals("passthrough", playback.writeErrorsEndingAt(109_100L))
        assertEquals("decode", playback.writeErrorsEndingAt(120_000L))
    }

    @Test
    fun `a new replug allows one more try`() {
        val playback = Playback(hdmiReturnedAtMs = 100_000L)
        assertEquals("passthrough", playback.writeErrorsEndingAt(109_100L))
        playback.hdmiReturnedAtMs = 200_000L
        assertEquals("passthrough", playback.writeErrorsEndingAt(210_000L))
        assertEquals("decode", playback.writeErrorsEndingAt(220_000L))
    }

    @Test
    fun `with four recoveries spent the last one goes to decoding`() {
        assertEquals("decode", Playback(hdmiReturnedAtMs = 100_000L, spent = 4).writeErrorsEndingAt(109_100L))
    }

    @Test
    fun `with three spent there is room for the try and for decoding`() {
        val playback = Playback(hdmiReturnedAtMs = 100_000L, spent = 3)
        assertEquals("passthrough", playback.writeErrorsEndingAt(109_100L))
        assertEquals("decode", playback.writeErrorsEndingAt(120_000L))
    }

    @Test
    fun `replug after replug still ends in decoding`() {
        val playback = Playback()
        val steps = (1..5).map { replug ->
            playback.hdmiReturnedAtMs = replug * 100_000L
            playback.writeErrorsEndingAt(replug * 100_000L + 9_100L)
        }
        assertEquals(List(4) { "passthrough" } + "decode", steps)
    }

    @Test
    fun `without a replug the film is decoded at once`() {
        assertEquals("decode", Playback().writeErrorsEndingAt(109_100L))
    }

    @Test
    fun `a replug long ago does not count`() {
        assertTrue(allowed(nowMs = 100_000L + ReplugPassthroughRetry.WINDOW_MS))
        assertFalse(allowed(nowMs = 100_001L + ReplugPassthroughRetry.WINDOW_MS))
    }

    @Test
    fun `a rebuffer loop still decodes`() {
        assertFalse(allowed(nowMs = 109_100L, reason = Reason.REBUFFER_LOOP))
    }

    private fun allowed(nowMs: Long, reason: Reason = Reason.RECOVERABLE_WRITE_ERRORS) =
        ReplugPassthroughRetry.allowed(reason, nowMs, hdmiReturnedAtMs = 100_000L, retriedReturnAtMs = 0L, recoveriesLeft = 5)
}
