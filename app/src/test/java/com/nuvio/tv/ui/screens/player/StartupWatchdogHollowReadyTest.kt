package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.ui.screens.player.StartupWatchdogDecision.Step
import org.junit.Assert.assertEquals
import org.junit.Test

class StartupWatchdogHollowReadyTest {
    private fun step(
        elapsedMs: Long = 40_000L,
        bufferedAheadMs: Long = 8_566_120_000L,
        lastBufferedAheadMs: Long = 8_566_120_000L,
        positionMs: Long = 30_017L,
        lastPositionMs: Long = 11_787L,
        videoRestarted: Boolean = true,
        playerLoading: Boolean = false,
        bytesSinceStart: Long? = 7_040_000L,
        bytesSinceLastCheck: Long = 7_040_000L,
    ) = StartupWatchdogDecision.next(
        elapsedMs = elapsedMs,
        intervalMs = 20_000L,
        ceilingMs = 60_000L,
        slowStart = false,
        bufferedAheadMs = bufferedAheadMs,
        lastBufferedAheadMs = lastBufferedAheadMs,
        ready = true,
        playing = true,
        positionMs = positionMs,
        lastPositionMs = lastPositionMs,
        videoRestarted = videoRestarted,
        tracksRead = true,
        hasVideoTrack = true,
        videoSelected = true,
        videoDecoderOpened = true,
        bytesSinceLastCheck = bytesSinceLastCheck,
        playerLoading = playerLoading,
        bytesSinceStart = bytesSinceStart,
    )

    @Test
    fun aWholeFilmCountedAsBufferedFromAFewMegabytesIsASourceFault() {
        // Every read of the first cluster was refused; the load ended at the end of the file with no samples.
        assertEquals(Step.Fire("no_data_buffered"), step())
    }

    @Test
    fun theFirstCheckStillRestartsTheVideoOnce() {
        assertEquals(Step.RestartVideo, step(elapsedMs = 20_000L, videoRestarted = false, lastPositionMs = 0L,
            positionMs = 11_787L))
    }

    @Test
    fun realDataOrAStillLoadingPlayerIsLeftAlone() {
        // Ten minutes ahead backed by real bytes keeps the old path.
        assertEquals(Step.Extend, step(bytesSinceStart = 900_000_000L, bufferedAheadMs = 700_000L,
            lastBufferedAheadMs = 600_000L))
        // The player is still loading.
        assertEquals(Step.Extend, step(playerLoading = true))
        // A normal buffer.
        assertEquals(Step.Extend, step(bufferedAheadMs = 50_000L, lastBufferedAheadMs = 40_000L))
        // Unknown byte count.
        assertEquals(Step.Extend, step(bytesSinceStart = null))
    }
}
