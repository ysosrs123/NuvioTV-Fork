package com.nuvio.tv.ui.screens.player

import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.video.VideoFrameMetadataListener
import com.nuvio.tv.core.player.BufferBudgetControl
import com.nuvio.tv.core.player.amlfel.AmlFelPresentationStats
import com.nuvio.tv.core.report.PlaybackRecorder
import com.nuvio.tv.core.player.thumbnail.SeekThumbnails
import com.nuvio.tv.core.report.RECORDER_UNKNOWN
import com.nuvio.tv.core.report.RecorderEvent
import com.nuvio.tv.core.report.ReportBusy
import com.nuvio.tv.core.report.SampleExtras
import kotlin.math.roundToInt

@OptIn(UnstableApi::class)
private val recordedFrameListener = VideoFrameMetadataListener { presentationUs, releaseTimeNs, _, _ -> PlaybackRecorder.onFrame(releaseTimeNs, presentationUs) }

@OptIn(UnstableApi::class)
internal fun PlayerRuntimeController.recordExoSample(player: ExoPlayer, positionMs: Long) {
    PlaybackRecorder.noteTick(player.isPlaying)
    PlaybackRecorder.notePosition(positionMs)
    if (player.playWhenReady) PlayerStallWatch.exoActive(player, hasRenderedFirstFrame)
    // Thumbnails read the frame cadence while the film plays, whether or not the recorder is on.
    if (player.getAssHandlerCompat() == null) attachFrameListener(player)
    if (!PlaybackRecorder.isSampleDue(currentPlayerSettingsForReport.reportRecorderEnabled)) return
    PlaybackRecorder.checkRecordingLimits()
    if (!player.playWhenReady) {
        reportRecordingEnded(PlaybackRecorder.takeAutoStop())
        return
    }
    val tunnelled = player.isTunnelingEnabled
    if (PlaybackRecorder.recordingNow) noteScreenTick()
    PlaybackRecorder.noteFilmFps(player.videoFormat?.frameRate ?: 0f)
    // The native FEL renderer hands frames straight to the video layer: its counters stay at zero, which is not a
    // measurement. Its own picture clock readings stand in for them.
    val nativeFel = !tunnelled && nativeVideoSelection.isSelected
    val counters = if (tunnelled || nativeFel) null else player.videoDecoderCounters?.also { it.ensureUpdated() }
    val dropped = counters?.droppedBufferCount ?: RECORDER_UNKNOWN
    val sink = playbackSpeedAwareAudioSink
    val jitter = sink?.audioClockJitter()
    val clock = sink?.iecClockReading()
    val trackUnderruns = sink?.iecUnderruns()
    PlayerAudioUnderrunCounter.noteOutputTrack(trackUnderruns)
    PlayerAudioUnderrunCounter.noteDirectTrack(sink?.directTrackUnderruns())
    val outputUnderruns = trackUnderruns?.takeIf { it >= 0 }
    PlaybackRecorder.sample(
        engine = PlaybackRecorder.ENGINE_EXO,
        readyAheadMs = player.bufferedPosition - positionMs,
        loaderActive = if (player.isLoading) 1 else 0,
        droppedFrames = dropped,
        audioUnderruns = outputUnderruns ?: playbackAnalyticsDiagnostics.audioUnderrunTotal(),
        bufferCapBytes = (_loadControl as? BufferBudgetControl)?.allocatorTargetBytes()?.toLong() ?: -1L,
        tunnelled = tunnelled,
        playing = player.isPlaying,
        extras = SampleExtras(
            skippedFrames = counters?.skippedOutputBufferCount ?: RECORDER_UNKNOWN,
            frameLeadUs = counters?.let {
                PlaybackRecorder.frameLeadUs(it.totalVideoFrameProcessingOffsetUs, it.videoFrameProcessingOffsetCount)
            } ?: RECORDER_UNKNOWN,
            audioJitterAvgMs = jitter?.meanAbsMs?.toInt() ?: RECORDER_UNKNOWN,
            audioJitterMaxMs = jitter?.maxAbsMs?.toInt() ?: RECORDER_UNKNOWN,
            fillerCount = sink?.iecFillerWhilePlaying()?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt() ?: RECORDER_UNKNOWN,
            audioPositionMs = sink?.lastAudioPositionMs()?.coerceIn(0L, Int.MAX_VALUE.toLong())?.toInt() ?: RECORDER_UNKNOWN,
            speedPercent = (player.playbackParameters.speed * 100f).roundToInt(),
            connections = PlaybackLanes.current()?.connections ?: RECORDER_UNKNOWN,
            audioQueueMs = sink?.takeIecQueueLowMs() ?: RECORDER_UNKNOWN,
            busyFlags = ReportBusy.flags(SeekThumbnails.memoryFloorBytes() > 0L),
            audioHeadMs = clock?.headMs ?: RECORDER_UNKNOWN,
            audioLatencyMs = clock?.latencyMs ?: RECORDER_UNKNOWN,
            audioClockSource = clock?.source ?: RECORDER_UNKNOWN,
            audioWriteStalls = clock?.writeStalls ?: RECORDER_UNKNOWN,
            videoPath = when {
                tunnelled -> PlaybackRecorder.VIDEO_PATH_TUNNEL
                nativeFel -> PlaybackRecorder.VIDEO_PATH_NATIVE_FEL
                else -> PlaybackRecorder.VIDEO_PATH_DECODER
            },
            pictureHolds = if (nativeFel) AmlFelPresentationStats.holds else RECORDER_UNKNOWN,
            clockCorrections = if (nativeFel) AmlFelPresentationStats.clockCorrections else RECORDER_UNKNOWN,
            pictureOffsetMs = if (nativeFel) felPictureOffsetMs() else writtenOffset(PlaybackRecorder.syncGapMs())
        ),
        framesTimed = counters != null
    )
    reportRecordingEnded(PlaybackRecorder.takeAutoStop())
}

/** One tick a second is enough to see where frames land and whether the screen keeps an even beat. */
private fun PlayerRuntimeController.noteScreenTick() {
    val refreshHz = runCatching {
        context.getSystemService(android.hardware.display.DisplayManager::class.java)
            ?.getDisplay(android.view.Display.DEFAULT_DISPLAY)?.refreshRate
    }.getOrNull() ?: return
    android.view.Choreographer.getInstance().postFrameCallback { timeNs -> PlaybackRecorder.onScreenTick(timeNs, refreshHz) }
}

private fun felPictureOffsetMs(): Int =
    writtenOffset(AmlFelPresentationStats.pictureOffsetMs.takeUnless { it == AmlFelPresentationStats.NO_OFFSET })

/** The recorder keeps -1 for "not measured", so a real -1 ms is written as 0. */
private fun writtenOffset(offsetMs: Int?): Int = when (offsetMs) {
    null -> RECORDER_UNKNOWN
    RECORDER_UNKNOWN -> 0
    else -> offsetMs
}

@OptIn(UnstableApi::class)
private fun PlayerRuntimeController.attachFrameListener(player: ExoPlayer) {
    if (frameListenerPlayer === player) return
    PlaybackRecorder.playerAttached()
    PlaybackRecorder.routeSource = { currentAudioPathDescription }
    runCatching { player.setVideoFrameMetadataListener(recordedFrameListener) }
    frameListenerPlayer = player
}

internal fun PlayerRuntimeController.recordMpvSample(
    positionMs: Long,
    cacheAheadMs: Long,
    playing: Boolean,
    stalled: Boolean,
    frameDrops: () -> MpvFrameDrops? = { null },
    frameTiming: () -> MpvFrameTiming? = { null }
) {
    PlaybackRecorder.noteTick(playing && !stalled)
    PlaybackRecorder.notePosition(positionMs)
    PlaybackRecorder.noteMpvState(playing, stalled)
    if (playing || stalled) {
        PlayerStallWatch.mpvActive(MpvWorker.shared, 31 * System.identityHashCode(this) + currentStreamUrl.hashCode(), hasRenderedFirstFrame)
    }
    if (currentStreamUrl in mpvSoftwareDecodeStreamUrls) {
        mpvDropMeter.note(currentStreamUrl, SystemClock.elapsedRealtime(), playing && !stalled && hasRenderedFirstFrame, frameDrops())
    }
    if (!PlaybackRecorder.isSampleDue(currentPlayerSettingsForReport.reportRecorderEnabled)) return
    PlaybackRecorder.checkRecordingLimits()
    if (!playing && !stalled) {
        reportRecordingEnded(PlaybackRecorder.takeAutoStop())
        return
    }
    val mpvFrameDrops = frameDrops()
    PlaybackRecorder.sample(
        engine = PlaybackRecorder.ENGINE_MPV,
        readyAheadMs = cacheAheadMs,
        loaderActive = RECORDER_UNKNOWN,
        droppedFrames = mpvFrameDrops?.outputDropped ?: RECORDER_UNKNOWN,
        audioUnderruns = RECORDER_UNKNOWN,
        bufferCapBytes = -1L,
        tunnelled = false,
        playing = playing && !stalled,
        extras = SampleExtras(
            skippedFrames = mpvFrameDrops?.decoderDropped ?: RECORDER_UNKNOWN,
            videoPath = PlaybackRecorder.VIDEO_PATH_MPV
        ),
        framesTimed = false
    )
    mpvFrameTimingLog.lineDue(currentStreamUrl, SystemClock.elapsedRealtime(), playing && !stalled, frameTiming())
        ?.let { PlaybackRecorder.event(RecorderEvent.MPV_TIMING, it) }
    reportRecordingEnded(PlaybackRecorder.takeAutoStop())
}

/** Frames MPV threw away: [outputDropped] at the screen (late), [decoderDropped] before decoding to catch up. */
internal data class MpvFrameDrops(val outputDropped: Int?, val decoderDropped: Int?)
