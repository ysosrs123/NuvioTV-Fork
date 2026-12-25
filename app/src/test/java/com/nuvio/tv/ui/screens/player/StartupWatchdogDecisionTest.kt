package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.ui.screens.player.StartupWatchdogDecision.Step
import org.junit.Assert.assertEquals
import org.junit.Test

class StartupWatchdogDecisionTest {
    private fun step(
        elapsedMs: Long = 20_000L,
        ceilingMs: Long = 60_000L,
        slowStart: Boolean = false,
        bufferedAheadMs: Long = 0L,
        lastBufferedAheadMs: Long = 0L,
        ready: Boolean = false,
        playing: Boolean = false,
        positionMs: Long = 0L,
        lastPositionMs: Long = 0L,
        videoRestarted: Boolean = false,
        tracksRead: Boolean = true,
        hasVideoTrack: Boolean = true,
        videoSelected: Boolean = true,
        playbackThreadAnswers: Boolean = true,
        videoDecoderOpened: Boolean = false,
        openRequestAgeMs: Long? = null,
        loadErrorSeen: Boolean = false,
        readWaitGiven: Boolean = false,
        bytesSinceLastCheck: Long = 0L,
        firstDataSinceLastCheck: Boolean = false,
        decoderOpenedSinceLastCheck: Boolean = false,
        torrentProgressRose: Boolean = false,
        releaseTimedOutBefore: Boolean = false,
        playerLoading: Boolean = true,
    ) = StartupWatchdogDecision.next(
        elapsedMs, 20_000L, ceilingMs, slowStart, bufferedAheadMs, lastBufferedAheadMs, ready, playing,
        positionMs, lastPositionMs, videoRestarted, tracksRead, hasVideoTrack, videoSelected, playbackThreadAnswers,
        videoDecoderOpened = videoDecoderOpened,
        openRequestAgeMs = openRequestAgeMs,
        loadErrorSeen = loadErrorSeen,
        readWaitGiven = readWaitGiven,
        bytesSinceLastCheck = bytesSinceLastCheck,
        firstDataSinceLastCheck = firstDataSinceLastCheck,
        decoderOpenedSinceLastCheck = decoderOpenedSinceLastCheck,
        torrentProgressRose = torrentProgressRose,
        releaseTimedOutBefore = releaseTimedOutBefore,
        playerLoading = playerLoading,
    )

    @Test
    fun aDecoderSilentForAWholeIntervalMovesOnWhileTheFilmStillLoads() {
        // RTD1325 box, 4K HEVC: decoder opened 13 s in, no picture, the film still loading at 40 s.
        assertEquals(Step.Extend, step(bufferedAheadMs = 18_000L, videoDecoderOpened = true,
            decoderOpenedSinceLastCheck = true, bytesSinceLastCheck = 22_000_000L))
        assertEquals(Step.Fire("video_never_decoded"), step(elapsedMs = 40_000L, bufferedAheadMs = 60_000L,
            lastBufferedAheadMs = 18_000L, videoDecoderOpened = true, bytesSinceLastCheck = 50_000_000L))
        // Little buffered and still loading: a slow link, keep waiting.
        assertEquals(Step.Extend, step(elapsedMs = 40_000L, bufferedAheadMs = 6_000L, lastBufferedAheadMs = 3_000L,
            videoDecoderOpened = true, bytesSinceLastCheck = 2_000_000L))
        // No decoder opened, a stuck player thread or a ready player: as before.
        assertEquals(Step.Extend, step(elapsedMs = 40_000L, bufferedAheadMs = 60_000L, lastBufferedAheadMs = 18_000L))
        assertEquals(Step.Extend, step(elapsedMs = 40_000L, bufferedAheadMs = 60_000L, lastBufferedAheadMs = 18_000L,
            videoDecoderOpened = true, playbackThreadAnswers = false))
        assertEquals(Step.Extend, step(elapsedMs = 40_000L, bufferedAheadMs = 60_000L, lastBufferedAheadMs = 18_000L,
            videoDecoderOpened = true, ready = true))
    }

    @Test
    fun aSmallBufferThatIsFullCountsAsFed() {
        // onn 4K, 61 GB remux: the 50 MB buffer was full at 5.3 s and the decoder gave nothing.
        assertEquals(Step.Fire("video_never_decoded"), step(elapsedMs = 40_000L, bufferedAheadMs = 5_300L,
            lastBufferedAheadMs = 5_300L, videoDecoderOpened = true, playerLoading = false))
        assertEquals(Step.Fire("decoder_unresponsive"), step(elapsedMs = 40_000L, bufferedAheadMs = 1_000L,
            lastBufferedAheadMs = 1_000L, videoDecoderOpened = true, playerLoading = false))
    }

    @Test
    fun aLinkThatOnlyJustStartedAnsweringGetsOneMoreInterval() {
        // The add-on took 16.5 s to hand over the link; the first 490 KB landed just before the 20 s check.
        assertEquals(Step.Extend, step(bytesSinceLastCheck = 490_000L, firstDataSinceLastCheck = true))
        // Later, the same trickle is not progress.
        assertEquals(Step.Fire("no_data_buffered"), step(elapsedMs = 40_000L, bytesSinceLastCheck = 490_000L))
        // Not past the ceiling, and not with a stuck playback thread.
        assertEquals(Step.Fire("no_data_buffered"),
            step(elapsedMs = 60_000L, bytesSinceLastCheck = 490_000L, firstDataSinceLastCheck = true))
        assertEquals(Step.Fire("decoder_unresponsive"),
            step(playbackThreadAnswers = false, bytesSinceLastCheck = 490_000L, firstDataSinceLastCheck = true))
    }

    @Test
    fun dataStillArrivingWithNothingBufferedYetGetsAnotherInterval() {
        // Second check at 40 s: nothing buffered yet, but 13 MB read and both decoders opened since the first check.
        assertEquals(Step.Extend, step(elapsedMs = 40_000L, bytesSinceLastCheck = 13_000_000L))
        assertEquals(Step.Extend, step(elapsedMs = 40_000L, decoderOpenedSinceLastCheck = true))
        // A torrent still loading pieces.
        assertEquals(Step.Extend, step(elapsedMs = 40_000L, torrentProgressRose = true))
        // A trickle under 1 MB is not progress, and the ceiling still holds.
        assertEquals(Step.Fire("no_data_buffered"), step(elapsedMs = 40_000L, bytesSinceLastCheck = 200_000L))
        assertEquals(Step.Fire("no_data_buffered"), step(elapsedMs = 60_000L, bytesSinceLastCheck = 13_000_000L))
        // A playback thread stuck in a codec call is not helped by bytes still arriving.
        assertEquals(Step.Fire("decoder_unresponsive"), step(elapsedMs = 20_000L, playbackThreadAnswers = false,
            bytesSinceLastCheck = 2L * 1024 * 1024))
        assertEquals(Step.Fire("decoder_unresponsive"), step(elapsedMs = 20_000L, playbackThreadAnswers = false,
            decoderOpenedSinceLastCheck = true, torrentProgressRose = true))
    }

    @Test
    fun aPictureNoDecoderTookIsReportedAtTheFirstCheckEvenWhileTheSoundLoads() {
        // 1 GB MTK box, 1080p AV1 back on ExoPlayer after MPV: Opus plays, 3.7 MB read since the last check.
        assertEquals(Step.Fire("video_track_unsupported"), step(bufferedAheadMs = 30_000L, lastBufferedAheadMs = 12_000L,
            ready = true, playing = true, positionMs = 14_000L, lastPositionMs = 1_500L, videoSelected = false,
            bytesSinceLastCheck = 3_720_000L))
        assertEquals(Step.Fire("video_track_unsupported"), step(slowStart = true, videoSelected = false))
        // Until the tracks are read, or with the picture selected, data still arriving gets its wait.
        assertEquals(Step.Extend, step(tracksRead = false, videoSelected = false, bytesSinceLastCheck = 3_720_000L))
        assertEquals(Step.Extend, step(bufferedAheadMs = 30_000L, lastBufferedAheadMs = 12_000L))
    }

    @Test
    fun aSilentPlaybackThreadAfterATimedOutReleaseIsAStuckDecoderAtTheFirstCheck() {
        assertEquals(Step.Fire(StartupWatchdogDecision.DECODER_STUCK),
            step(slowStart = true, playbackThreadAnswers = false, releaseTimedOutBefore = true))
        assertEquals(Step.WaitForData, step(slowStart = true, playbackThreadAnswers = false))
        assertEquals(Step.WaitForData, step(slowStart = true, playbackThreadAnswers = true, releaseTimedOutBefore = true))
        assertEquals(Step.Fire("video_never_decoded"), step(elapsedMs = 40_000L, bufferedAheadMs = 120_000L,
            lastBufferedAheadMs = 120_000L, videoDecoderOpened = true, releaseTimedOutBefore = true))
    }

    @Test
    fun aStuckDecoderIsNotBlamedOnTheServer() {
        assertEquals(false, watchdogChecksLoad(StartupWatchdogDecision.DECODER_STUCK, 0L))
    }

    @Test
    fun anOpenDecoderFedWellAheadWithNoPictureIsAFormatTheBoxCannotShow() {
        // AV1 labelled Dolby Vision: 120 s buffered, DV decoder open, never a frame.
        assertEquals(Step.Fire("video_never_decoded"), step(elapsedMs = 40_000L, bufferedAheadMs = 120_000L,
            lastBufferedAheadMs = 120_000L, videoDecoderOpened = true))
        // Decoder not open, or only a little buffered: still the decoder message.
        assertEquals(Step.Fire("decoder_unresponsive"), step(elapsedMs = 40_000L, bufferedAheadMs = 120_000L,
            lastBufferedAheadMs = 120_000L))
        assertEquals(Step.Fire("decoder_unresponsive"), step(elapsedMs = 40_000L, bufferedAheadMs = 4_000L,
            lastBufferedAheadMs = 4_000L, videoDecoderOpened = true))
        // Ready means the renderers are going; that stays with the existing paths.
        assertEquals(Step.Fire("decoder_unresponsive"), step(elapsedMs = 40_000L, bufferedAheadMs = 120_000L,
            lastBufferedAheadMs = 120_000L, videoDecoderOpened = true, ready = true))
    }

    @Test
    fun soundPlayingAfterTheVideoRestartWithAFedDecoderMovesOnToTheOtherPlayer() {
        // Shield, DV 8.6 on an HDR10 TV: the sound plays, 42 s buffered, decoder open, the restart did not help.
        assertEquals(Step.Fire("video_never_decoded"), step(elapsedMs = 40_000L, bufferedAheadMs = 42_000L,
            lastBufferedAheadMs = 42_000L, ready = true, playing = true, positionMs = 30_000L, lastPositionMs = 10_000L,
            videoRestarted = true, videoDecoderOpened = true))
        // Before the restart it restarts first.
        assertEquals(Step.RestartVideo, step(elapsedMs = 20_000L, bufferedAheadMs = 42_000L,
            lastBufferedAheadMs = 42_000L, ready = true, playing = true, positionMs = 10_000L, lastPositionMs = 0L,
            videoDecoderOpened = true))
        // Paused, little buffered, or no decoder open: still the decoder message.
        assertEquals(Step.Fire("decoder_unresponsive"), step(elapsedMs = 40_000L, bufferedAheadMs = 42_000L,
            lastBufferedAheadMs = 42_000L, ready = true, playing = true, positionMs = 10_000L, lastPositionMs = 10_000L,
            videoRestarted = true, videoDecoderOpened = true))
        assertEquals(Step.Fire("decoder_unresponsive"), step(elapsedMs = 40_000L, bufferedAheadMs = 4_000L,
            lastBufferedAheadMs = 4_000L, ready = true, playing = true, positionMs = 30_000L, lastPositionMs = 10_000L,
            videoRestarted = true, videoDecoderOpened = true))
        assertEquals(Step.Fire("decoder_unresponsive"), step(elapsedMs = 40_000L, bufferedAheadMs = 42_000L,
            lastBufferedAheadMs = 42_000L, ready = true, playing = true, positionMs = 30_000L, lastPositionMs = 10_000L,
            videoRestarted = true))
    }

    @Test
    fun aRequestStillInsideItsReadWaitGetsOneMoreInterval() {
        // Resume point answered 12 s ago, nothing buffered yet, no load error.
        assertEquals(Step.WaitForRead, step(openRequestAgeMs = 12_000L, videoDecoderOpened = true))
        // Only once.
        assertEquals(Step.Fire("no_data_buffered"), step(elapsedMs = 40_000L, openRequestAgeMs = 3_000L, readWaitGiven = true))
        // Not after a load error, not past the read wait, not with no request open, not past the ceiling.
        assertEquals(Step.Fire("no_data_buffered"), step(openRequestAgeMs = 12_000L, loadErrorSeen = true))
        assertEquals(Step.Fire("no_data_buffered"), step(openRequestAgeMs = 16_000L))
        assertEquals(Step.Fire("no_data_buffered"), step(openRequestAgeMs = null))
        assertEquals(Step.Fire("no_data_buffered"), step(elapsedMs = 60_000L, ceilingMs = 60_000L, openRequestAgeMs = 12_000L))
        // A stuck player thread is not a slow server.
        assertEquals(Step.Fire("decoder_unresponsive"), step(openRequestAgeMs = 12_000L, playbackThreadAnswers = false))
    }

    @Test
    fun aUsenetResumeStillFetchingWaitsInsteadOfBlamingTheDecoder() {
        // Headers read, resume point at 282 s still on its way from the NAS.
        assertEquals(Step.WaitForData, step(slowStart = true, ceilingMs = 80_000L, positionMs = 282_049L, lastPositionMs = 282_049L))
        // Past the ceiling it gives up, and says the stream did not deliver.
        assertEquals(Step.Fire("no_data_buffered"), step(elapsedMs = 80_000L, slowStart = true, ceilingMs = 80_000L))
    }

    @Test
    fun aCheckThatLandsLateStillGetsTheLastWait() {
        assertEquals(Step.WaitForData, step(elapsedMs = 60_050L, slowStart = true, ceilingMs = 80_000L))
        assertEquals(Step.Extend, step(elapsedMs = 40_050L, ceilingMs = 60_000L, bufferedAheadMs = 9_000L, lastBufferedAheadMs = 4_000L))
        assertEquals(Step.Fire("no_data_buffered"), step(elapsedMs = 80_100L, slowStart = true, ceilingMs = 80_000L))
        assertEquals(Step.Fire("no_data_buffered"), step(elapsedMs = 79_900L, slowStart = true, ceilingMs = 80_000L))
    }

    @Test
    fun nothingBufferedIsNeverCalledADecoderProblem() {
        assertEquals(Step.Fire("no_data_buffered"), step())
        assertEquals(Step.Fire("tracks_not_read"), step(tracksRead = false))
        assertEquals(Step.Fire("decoder_unresponsive"), step(bufferedAheadMs = 5_000L, lastBufferedAheadMs = 5_000L, ready = true))
    }

    @Test
    fun aStuckPlayerThreadIsADecoderProblemEvenWithNothingBuffered() {
        // Dolby Vision file at its resume point: data arrived, the decoder never opened, nothing counted as buffered.
        assertEquals(Step.Fire("decoder_unresponsive"), step(positionMs = 392_000L, lastPositionMs = 392_000L, playbackThreadAnswers = false))
        assertEquals(Step.Fire("tracks_not_read"), step(tracksRead = false, playbackThreadAnswers = false))
    }

    @Test
    fun soundWithoutPictureRestartsTheVideoOnceThenReports() {
        // Playing from 0 to 6.3 s with 34 s buffered and no picture.
        val first = step(elapsedMs = 40_000L, ceilingMs = 80_000L, slowStart = true, bufferedAheadMs = 33_954L,
            lastBufferedAheadMs = 12_240L, ready = true, playing = true, positionMs = 6_300L)
        assertEquals(Step.RestartVideo, first)
        val after = step(elapsedMs = 60_000L, ceilingMs = 80_000L, slowStart = true, bufferedAheadMs = 31_603L,
            lastBufferedAheadMs = 33_954L, ready = true, playing = true, positionMs = 26_356L, lastPositionMs = 6_300L,
            videoRestarted = true)
        assertEquals(Step.Fire("decoder_unresponsive"), after)
    }

    @Test
    fun growingBufferStillExtends() {
        assertEquals(Step.Extend, step(bufferedAheadMs = 12_240L, lastBufferedAheadMs = 0L))
        assertEquals(Step.Fire("no_data_buffered"), step(elapsedMs = 41_000L, bufferedAheadMs = 0L))
    }
}
