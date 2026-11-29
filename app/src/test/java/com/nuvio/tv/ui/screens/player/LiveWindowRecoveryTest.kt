package com.nuvio.tv.ui.screens.player

import androidx.media3.common.PlaybackException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveWindowRecoveryTest {

    private val behind = PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW

    private fun recovery(allowance: Int = 3) = LiveWindowRecovery(allowance = allowance, healthyPlayMs = 120_000L)

    /** Plays from [fromMs] to [toMs], then falls behind the live window. */
    private fun LiveWindowRecovery.playThenFallBehind(fromMs: Long, toMs: Long): Boolean {
        onPlayingChanged(true, fromMs)
        onPlayingChanged(false, toMs)
        return shouldRecover(behind, toMs)
    }

    @Test
    fun `falling behind the live window is recovered`() {
        assertTrue(recovery().shouldRecover(behind, nowMs = 1_000L))
    }

    @Test
    fun `other errors are left to the usual handling`() {
        val recovery = recovery()
        assertFalse(recovery.shouldRecover(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, nowMs = 1_000L))
        assertFalse(recovery.shouldRecover(PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED, nowMs = 1_000L))
    }

    @Test
    fun `other errors do not use up the allowance`() {
        val recovery = recovery(allowance = 1)
        assertFalse(recovery.shouldRecover(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, nowMs = 0L))
        assertTrue(recovery.shouldRecover(behind, nowMs = 1_000L))
    }

    @Test
    fun `a stream that falls behind every 16 seconds is given up after the allowance`() {
        val recovery = recovery()
        assertTrue(recovery.playThenFallBehind(fromMs = 3_000L, toMs = 16_000L))
        assertTrue(recovery.playThenFallBehind(fromMs = 19_000L, toMs = 32_000L))
        assertTrue(recovery.playThenFallBehind(fromMs = 35_000L, toMs = 48_000L))
        assertFalse(recovery.playThenFallBehind(fromMs = 51_000L, toMs = 64_000L))
        assertFalse(recovery.playThenFallBehind(fromMs = 67_000L, toMs = 80_000L))
    }

    @Test
    fun `a slow cycle is given up as well`() {
        val recovery = recovery()
        assertTrue(recovery.playThenFallBehind(fromMs = 0L, toMs = 90_000L))
        assertTrue(recovery.playThenFallBehind(fromMs = 100_000L, toMs = 190_000L))
        assertTrue(recovery.playThenFallBehind(fromMs = 200_000L, toMs = 290_000L))
        assertFalse(recovery.playThenFallBehind(fromMs = 300_000L, toMs = 390_000L))
    }

    @Test
    fun `healthy play gives the allowance back`() {
        val recovery = recovery(allowance = 1)
        assertTrue(recovery.playThenFallBehind(fromMs = 0L, toMs = 10_000L))
        assertFalse(recovery.playThenFallBehind(fromMs = 12_000L, toMs = 22_000L))
        assertTrue(recovery.playThenFallBehind(fromMs = 30_000L, toMs = 150_000L))
        assertFalse(recovery.playThenFallBehind(fromMs = 152_000L, toMs = 160_000L))
    }

    @Test
    fun `healthy play counts while the stream is still playing`() {
        val recovery = recovery(allowance = 1)
        assertTrue(recovery.shouldRecover(behind, nowMs = 0L))
        recovery.onPlayingChanged(true, 5_000L)
        assertTrue(recovery.shouldRecover(behind, nowMs = 125_000L))
        assertFalse(recovery.shouldRecover(behind, nowMs = 130_000L))
    }

    @Test
    fun `healthy play adds up across pauses and buffering`() {
        val recovery = recovery(allowance = 1)
        assertTrue(recovery.shouldRecover(behind, nowMs = 0L))
        recovery.onPlayingChanged(true, 0L)
        recovery.onPlayingChanged(false, 70_000L)
        recovery.onPlayingChanged(true, 100_000L)
        recovery.onPlayingChanged(false, 150_000L)
        assertTrue(recovery.shouldRecover(behind, nowMs = 150_000L))
    }

    @Test
    fun `time without playing does not give the allowance back`() {
        val recovery = recovery(allowance = 1)
        assertTrue(recovery.shouldRecover(behind, nowMs = 0L))
        recovery.onPlayingChanged(true, 1_000L)
        recovery.onPlayingChanged(false, 6_000L)
        assertFalse(recovery.shouldRecover(behind, nowMs = 600_000L))
    }

    @Test
    fun `a new stream starts with a full allowance`() {
        val recovery = recovery(allowance = 1)
        assertTrue(recovery.shouldRecover(behind, nowMs = 0L))
        assertFalse(recovery.shouldRecover(behind, nowMs = 1_000L))
        recovery.reset()
        assertTrue(recovery.shouldRecover(behind, nowMs = 2_000L))
    }

    @Test
    fun `play on the stream before does not count for the new one`() {
        val recovery = recovery(allowance = 1)
        recovery.onPlayingChanged(true, 0L)
        recovery.reset()
        assertTrue(recovery.shouldRecover(behind, nowMs = 200_000L))
        assertFalse(recovery.shouldRecover(behind, nowMs = 400_000L))
    }
}
