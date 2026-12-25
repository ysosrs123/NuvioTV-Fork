package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.torrent.TorrentInitialByteProgressMidpoint
import com.nuvio.tv.core.torrent.torrentInitialLoadingProgress
import com.nuvio.tv.ui.screens.player.StartupWatchdogDecision.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Torrent starts replayed from the loading figure the app showed at each watchdog check. */
class StartupWatchdogTorrentTimelineTest {
    private val mib = 1L shl 20

    private fun check(
        elapsedMs: Long = 20_000L,
        playerBytes: Long = 0L,
        torrentBytes: Long = 0L,
        torrentProgressRose: Boolean = false,
        playbackThreadAnswers: Boolean = true,
    ) = StartupWatchdogDecision.next(
        elapsedMs = elapsedMs,
        intervalMs = 20_000L,
        ceilingMs = 60_000L,
        slowStart = false,
        bufferedAheadMs = 0L,
        lastBufferedAheadMs = 0L,
        ready = false,
        playing = false,
        positionMs = 0L,
        lastPositionMs = 0L,
        videoRestarted = false,
        tracksRead = false,
        hasVideoTrack = false,
        videoSelected = false,
        playbackThreadAnswers = playbackThreadAnswers,
        openRequestAgeMs = elapsedMs - 300L,
        bytesSinceLastCheck = playerBytes,
        torrentProgressRose = torrentProgressRose,
        torrentBytesSinceLastCheck = torrentBytes,
    )

    /** The least the torrent can have loaded (downloaded or handed over, whichever is more) for this loading figure. */
    private fun leastLoaded(figure: Double): Long =
        (TorrentInitialByteProgressMidpoint * figure / (0.75 - figure)).toLong()

    /** The most it can have loaded for a small figure: everything handed over, nothing counted as downloaded. */
    private fun mostLoadedEarly(figure: Double): Long {
        val share = figure / 0.30
        return (TorrentInitialByteProgressMidpoint * share / (1.0 - share)).toLong() + 1
    }

    /** The least handed to the player for a figure past what downloading alone can reach. */
    private fun leastHandedOver(figure: Double): Long {
        val share = (figure - 0.45) / 0.30
        return if (share <= 0.0) 0L else (TorrentInitialByteProgressMidpoint * share / (1.0 - share)).toLong()
    }

    @Test
    fun theBoundsMatchTheLoadingFigure() {
        val loaded = leastLoaded(0.4034)
        assertEquals(0.4034f, torrentInitialLoadingProgress(0L, loaded, loaded), 0.001f)
        val early = mostLoadedEarly(0.0303)
        assertEquals(0.0303f, torrentInitialLoadingProgress(0L, 0L, early), 0.001f)
        val handed = leastHandedOver(0.6073)
        assertEquals(0.6073f, torrentInitialLoadingProgress(0L, Long.MAX_VALUE / 4, handed), 0.001f)
    }

    @Test
    fun aSmallFileWhoseHeaderIsStillBeingReadKeepsWaiting() {
        // 475 MiB episode, 26 seeds, up to 2.9 MB/s: the figure went 0.026 -> 0.607 by the first check, no tracks yet.
        val handed = leastHandedOver(0.6073) - 2 * 65_536L
        assertTrue(handed >= 5 * mib)
        assertEquals(Step.Extend, check(playerBytes = handed))
        assertEquals(Step.Extend, check(torrentBytes = leastLoaded(0.6073) - mostLoadedEarly(0.0255)))
        // Next episode of the same pack, 4 seeds: 0.0 -> 0.643.
        assertEquals(Step.Extend, check(playerBytes = leastHandedOver(0.6428) - 2 * 65_536L))
    }

    @Test
    fun aLargeFileWaitingForItsIndexKeepsWaitingWhileTheTorrentLoads() {
        // 9.8 GB film resumed at 11 min: the player had 19 KB plus part of the 466 KB index by the first check,
        // the figure went 0.030 -> 0.403.
        val playerBytes = 19_411L + 466_088L
        val torrentBytes = leastLoaded(0.4034) - mostLoadedEarly(0.0303)
        assertTrue(playerBytes < StartupWatchdogDecision.MIN_PROGRESS_BYTES)
        assertTrue(torrentBytes >= 5 * mib)
        assertEquals(Step.Fire("tracks_not_read"), check(playerBytes = playerBytes))
        assertEquals(Step.Extend, check(playerBytes = playerBytes, torrentBytes = torrentBytes))
        assertEquals(Step.Extend, check(elapsedMs = 40_000L, torrentBytes = torrentBytes))
    }

    @Test
    fun aTorrentThatLoadsNothingStillStopsAtTheFirstCheck() {
        // No seeds, no peers, nothing loaded.
        assertEquals(Step.Fire("tracks_not_read"), check())
        assertEquals(Step.Fire("tracks_not_read"), check(torrentBytes = 300_000L))
    }

    @Test
    fun anotherTorrentsDownloadDoesNotCountForThisOne() {
        fun streaming(downloaded: Long, verified: Long, delivered: Long, sole: Boolean) =
            com.nuvio.tv.core.torrent.TorrentState.Streaming(
                localUrl = "http://127.0.0.1/s", downloadSpeed = 0L, uploadSpeed = 0L, peers = 0, seeds = 0,
                bufferProgress = 0f, totalProgress = 0f, downloadedBytes = downloaded, verifiedBytes = verified,
                deliveredBytes = delivered, soleActiveTorrent = sole
            )
        assertEquals(40 * mib, streaming(40 * mib, 0L, 0L, sole = true).ownLoadedBytes)
        assertEquals(0L, streaming(40 * mib, 0L, 0L, sole = false).ownLoadedBytes)
        assertEquals(16 * mib, streaming(40 * mib, 16 * mib, 2 * mib, sole = false).ownLoadedBytes)
        assertEquals(3 * mib, streaming(40 * mib, 0L, 3 * mib, sole = false).ownLoadedBytes)
    }

    @Test
    fun aFullPlayerBufferWithNoPictureIsNotKeptWaitingByTheTorrent() {
        // 1.4 GB episode resumed at 24 min, 90 seeds at 4 MB/s: the player had 52 s buffered and stopped reading,
        // the decoder was open, no picture; the torrent kept loading other pieces.
        fun fullBuffer(torrentBytes: Long, torrentProgressRose: Boolean, playerBytes: Long = 0L) =
            StartupWatchdogDecision.next(
                elapsedMs = 40_000L,
                intervalMs = 20_000L,
                ceilingMs = 60_000L,
                slowStart = false,
                bufferedAheadMs = 51_940L,
                lastBufferedAheadMs = 51_940L,
                ready = false,
                playing = false,
                positionMs = 1_454_364L,
                lastPositionMs = 1_454_364L,
                videoRestarted = false,
                tracksRead = true,
                hasVideoTrack = true,
                videoSelected = true,
                videoDecoderOpened = true,
                bytesSinceLastCheck = playerBytes,
                torrentProgressRose = torrentProgressRose,
                torrentBytesSinceLastCheck = torrentBytes,
            )
        assertEquals(Step.Fire("video_never_decoded"), fullBuffer(torrentBytes = 80 * mib, torrentProgressRose = true))
        // Nor by the player still pulling data: 52 s is plenty for a decoder that was open the whole time.
        assertEquals(Step.Fire("video_never_decoded"), fullBuffer(torrentBytes = 80 * mib, torrentProgressRose = true, playerBytes = 8 * mib))
    }

    @Test
    fun aPlayerStillShortOfDataKeepsWaitingForTheTorrent() {
        val short = StartupWatchdogDecision.next(
            elapsedMs = 40_000L, intervalMs = 20_000L, ceilingMs = 60_000L, slowStart = false,
            bufferedAheadMs = 4_000L, lastBufferedAheadMs = 4_000L, ready = false, playing = false,
            positionMs = 0L, lastPositionMs = 0L, videoRestarted = false, tracksRead = true,
            hasVideoTrack = true, videoSelected = true, videoDecoderOpened = true,
            torrentBytesSinceLastCheck = 6 * mib,
        )
        assertEquals(Step.Extend, short)
    }

    private fun buffered(aheadMs: Long, cutoffMs: Long, loading: Boolean = true) = StartupWatchdogDecision.next(
        elapsedMs = 40_000L, intervalMs = 20_000L, ceilingMs = 60_000L, slowStart = false,
        bufferedAheadMs = aheadMs, lastBufferedAheadMs = aheadMs, ready = false, playing = false,
        positionMs = 0L, lastPositionMs = 0L, videoRestarted = false, tracksRead = true,
        hasVideoTrack = true, videoSelected = true, videoDecoderOpened = true,
        torrentBytesSinceLastCheck = 6 * mib, torrentProgressRose = true,
        torrentCutoffMs = cutoffMs, playerLoading = loading,
    )

    @Test
    fun aLongStartBufferStillWaitsForTheTorrentUpToThatBufferAndTwoSeconds() {
        assertEquals(10_000L, StartupWatchdogDecision.torrentFeedCutoffMs(null))
        assertEquals(10_000L, StartupWatchdogDecision.torrentFeedCutoffMs(3_000))
        assertEquals(32_000L, StartupWatchdogDecision.torrentFeedCutoffMs(30_000))
        val cutoff = StartupWatchdogDecision.torrentFeedCutoffMs(30_000)
        assertEquals(Step.Extend, buffered(aheadMs = 20_000L, cutoffMs = cutoff))
        assertEquals(Step.Fire("video_never_decoded"), buffered(aheadMs = 33_000L, cutoffMs = cutoff))
    }

    @Test
    fun aSmallBoxBufferThatStoppedUnderTheCutOffIsNotKeptWaitingByTheTorrent() {
        // 1 GB box: the byte cap stops the player at 7 s, the loader is idle, the torrent keeps loading.
        assertEquals(Step.Fire("video_never_decoded"), buffered(aheadMs = 7_000L, cutoffMs = 10_000L, loading = false))
        assertEquals(Step.Extend, buffered(aheadMs = 7_000L, cutoffMs = 10_000L, loading = true))
    }

    @Test
    fun aTorrentStillFeedingThePlayerAtTheSixtySecondCheckGetsOneMoreInterval() {
        // 8.8 GB 4K remux resumed at 13 min, 22 seeds: the index at the far end arrived at 64.5 s.
        val ceiling = StartupWatchdogDecision.ceilingMs(slowStart = false, torrent = true)
        assertEquals(80_000L, ceiling)
        assertEquals(60_000L, StartupWatchdogDecision.ceilingMs(slowStart = false, torrent = false))
        assertEquals(Step.Extend, StartupWatchdogDecision.next(
            elapsedMs = 60_000L, intervalMs = 20_000L, ceilingMs = ceiling, slowStart = false,
            bufferedAheadMs = 0L, lastBufferedAheadMs = 0L, ready = false, playing = false,
            positionMs = 0L, lastPositionMs = 0L, videoRestarted = false, tracksRead = false,
            hasVideoTrack = false, videoSelected = false, torrentProgressRose = true,
            torrentBytesSinceLastCheck = 2 * mib,
        ))
        assertEquals(Step.Fire("tracks_not_read"), StartupWatchdogDecision.next(
            elapsedMs = 80_000L, intervalMs = 20_000L, ceilingMs = ceiling, slowStart = false,
            bufferedAheadMs = 0L, lastBufferedAheadMs = 0L, ready = false, playing = false,
            positionMs = 0L, lastPositionMs = 0L, videoRestarted = false, tracksRead = false,
            hasVideoTrack = false, videoSelected = false, torrentProgressRose = true,
            torrentBytesSinceLastCheck = 2 * mib,
        ))
    }

    @Test
    fun theCeilingAndTheStuckThreadRuleStillHold() {
        assertEquals(Step.Fire("tracks_not_read"), check(elapsedMs = 60_000L, torrentBytes = 50 * mib,
            playerBytes = 50 * mib, torrentProgressRose = true))
        assertEquals(Step.Fire("tracks_not_read"), check(torrentBytes = 50 * mib, playbackThreadAnswers = false))
    }
}
