package com.nuvio.tv.ui.screens.player

import androidx.media3.common.C
import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerStallWatchdogPolicyTest {

    private fun evaluate(
        bufferedMs: Long,
        playheadMs: Long,
        stalledForMs: Long,
        durationMs: Long = 3_600_000L,
    ) = PlayerStallWatchdogPolicy.evaluate(
        PlayerStallWatchdogPolicy.Input(
            bufferedPositionMs = bufferedMs,
            playheadMs = playheadMs,
            durationMs = durationMs,
            stalledForMs = stalledForMs,
            thresholdMs = 15_000L,
        )
    )

    @Test
    fun `resets timer while backgrounded even past stall threshold`() {
        val decision = PlayerStallWatchdogPolicy.evaluate(
            PlayerStallWatchdogPolicy.Input(
                bufferedPositionMs = 45_000L,
                playheadMs = 5_000L,
                durationMs = 120_000L,
                stalledForMs = 30_000L,
                isInBackground = true,
            ),
        )
        assertEquals(PlayerStallWatchdogPolicy.Decision.ResetTimer, decision)
    }

    @Test
    fun `waits before the threshold`() {
        assertEquals(
            PlayerStallWatchdogPolicy.Decision.KeepWaiting,
            evaluate(bufferedMs = 100_500L, playheadMs = 100_000L, stalledForMs = 14_999L)
        )
    }

    @Test
    fun `keeps waiting while seconds of film are buffered ahead`() {
        assertEquals(
            PlayerStallWatchdogPolicy.Decision.KeepWaiting,
            evaluate(bufferedMs = 1_005_070L, playheadMs = 1_000_000L, stalledForMs = 15_000L)
        )
        assertEquals(
            PlayerStallWatchdogPolicy.Decision.KeepWaiting,
            evaluate(bufferedMs = 1_001_500L, playheadMs = 1_000_000L, stalledForMs = 40_000L)
        )
    }

    @Test
    fun `skips past the buffered edge once the long wait runs out`() {
        assertEquals(
            PlayerStallWatchdogPolicy.Decision.SeekPastBufferedEdge(1_005_320L),
            evaluate(bufferedMs = 1_005_070L, playheadMs = 1_000_000L, stalledForMs = 60_000L)
        )
    }

    @Test
    fun `stuck request with almost nothing ahead still skips past the edge`() {
        assertEquals(
            PlayerStallWatchdogPolicy.Decision.SeekPastBufferedEdge(1_001_449L),
            evaluate(bufferedMs = 1_001_199L, playheadMs = 1_000_000L, stalledForMs = 15_000L)
        )
        assertEquals(
            PlayerStallWatchdogPolicy.Decision.SeekPastBufferedEdge(1_000_250L + 40L),
            evaluate(bufferedMs = 1_000_040L, playheadMs = 1_000_000L, stalledForMs = 15_000L)
        )
    }

    @Test
    fun `buffered not ahead of the playhead gives up`() {
        assertEquals(
            PlayerStallWatchdogPolicy.Decision.SkipBufferedNotAhead,
            evaluate(bufferedMs = 1_000_000L, playheadMs = 1_000_000L, stalledForMs = 15_000L)
        )
    }

    @Test
    fun `unknown duration gives up`() {
        assertEquals(
            PlayerStallWatchdogPolicy.Decision.SkipUnknownDuration,
            evaluate(bufferedMs = 1_000_500L, playheadMs = 1_000_000L, stalledForMs = 15_000L, durationMs = C.TIME_UNSET)
        )
    }

    @Test
    fun `skip target is capped just before the end`() {
        assertEquals(
            PlayerStallWatchdogPolicy.Decision.SeekPastBufferedEdge(3_599_999L),
            evaluate(bufferedMs = 3_599_900L, playheadMs = 3_599_000L, stalledForMs = 15_000L)
        )
    }

    private fun fullBufferStall(
        playheadMs: Long = 255_630L,
        isInitialLoad: Boolean = false,
        lastRebuildPositionMs: Long? = null,
        isInBackground: Boolean = false,
        stalledForMs: Long = PlayerRuntimeController.STALL_WATCHDOG_THRESHOLD_MS,
        aheadMs: Long = 26_110L,
        playWhenReady: Boolean = true,
        isLoading: Boolean = false,
        isLive: Boolean = false,
    ) = PlayerStallWatchdogPolicy.evaluate(
        PlayerStallWatchdogPolicy.Input(
            bufferedPositionMs = playheadMs + aheadMs,
            playheadMs = playheadMs,
            durationMs = 6_509_408L,
            stalledForMs = stalledForMs,
            isInBackground = isInBackground,
            playWhenReady = playWhenReady,
            isLoading = isLoading,
            isLive = isLive,
            isInitialLoad = isInitialLoad,
            lastRebuildPositionMs = lastRebuildPositionMs,
        ),
    )

    @Test
    fun `rebuilds in place instead of skipping ahead when the buffer is full`() {
        assertEquals(PlayerStallWatchdogPolicy.Decision.RebuildPlayer(255_630L), fullBufferStall())
        assertEquals(
            PlayerStallWatchdogPolicy.Decision.RebuildPlayer(255_630L),
            fullBufferStall(stalledForMs = 60_000L),
        )
    }

    @Test
    fun `before the first picture a full buffer is left to the start-up watchdog`() {
        assertEquals(
            PlayerStallWatchdogPolicy.Decision.KeepWaiting,
            fullBufferStall(isInitialLoad = true, stalledForMs = 60_000L),
        )
    }

    @Test
    fun `a paused film is left alone and waits the full time after play`() {
        assertEquals(
            PlayerStallWatchdogPolicy.Decision.ResetTimer,
            fullBufferStall(playWhenReady = false, stalledForMs = 60_000L),
        )
    }

    @Test
    fun `a player that still loads is not rebuilt`() {
        assertEquals(PlayerStallWatchdogPolicy.Decision.KeepWaiting, fullBufferStall(isLoading = true))
        assertEquals(
            PlayerStallWatchdogPolicy.Decision.SeekPastBufferedEdge(255_630L + 26_110L + 250L),
            fullBufferStall(isLoading = true, stalledForMs = 60_000L),
        )
    }

    @Test
    fun `a live stream is never rebuilt`() {
        assertEquals(PlayerStallWatchdogPolicy.Decision.KeepWaiting, fullBufferStall(isLive = true))
        assertEquals(
            PlayerStallWatchdogPolicy.Decision.SeekPastBufferedEdge(255_630L + 26_110L + 250L),
            fullBufferStall(isLive = true, stalledForMs = 60_000L),
        )
    }

    @Test
    fun `almost nothing buffered is not a full buffer`() {
        assertEquals(
            PlayerStallWatchdogPolicy.Decision.SeekPastBufferedEdge(255_630L + 1_499L + 250L),
            fullBufferStall(aheadMs = 1_499L),
        )
        assertEquals(PlayerStallWatchdogPolicy.Decision.RebuildPlayer(255_630L), fullBufferStall(aheadMs = 1_500L))
    }

    @Test
    fun `full buffer waits for the threshold and for the foreground`() {
        assertEquals(PlayerStallWatchdogPolicy.Decision.KeepWaiting, fullBufferStall(stalledForMs = 14_999L))
        assertEquals(PlayerStallWatchdogPolicy.Decision.ResetTimer, fullBufferStall(isInBackground = true))
    }

    @Test
    fun `rebuilds once per position`() {
        assertEquals(
            PlayerStallWatchdogPolicy.Decision.SkipAlreadyRebuilt,
            fullBufferStall(lastRebuildPositionMs = 254_000L),
        )
        assertEquals(
            PlayerStallWatchdogPolicy.Decision.RebuildPlayer(255_630L),
            fullBufferStall(lastRebuildPositionMs = 60_000L),
        )
    }

    @Test
    fun `a slow start never skips film that is already buffered`() {
        assertEquals(
            PlayerStallWatchdogPolicy.Decision.KeepWaiting,
            fullBufferStall(isInitialLoad = true, isLoading = true, stalledForMs = 60_000L),
        )
    }

    @Test
    fun `a stuck request at the start is still asked for again`() {
        assertEquals(
            PlayerStallWatchdogPolicy.Decision.SeekPastBufferedEdge(255_630L + 800L + 250L),
            fullBufferStall(isInitialLoad = true, isLoading = true, aheadMs = 800L),
        )
    }
}
