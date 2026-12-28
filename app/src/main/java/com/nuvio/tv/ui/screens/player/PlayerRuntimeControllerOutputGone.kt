package com.nuvio.tv.ui.screens.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import com.nuvio.tv.core.player.FrameRateUtils
import com.nuvio.tv.core.player.thumbnail.SeekThumbnails
import com.nuvio.tv.core.report.PlaybackRecorder
import com.nuvio.tv.core.report.RecorderEvent
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The sound output went away and the player is paused for it; [SoundOutputGoneRule] decides whether it goes on. */
internal fun PlayerRuntimeController.onSoundOutputGone(wasPlaying: Boolean) {
    val heldByArc = pauseIntent.heldForOutput || pauseIntent.heldForThumbnails || scrubHoldPaused
    if (!SoundOutputGoneRule.interrupts(wasPlaying, heldByArc)) {
        noteOutputGone("already paused, stays paused")
        return
    }
    val loss = soundOutputLoss()
    noteOutputGone("loss=$loss route=${currentAudioOutputRoute?.key}")
    if (loss == SoundOutputGoneRule.Loss.SOUND_OF_TV) return
    if (SoundOutputGoneRule.leavesThumbnailsHold(loss, pauseIntent.heldForThumbnails)) return
    if (SoundOutputGoneRule.awayAtOnce(loss, partyBridge?.hostsParty == true)) pausedFromOutside = true
    outputGoneJob?.cancel()
    if (loss == SoundOutputGoneRule.Loss.HEADPHONES) {
        // The thumbnails screen would start the film when it is done; now it waits for the viewer.
        if (pauseIntent.heldForThumbnails) SeekThumbnails.waitForViewerAfterPrepare()
        userPausedManually = true
    } else {
        pauseIntent.holdForOutput()
        awaitOutputReturn(SystemClock.elapsedRealtime())
    }
}

private fun PlayerRuntimeController.soundOutputLoss(): SoundOutputGoneRule.Loss =
    SoundOutputGoneRule.lossOf(currentAudioOutputRoute?.key, TvArcAudioOutput.isTvSet(context))

private fun PlayerRuntimeController.awaitOutputReturn(goneAtMs: Long) {
    outputGoneJob = scope.launch {
        while (pauseIntent.heldForOutput) {
            delay(SoundOutputGoneRule.POLL_MS)
            val hdmiBack = !audioServiceRead { AudioChainProbe.hdmiPlugSnapshot(context) }.unplugged
            if (!pauseIntent.heldForOutput || exitState.pending) return@launch
            val nowMs = SystemClock.elapsedRealtime()
            val sinceMs = nowMs - goneAtMs
            val step = SoundOutputGoneRule.step(
                sinceGoneMs = sinceMs,
                hdmiBack = hdmiBack,
                ownSwitchOver = SoundOutputGoneRule.ownSwitchOver(
                    nowMs, goneAtMs, FrameRateUtils.lastSwitchRequestedAtElapsed
                ),
                rebuilding = !readyToGoOn(),
                routeSettling = audioRouteChangeJob?.isActive == true
            )
            when (step) {
                SoundOutputGoneRule.Step.WAIT -> Unit
                SoundOutputGoneRule.Step.PLAY -> {
                    noteOutputGone("goes on afterMs=$sinceMs hdmiBack=$hdmiBack")
                    goOnAfterOutputReturn()
                }
                SoundOutputGoneRule.Step.STAY_PAUSED -> {
                    noteOutputGone("stays paused afterMs=$sinceMs hdmiBack=$hdmiBack")
                    pausedFromOutside = true
                    userPausedManually = true
                }
            }
        }
    }
}

/** A rebuild takes over the pause as it was when it began, so the film can only go on once it is done. */
private fun PlayerRuntimeController.readyToGoOn(): Boolean {
    if (isReleasingPlayer || playbackRecoveryJob?.isActive == true || errorRetryJob?.isActive == true) return false
    if (_uiState.value.error != null) return false
    if (isUsingMpvEngine()) return mpvView != null
    val player = _exoPlayer ?: return false
    return player.playbackState != Player.STATE_IDLE
}

private fun PlayerRuntimeController.goOnAfterOutputReturn() {
    userPausedManually = false
    cancelPauseOverlay()
    // A held seek starts the film itself when it ends.
    if (scrubHoldPaused) return
    if (isUsingMpvEngine()) {
        setPlaybackPaused(false)
        startProgressUpdates()
        startWatchProgressSaving()
        scheduleHideControls()
        emitScrobbleStart()
        return
    }
    // The frame rate gates start the film when they open.
    if (afrTrackSwitchInFlight || afrSettleHolding || hdrPictureHolding) return
    _exoPlayer?.play()
}

private fun PlayerRuntimeController.noteOutputGone(what: String) {
    Log.i(PlayerRuntimeController.TAG, "SOUND_OUTPUT_GONE: $what")
    queuePlaybackRawEventLine("sound_output_gone $what")
    PlaybackRecorder.event(RecorderEvent.SOUND_ROUTE, "output gone: $what")
}

/** ExoPlayer pauses by itself when the output goes away; Libmpv has to be told. */
internal fun PlayerRuntimeController.registerMpvOutputGoneReceiver() {
    if (mpvOutputGoneReceiver != null) return
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(receiverContext: Context?, intent: Intent?) {
            if (intent?.action != AudioManager.ACTION_AUDIO_BECOMING_NOISY) return
            if (isReleasingPlayer || !isUsingMpvEngine() || !hasActivePlayIntent()) return
            if (soundOutputLoss() == SoundOutputGoneRule.Loss.SOUND_OF_TV) return
            setPlaybackPaused(true)
            stopMpvProgressUpdatesForPause()
            stopWatchProgressSaving()
            emitPauseScrobbleForCurrentProgress()
            saveWatchProgress()
            onSoundOutputGone(wasPlaying = true)
            schedulePauseOverlay()
        }
    }
    runCatching {
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED
        )
        mpvOutputGoneReceiver = receiver
    }.onFailure { Log.w(PlayerRuntimeController.TAG, "Output-gone receiver not registered", it) }
}

internal fun PlayerRuntimeController.unregisterMpvOutputGoneReceiver(offMain: Boolean = false) {
    val receiver = mpvOutputGoneReceiver ?: return
    mpvOutputGoneReceiver = null
    val unregister = { runCatching { context.unregisterReceiver(receiver) }; Unit }
    if (offMain) com.nuvio.tv.core.player.ExitSideWork.post("output-gone receiver", unregister) else unregister()
}
