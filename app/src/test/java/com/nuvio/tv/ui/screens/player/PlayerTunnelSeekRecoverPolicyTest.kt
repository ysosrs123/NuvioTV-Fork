package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerTunnelSeekRecoverPolicyTest {

    private val interval = PlayerTunnelSeekRecoverPolicy.CHECK_MS

    private fun sample(
        positionMs: Long,
        tunneled: Boolean = true,
        hasVideo: Boolean = true,
        framesReportedBefore: Boolean = true,
        picture: Boolean = false,
        ready: Boolean = true,
        playWhenReady: Boolean = true,
        userPaused: Boolean = false,
    ) = PlayerTunnelSeekRecoverPolicy.Sample(
        tunneled, hasVideo, framesReportedBefore, picture, ready, playWhenReady, userPaused, positionMs,
    )

    private fun playing(count: Int, startMs: Long = 702_959L, stepMs: Long = interval) =
        List(count) { sample(startMs + it * stepMs) }

    private fun run(samples: List<PlayerTunnelSeekRecoverPolicy.Sample>): Pair<PlayerTunnelSeekRecoverPolicy.Decision, Int> {
        var state = PlayerTunnelSeekRecoverPolicy.State()
        samples.forEachIndexed { index, sample ->
            val step = PlayerTunnelSeekRecoverPolicy.step(state, sample)
            state = step.state
            if (step.decision != PlayerTunnelSeekRecoverPolicy.Decision.Continue) return step.decision to index
        }
        return PlayerTunnelSeekRecoverPolicy.Decision.Continue to samples.size
    }

    @Test
    fun `no picture three seconds after ready while the clock runs asks for one restart`() {
        val (decision, index) = run(playing(40))
        assertEquals(PlayerTunnelSeekRecoverPolicy.Decision.Recover, decision)
        assertEquals((PlayerTunnelSeekRecoverPolicy.NO_PICTURE_MS / interval - 1).toInt(), index)
    }

    @Test
    fun `a picture after the seek ends the watch`() {
        val samples = playing(4) + sample(703_959L, picture = true) + playing(30, startMs = 704_000L)
        assertEquals(PlayerTunnelSeekRecoverPolicy.Decision.Stop to 4, run(samples))
    }

    @Test
    fun `never acts without a tunnel or a video track`() {
        assertEquals(PlayerTunnelSeekRecoverPolicy.Decision.Stop, run(listOf(sample(0L, tunneled = false))).first)
        assertEquals(PlayerTunnelSeekRecoverPolicy.Decision.Stop, run(listOf(sample(0L, hasVideo = false))).first)
    }

    @Test
    fun `a decoder that never reported a tunnelled frame is left alone`() {
        val samples = List(40) { sample(it * interval, framesReportedBefore = false) }
        assertEquals(PlayerTunnelSeekRecoverPolicy.Decision.Stop, run(samples).first)
    }

    @Test
    fun `buffering and pauses restart the count`() {
        val samples = playing(10) + sample(705_459L, ready = false) + sample(705_459L, playWhenReady = false) +
            sample(705_459L, userPaused = true) + playing(40, startMs = 705_459L)
        val (decision, index) = run(samples)
        assertEquals(PlayerTunnelSeekRecoverPolicy.Decision.Recover, decision)
        assertEquals(13 + (PlayerTunnelSeekRecoverPolicy.NO_PICTURE_MS / interval - 1).toInt(), index)
    }

    @Test
    fun `while paused or buffering nothing happens`() {
        val paused = List(100) { sample(702_959L, playWhenReady = false) }
        assertEquals(PlayerTunnelSeekRecoverPolicy.Decision.Continue, run(paused).first)
        val buffering = List(100) { sample(702_959L, ready = false) }
        assertEquals(PlayerTunnelSeekRecoverPolicy.Decision.Continue, run(buffering).first)
    }

    @Test
    fun `a stopped clock is left to the tunnel watchdog`() {
        val samples = List(100) { sample(702_959L) }
        assertEquals(PlayerTunnelSeekRecoverPolicy.Decision.Continue, run(samples).first)
    }

    @Test
    fun `a slow clock waits until it has clearly moved`() {
        val (decision, index) = run(playing(60, stepMs = interval / 2))
        assertEquals(PlayerTunnelSeekRecoverPolicy.Decision.Recover, decision)
        assertTrue(index > (PlayerTunnelSeekRecoverPolicy.NO_PICTURE_MS / interval - 1).toInt())
    }

    @Test
    fun `jumps in position do not count as running`() {
        val samples = List(40) { sample(702_959L + it * 10_000L) }
        assertEquals(PlayerTunnelSeekRecoverPolicy.Decision.Continue, run(samples).first)
    }

    @Test
    fun `the watch gives up after its limit`() {
        val limit = (PlayerTunnelSeekRecoverPolicy.WATCH_LIMIT_MS / interval).toInt()
        val samples = List(limit + 1) { sample(702_959L, ready = false) }
        assertEquals(PlayerTunnelSeekRecoverPolicy.Decision.Stop to limit, run(samples))
    }

    @Test
    fun `the property turns it off`() {
        assertTrue(PlayerTunnelSeekRecoverPolicy.enabled(null))
        assertTrue(PlayerTunnelSeekRecoverPolicy.enabled(""))
        assertTrue(PlayerTunnelSeekRecoverPolicy.enabled("1"))
        assertFalse(PlayerTunnelSeekRecoverPolicy.enabled("0"))
        assertFalse(PlayerTunnelSeekRecoverPolicy.enabled(" off "))
        assertFalse(PlayerTunnelSeekRecoverPolicy.enabled("false"))
    }
}
