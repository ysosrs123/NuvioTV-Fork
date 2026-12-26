package com.nuvio.tv.ui.screens.player

import android.content.Intent
import android.media.audiofx.AudioEffect
import kotlinx.coroutines.flow.update

internal fun PlayerRuntimeController.releasePlayer() {
    releasePlayer(flushPlaybackState = true)
}

// A rebuild on the same stream passes keepTorrentStream: currentStreamUrl is then the torrent
// engine's local url, which stops serving once the torrent stream is stopped.
internal fun PlayerRuntimeController.releasePlayer(
    flushPlaybackState: Boolean,
    preserveRecovery: Boolean = false,
    keepTorrentStream: Boolean = false,
    trimBufferInBackground: Boolean = false,
    leavingApp: Boolean = false
) {
    val exitTiming = teardownTiming
    val timing = exitTiming ?: com.nuvio.tv.core.player.PlayerTeardownTiming(
        if (leavingApp) com.nuvio.tv.core.player.PlayerTeardownTiming.SITE_BACKGROUND
        else if (trimBufferInBackground) com.nuvio.tv.core.player.PlayerTeardownTiming.SITE_EXIT
        else com.nuvio.tv.core.player.PlayerTeardownTiming.SITE_SWITCH
    )
    if (!preserveRecovery) {
        playbackRecoveryJob?.cancel()
        playbackRecoveryJob = null
        playbackRecoveryGate.cancel(resetIdentity = flushPlaybackState)
    }
    if (flushPlaybackState) cancelStreamFallback()
    passthroughReturnCheckJob?.cancel()
    passthroughReturnCheckJob = null
    logScrobbleDiagnostic("release_player", "flushPlaybackState=$flushPlaybackState")

    keepSubtitleChoiceForRebuild()

    isReleasingPlayer = true
    PlaybackByteCounter.reset()
    PlaybackLanes.clear()
    com.nuvio.tv.core.recommendations.TvRecommendationManager.isPlaybackActive.value = false
    if (flushPlaybackState) {
        if (!keepTorrentStream) timing.measure("torrent") { stopTorrentStream() }
        flushPlaybackSnapshotForSwitchOrExit(timing, offMain = trimBufferInBackground)
    }
    timing.mark("flush")

    timing.measure("audiofx") { notifyAudioSessionUpdate(false, offMain = trimBufferInBackground) }
    timing.measure("route") {
        unregisterAudioDelayRouteCallback(offMain = trimBufferInBackground)
        unregisterMpvOutputGoneReceiver(offMain = trimBufferInBackground)
    }
    audioRouteChangeJob?.cancel()
    audioRouteChangeJob = null
    audioRouteChangeFromRoute = null
    hdmiOutputNoteJob?.cancel()
    hdmiOutputNoteJob = null
    timing.measure("recorder") { com.nuvio.tv.core.report.PlaybackRecorder.end(offMain = trimBufferInBackground) }

    timing.measure("mediasession") { releaseMediaSession() }
    timing.mark("session")
    progressJob?.cancel()
    mpvChaptersStreamUrl = null
    mpvTrackRefreshJob?.cancel()
    mpvTrackRefreshJob = null
    mpvTrackRefreshInProgress = false
    mpvAddonSubtitleSelectionJob?.cancel()
    mpvAddonSubtitleSelectionJob = null
    hideControlsJob?.cancel()
    watchProgressSaveJob?.cancel()
    seekProgressSyncJob?.cancel()
    seekSourceLogJob?.cancel()
    seekSourceLogJob = null
    frameRateProbeJob?.cancel()
    timing.measure("afr") { cancelAfrPreflight() }
    hideStreamSourceIndicatorJob?.cancel()
    hideStreamSourceIndicatorJob = null
    timing.measure("ui") {
        _uiState.update {
            it.copy(showStreamSourceIndicator = false, isExoBufferingWithPlayIntent = false)
        }
    }
    hidePlayerEngineSwitchInfoJob?.cancel()
    hideSubtitleDelayOverlayJob?.cancel()
    subtitleAutoSyncLoadJob?.cancel()
    timing.measure("autosync") { invalidateAutomaticSubtitleSyncPlayback() } // AutoSync hook
    timing.measure("audiosync") { com.nuvio.tv.ui.screens.player.audiosync.AudioSyncFallback.release(this) }
    timing.measure("sidecar") { stopSidecarAddonSubtitle(clearView = true) }
    subtitleTimingRefreshJob?.cancel()
    subtitleTimingRefreshJob = null
    playbackPreparationJob?.cancel()
    playbackPreparationJob = null
    traktMappingJob?.cancel()
    traktMappingJob = null
    delayMpvResumeSeekUntilVideoTrack = false
    mpvMediaLoadPrepared = false
    nextEpisodeAutoPlayJob?.cancel()
    nextEpisodeAutoPlayJob = null
    timing.measure("nextpreload") { cancelNextEpisodePreload() }
    debridResolveJob?.cancel()
    debridResolveJob = null
    stillWatchingPromptJob?.cancel()
    stillWatchingPromptJob = null
    errorRetryJob?.cancel()
    errorRetryJob = null
    stableProgressResetJob?.cancel()
    stableProgressResetJob = null
    mpvStableProgressResetJob?.cancel()
    mpvStableProgressResetJob = null
    timing.measure("mpv") { releaseMpvPlayer() }
    timing.mark("jobs")
    // Ordering: notifyAudioSessionUpdate(false) above
    // reads _exoPlayer.audioSessionId and MUST run before _exoPlayer is nulled
    // below, or the audio-effect close broadcast silently no-ops and the
    // session leaks. Keep that call ahead of this block in any refactor.
    // Leaving the player: the playback thread would free the whole buffer while release() waits for it on Main,
    // so that is done on a background thread once the player is gone.
    val deferredTrim = if (trimBufferInBackground) {
        currentVideoCodecClose?.leaving = true
        (_loadControl as? com.nuvio.tv.core.player.BufferBudgetControl)?.stopTrim?.also { it.holdForRelease() }
    } else {
        null
    }
    _exoPlayer?.let { player ->
        // No pause()/clearMediaItems(): they are redundant pre-release round
        // trips (see disposeExoPlayerBeforeRebuild). release() itself must stay
        // on Main (the engine enforces application-thread access), so the
        // Main-thread block is instead capped by
        // PLAYER_RELEASE_TIMEOUT_MS and measured here.
        timing.hadEngine = true
        if (trimBufferInBackground) {
            com.nuvio.tv.data.repository.ArcBreadcrumbs.note(timing.line(finished = false))
        }
        com.nuvio.tv.core.player.PlayerTeardownOrder.run(
            com.nuvio.tv.core.player.PlayerTeardownOrder.beforeRelease(leavingScreen = trimBufferInBackground),
            timing
        ) { step ->
            when (step) {
                com.nuvio.tv.core.player.TeardownStep.PAUSE -> { player.playWhenReady = false }
                com.nuvio.tv.core.player.TeardownStep.STOP -> { player.stop() }
                com.nuvio.tv.core.player.TeardownStep.DETACH_SURFACE -> { player.clearVideoSurface() }
            }
        }
        runCatching { player.releaseAssHandlerCompat() }
        val releaseStartMs = android.os.SystemClock.elapsedRealtime()
        runCatching { player.release() }
        val releaseMs = android.os.SystemClock.elapsedRealtime() - releaseStartMs
        android.util.Log.i(
            PlayerRuntimeController.TAG,
            "PLAYER_RELEASE: site=teardown exoReleaseMs=$releaseMs"
        )
        com.nuvio.tv.core.player.PlayerStrays.noteRelease(
            releaseMs, PLAYER_RELEASE_TIMEOUT_MS, android.os.SystemClock.elapsedRealtime()
        )
        com.nuvio.tv.core.player.AllocationRecorder.stop()
    }
    // Leaving the app: the app in front needs the memory, so it is freed as it comes back.
    if (leavingApp) deferredTrim?.trimUntilEmpty() else deferredTrim?.trimInBackground()
    timing.mark("release")
    _exoPlayer = null
    audioReselectPendingFor = null
    currentVideoCodecClose = null
    nativeVideoSelection.clear()
    attachBufferMemoryKeeper(null)
    PlayerMemoryRules.onPlayerGone()
    com.nuvio.tv.core.player.PlaybackMemoryFacts.clear()
    activeAssVideoEffect = null
    _loadControl = null
    currentBitrateAwareLoadControl = null
    ffmpegAudioRenderer = null
    // No player, no bypass.
    isAudioOutputBypassing = false
    updateAudioControlAvailability()
    playbackSpeedAwareAudioSink = null
    audioSinkStreamUrl = null
    currentExoPlayerListener = null
    currentExoAnalyticsListener = null
    resetPlaybackTimeline()
    isReleasingPlayer = false
    timing.mark("tail")
    if (exitTiming == null) noteTeardownTiming(timing)
}

/**
 * Keeps the subtitle choice across a rebuild. An explicit pick clears [PlayerRuntimeController.persistedTrackPreference]
 * and lives only in the UI state, and "off" shows no track there, so both are put back for applyPersistedTrackPreference.
 */
internal fun PlayerRuntimeController.keepSubtitleChoiceForRebuild() {
    if (persistedTrackPreference?.subtitle != null) return
    val basePreference = persistedTrackPreference ?: PlayerRuntimeController.TrackPreference()
    val currentSubIdx = _uiState.value.selectedSubtitleTrackIndex
    val currentAddon = _uiState.value.selectedAddonSubtitle
    val currentTracks = _uiState.value.subtitleTracks
    val currentSubTrack = currentTracks.getOrNull(currentSubIdx)
    if (currentSubTrack != null) {
        persistedTrackPreference = basePreference.copy(
            subtitle = PlayerRuntimeController.RememberedSubtitleSelection.Internal(
                track = PlayerRuntimeController.RememberedTrackSelection(
                    language = currentSubTrack.language,
                    name = currentSubTrack.name,
                    indexHint = currentSubIdx,
                    isForcedHint = currentSubTrack.isForced
                )
            )
        )
    } else if (currentAddon != null) {
        persistedTrackPreference = basePreference.copy(
            subtitle = PlayerRuntimeController.RememberedSubtitleSelection.Addon(
                id = currentAddon.id,
                url = currentAddon.url,
                language = currentAddon.lang,
                addonName = currentAddon.addonName
            )
        )
    } else if (rememberedTrackPreference?.subtitle == PlayerRuntimeController.RememberedSubtitleSelection.Disabled) {
        persistedTrackPreference = basePreference.copy(
            subtitle = PlayerRuntimeController.RememberedSubtitleSelection.Disabled
        )
    }
}

internal fun PlayerRuntimeController.noteTeardownTiming(timing: com.nuvio.tv.core.player.PlayerTeardownTiming) {
    if (!timing.worthKeeping()) return
    val line = timing.line(finished = true)
    android.util.Log.i(PlayerRuntimeController.TAG, line)
    com.nuvio.tv.data.repository.ArcBreadcrumbs.note(line)
}

internal fun PlayerRuntimeController.notifyAudioSessionUpdate(active: Boolean, offMain: Boolean = false) {
    _exoPlayer?.let { player ->
        try {
            val intent = Intent(
                if (active) AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION
                else AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION
            )
            intent.putExtra(AudioEffect.EXTRA_AUDIO_SESSION, player.audioSessionId)
            intent.putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
            if (active) {
                intent.putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MOVIE)
            }
            if (offMain) {
                com.nuvio.tv.core.player.ExitSideWork.post("audio effect close") { context.sendBroadcast(intent) }
            } else {
                context.sendBroadcast(intent)
            }
            effectControlSessionId = if (active) player.audioSessionId else null
        } catch (e: SecurityException) {
            e.printStackTrace()
        }
    }
}
