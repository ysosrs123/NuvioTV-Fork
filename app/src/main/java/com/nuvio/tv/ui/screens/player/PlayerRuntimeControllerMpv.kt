package com.nuvio.tv.ui.screens.player

import android.util.Log
import androidx.media3.exoplayer.SeekParameters
import com.nuvio.tv.core.player.BufferSizing
import com.nuvio.tv.core.util.TtffTrace
import com.nuvio.tv.data.local.InternalPlayerEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

private const val MPV_RESUME_SEEK_TOLERANCE_MS = 1500L
private const val MPV_RELEASE_WAIT_MS = 5_000L

internal fun PlayerRuntimeController.attachMpvView(view: NuvioMpvSurfaceView?) {
    if (mpvView === view) return
    // A view that leaves the screen is never shown again. Released here, or its libmpv instance with
    // the demuxer cache, decoders and threads outlives the player when the screen goes first.
    if (mpvView != null) releaseMpvPlayer()
    mpvView = view

    if (view == null) return
    startMpvOnAttachedView(view)
}

/** The ExoPlayer buffer's small-box sizing, for MPV's demuxer cache. */
private fun PlayerRuntimeController.mpvDemuxerCache(url: String): BufferSizing.MpvCache {
    val totalMem = NuvioExoPlayerPerformanceHelper.getDevicePhysicalRamBytes(context)
    if (!BufferSizing.mpvCacheFollowsBox(totalMem, bufferSizeAutomaticSetting)) return BufferSizing.MPV_CACHE_DEFAULT
    val bitrate = fileBitrateBeforeBuild(url)
    val fourKInAppMemory = BufferSizing.looksFourK(bitrate, currentFilename, streamName, currentStreamDescription) &&
        com.nuvio.tv.core.player.thumbnail.VideoPoolReader.read() == null
    var usenetKept: com.nuvio.tv.core.usenet.UsenetEngineMemory.Kept? = null
    val usenetMb = BufferSizing.engineGrowthMb(totalMem) {
        com.nuvio.tv.core.usenet.UsenetSidecar.engineMemoryFor(url).also { usenetKept = it }?.mb ?: 0
    }
    val cache = BufferSizing.mpvCacheFor(
        totalMem, bufferSizeAutomaticSetting, BufferSizing.readForSizing(context), bitrate, fourKInAppMemory, usenetMb
    )
    Log.i(
        PlayerRuntimeController.TAG,
        "MPV demuxer cache ${cache.describe()} fourK=$fourKInAppMemory" + usenetKept?.let { " ${it.describe()}" }.orEmpty()
    )
    return cache
}

private fun PlayerRuntimeController.startMpvOnAttachedView(view: NuvioMpvSurfaceView) {
    if (!isUsingMpvEngine()) return
    if (currentStreamUrl.isBlank()) return
    if (!mpvMediaLoadPrepared) return
    if (mpvInitializationInProgress) return

    performPendingMpvHardRestartIfNeeded(view)
    val waiting = waitForMpvRelease(
        view = view,
        allowEngineFailover = true,
        stillWanted = { mpvView === view && !view.isMpvLoaded }
    ) { startMpvOnAttachedView(view) }
    if (waiting) return

    runCatching {
        setLoadingStatus(
            phase = "mpv_starting",
            message = context.getString(com.nuvio.tv.R.string.player_loading_starting)
        )
        view.applyHi10pGnextSoftwareFallback(shouldUseMpvHi10pGnextSoftwareFallback())
        view.applyHardwareDecodeMode(mpvHardwareDecodeModeSetting)
        applyMpvDirectDecodeMode(view)
        registerMpvEventRelay(view)
        view.applyClearKeys(currentClearKeys)
        // Sized again on every attach: a film still loaded takes the size for what is free now.
        val cache = mpvDemuxerCache(currentStreamUrl)
        view.applyDemuxerCache(cache)
        val effectiveHeaders = PlayerPlaybackNetworking.resolvePlaybackHeadersForUrl(currentStreamUrl, currentHeaders)
        currentHeaders = effectiveHeaders
        mpvLastRequestedStartPositionMs = PlayerStartPosition.queuedForAttachedStart(
            pendingSeekMs = _uiState.value.pendingSeekPosition,
            savedResumeMs = pendingResumeProgress?.let { saved ->
                if (saved.duration > 0L) saved.resolveResumePosition(saved.duration) else saved.position
            }
        )
        resumeStartToCheck = mpvLastRequestedStartPositionMs
        mpvLastRequestedStartUrl = currentStreamUrl
        mpvLastRequestedStartPercent = null
        view.setMedia(currentStreamUrl, effectiveHeaders)
        com.nuvio.tv.core.player.PlaybackMemoryFacts.onMpvStarted(mpvHardwareDecodeModeSetting.name.lowercase(), cache)
        val playerInitLine =
            "PLAYER_INIT: engine=MPV host=${currentStreamUrl.safeMpvTraceHost()} " +
                "playbackSpeed=${_uiState.value.playbackSpeed} surface=attached"
        playbackAnalyticsDiagnostics.recordRawEventLine(playerInitLine)
        TtffTrace.mirror(playerInitLine)
        view.setPlaybackSpeed(_uiState.value.playbackSpeed)
        view.applyAudioAmplificationDb(_uiState.value.audioAmplificationDb, _uiState.value.nightMode)
        view.applyDialogueBoostDb(_uiState.value.centerMixLevelDb)
        view.applyAudioLanguagePreferences(mpvPreferredAudioLanguages)
        view.applySubtitleLanguagePreferences(
            preferred = _uiState.value.subtitleStyle.preferredLanguage,
            secondary = _uiState.value.subtitleStyle.secondaryPreferredLanguage,
            tertiary = _uiState.value.subtitleStyle.tertiaryPreferredLanguage,
            reselectForNewLoad = true
        )
        view.applySubtitleStyle(_uiState.value.effectiveSubtitleStyle)
        view.setSubtitleDelayMs(mpvSubtitleDelayMs(_uiState.value.subtitleDelayMs))
        applyMpvPassthroughCodecs(view)
        view.applyBluetoothAudioRoute(currentAudioOutputRoute?.isBluetooth == true)
        view.setAudioDelayMs(_uiState.value.audioDelayMs)
        view.applyAspectMode(_uiState.value.aspectMode)
        view.setPaused(isInBackground || userPausedManually)
        applyPendingMpvSeekIfNeeded(view)
        installMpvMediaSession()
        hasRenderedFirstFrame = false
        endDetectionArmed = false
        mpvEofSeenClear = false
        exoEndOverrunHandled = false
        exoSourceEndReached = false
        _uiState.update {
            it.copy(
                isBuffering = true,
                isPlaying = view.isPlayingNow(),
                showLoadingOverlay = it.loadingOverlayEnabled,
                error = null
            )
        }
        cancelPauseOverlay()
        mpvNoProgressCheck.arm(android.os.SystemClock.elapsedRealtime())
        startProgressUpdates()
        startWatchProgressSaving()
        updateMpvAvailableTracks()
        scheduleHideControls()
        emitScrobbleStart()
    }.onFailure {
        val technical = it.message?.trim()?.takeIf { message -> message.isNotEmpty() }
        val explanation = context.getString(com.nuvio.tv.R.string.player_error_mpv_surface_failed)
        val detailedError = if (technical == null || technical.equals(explanation, ignoreCase = true)) {
            explanation
        } else {
            "$explanation\n\n$technical"
        }
        if (
            maybeAutoSwitchInternalPlayerOnStartupError(
                detailedError = detailedError,
                allowEngineFailover = true
            )
        ) {
            return@onFailure
        }
        if (tryNextStream(detailedError)) return@onFailure
        cancelNextEpisodeAutoPlayOnFatalError()
        _uiState.update { state ->
            state.copy(
                error = detailedError,
                showLoadingOverlay = false,
                playbackEnded = false,
                postPlayMode = null
            )
        }
    }
}

internal fun PlayerRuntimeController.initializeMpvPlayer(
    url: String,
    headers: Map<String, String>,
    allowEngineFailover: Boolean = true
) {
    mpvMediaLoadPrepared = true
    prefetchAutoSyncIndex(url, headers) // AutoSync hook
    // Reads the Exo player's session, so it goes before the player is released.
    notifyAudioSessionUpdate(false)
    _exoPlayer?.let { player ->
        runCatching { player.releaseAssHandlerCompat() }
        player.release()
    }
    _exoPlayer = null
    lastMpvOutputChannels = -1
    nativeVideoSelection.clear()
    trackSelector = null
    releaseMediaSession()

    val view = mpvView
    if (view == null) {
        setLoadingStatus(
            phase = "mpv_waiting_surface",
            message = context.getString(com.nuvio.tv.R.string.player_loading_building),
            showOverlay = true
        )
        _uiState.update {
            it.copy(
                isBuffering = true,
                isPlaying = false,
                showLoadingOverlay = it.loadingOverlayEnabled,
                error = null
            )
        }
        return
    }
    startMpvPlayback(view, url, headers, allowEngineFailover)
}

private fun PlayerRuntimeController.startMpvPlayback(
    view: NuvioMpvSurfaceView,
    url: String,
    headers: Map<String, String>,
    allowEngineFailover: Boolean
) {
    performPendingMpvHardRestartIfNeeded(view)
    val generation = playbackRecoveryGate.generation
    val waiting = waitForMpvRelease(
        view = view,
        allowEngineFailover = allowEngineFailover,
        stillWanted = { mpvView === view && isUsingMpvEngine() && generation == playbackRecoveryGate.generation }
    ) { startMpvPlayback(view, url, headers, allowEngineFailover) }
    if (waiting) return

    runCatching {
        setLoadingStatus(
            phase = "mpv_starting",
            message = context.getString(com.nuvio.tv.R.string.player_loading_starting),
            showOverlay = true
        )
        view.applyHi10pGnextSoftwareFallback(shouldUseMpvHi10pGnextSoftwareFallback())
        view.applyHardwareDecodeMode(mpvHardwareDecodeModeSetting)
        applyMpvDirectDecodeMode(view)
        registerMpvEventRelay(view)
        val initialResumePosition = resolvePendingInitialResumePosition()
            .takeIf { it > 0L }
            ?: (_uiState.value.pendingSeekPosition?.coerceAtLeast(0L) ?: 0L)
        playbackAnalyticsDiagnostics.setStartupStartPosition(initialResumePosition)
        view.applyClearKeys(currentClearKeys)
        val cache = mpvDemuxerCache(url)
        view.applyDemuxerCache(cache)
        val effectiveHeaders = PlayerPlaybackNetworking.resolvePlaybackHeadersForUrl(url, headers)
        currentHeaders = effectiveHeaders
        val initialResumePercent = pendingResumeProgress
            ?.takeIf { initialResumePosition <= 0L && it.isPercentOnlyResume() }
            ?.progressPercent
        mpvLastRequestedStartPositionMs = initialResumePosition.coerceAtLeast(0L)
        resumeStartToCheck = mpvLastRequestedStartPositionMs
        mpvLastRequestedStartUrl = url
        mpvLastRequestedStartPercent = initialResumePercent
        val pacing = MpvAfrPacing.decideForStart(
            displayHz = mpvAfrDisplayHz,
            filmFps = _uiState.value.detectedFrameRate,
            property = MpvAfrPacing.systemProperty(),
            memory = mpvAfrMemory,
            streamUrl = currentStreamUrl,
            screenHz = currentHostActivity()?.window?.decorView?.display?.mode?.refreshRate ?: 0f
        )
        view.applyDisplayPacing(pacing)
        if (pacing != null) {
            com.nuvio.tv.core.report.PlaybackRecorder.event(
                com.nuvio.tv.core.report.RecorderEvent.MPV_TIMING,
                "paced to ${MpvAfrPacing.displayFpsOverride(pacing)} Hz film=${_uiState.value.detectedFrameRate}"
            )
        }
        view.setMedia(url, effectiveHeaders, initialResumePosition, initialResumePercent)
        com.nuvio.tv.core.player.PlaybackMemoryFacts.onMpvStarted(mpvHardwareDecodeModeSetting.name.lowercase(), cache)
        val playerInitLine =
            "PLAYER_INIT: engine=MPV host=${url.safeMpvTraceHost()} " +
                "playbackSpeed=${_uiState.value.playbackSpeed} resumePositionMs=$initialResumePosition"
        playbackAnalyticsDiagnostics.recordRawEventLine(playerInitLine)
        TtffTrace.mirror(playerInitLine)
        if (initialResumePosition > 0L) {
            clearPendingInitialResumePosition()
            _uiState.update { it.copy(pendingSeekPosition = null) }
            updatePlaybackTimeline(currentPosition = initialResumePosition)
        }
        view.setPlaybackSpeed(_uiState.value.playbackSpeed)
        view.applyAudioAmplificationDb(_uiState.value.audioAmplificationDb, _uiState.value.nightMode)
        view.applyDialogueBoostDb(_uiState.value.centerMixLevelDb)
        view.applyAudioLanguagePreferences(mpvPreferredAudioLanguages)
        view.applySubtitleLanguagePreferences(
            preferred = _uiState.value.subtitleStyle.preferredLanguage,
            secondary = _uiState.value.subtitleStyle.secondaryPreferredLanguage,
            tertiary = _uiState.value.subtitleStyle.tertiaryPreferredLanguage,
            reselectForNewLoad = true
        )
        view.applySubtitleStyle(_uiState.value.effectiveSubtitleStyle)
        view.setSubtitleDelayMs(mpvSubtitleDelayMs(_uiState.value.subtitleDelayMs))
        applyMpvPassthroughCodecs(view)
        view.applyBluetoothAudioRoute(currentAudioOutputRoute?.isBluetooth == true)
        view.setAudioDelayMs(_uiState.value.audioDelayMs)
        view.applyAspectMode(_uiState.value.aspectMode)
        view.setPaused(isInBackground || userPausedManually)
        applyPendingMpvSeekIfNeeded(view)
        installMpvMediaSession()

        hasRenderedFirstFrame = false
        endDetectionArmed = false
        mpvEofSeenClear = false
        exoEndOverrunHandled = false
        exoSourceEndReached = false
        _uiState.update {
            it.copy(
                isBuffering = true,
                isPlaying = view.isPlayingNow(),
                showLoadingOverlay = it.loadingOverlayEnabled,
                error = null,
                audioTracks = emptyList(),
                subtitleTracks = emptyList(),
                selectedAudioTrackIndex = -1,
                selectedSubtitleTrackIndex = -1,
                chapters = emptyList(),
                showChaptersPanel = false
            )
        }
        clearChapterSkipState()
        recomputeMergedSkipIntervals()
        cancelPauseOverlay()
        mpvNoProgressCheck.arm(android.os.SystemClock.elapsedRealtime())
        startProgressUpdates()
        startWatchProgressSaving()
        updateMpvAvailableTracks()
        scheduleHideControls()
        emitScrobbleStart()
    }.onFailure { error ->
        Log.e(PlayerRuntimeController.TAG, "libmpv initialize failed: ${error.message}", error)
        val technical = error.message?.trim()?.takeIf { it.isNotEmpty() }
        val explanation = context.getString(com.nuvio.tv.R.string.player_error_mpv_playback_failed)
        val detailedError = if (technical == null || technical.equals(explanation, ignoreCase = true)) {
            explanation
        } else {
            "$explanation\n\n$technical"
        }
        if (
            maybeAutoSwitchInternalPlayerOnStartupError(
                detailedError = detailedError,
                allowEngineFailover = allowEngineFailover
            )
        ) {
            return@onFailure
        }
        if (tryNextStream(detailedError)) return@onFailure
        cancelNextEpisodeAutoPlayOnFatalError()
        _uiState.update {
            it.copy(
                error = detailedError,
                showLoadingOverlay = false,
                isBuffering = false,
                playbackEnded = false,
                postPlayMode = null
            )
        }
    }
}

/** The position a failed MPV start asked for, when that start was for the stream now open. */
internal fun PlayerRuntimeController.mpvFailedStartPositionMs(): Long =
    PlayerStartPosition.afterFailedStart(
        currentMs = 0L,
        requestedStartMs = if (mpvLastRequestedStartUrl == currentStreamUrl) mpvLastRequestedStartPositionMs else 0L,
        firstFrameShown = hasRenderedFirstFrame
    )

internal fun PlayerRuntimeController.releaseMpvPlayer() {
    unregisterMpvEventRelay()
    runCatching { mpvView?.releasePlayer() }
}

/**
 * A view that needs a new libmpv instance while an earlier one is still being torn down starts once that
 * teardown has finished, so the main thread does not wait for it. True when [start] was deferred.
 */
private fun PlayerRuntimeController.waitForMpvRelease(
    view: NuvioMpvSurfaceView,
    allowEngineFailover: Boolean,
    stillWanted: () -> Boolean,
    start: () -> Unit
): Boolean {
    // MPV's hardware decoding asks for the same decoder a film that just closed may still be releasing.
    val codecs = com.nuvio.tv.core.player.VideoCodecReleaseGate.shared
    if (codecs.pendingCount() > 0) {
        scope.launch {
            withContext(kotlinx.coroutines.Dispatchers.IO) { codecs.awaitPending(who = "mpv") }
            if (!stillWanted()) return@launch
            if (!waitForMpvWorker(view, allowEngineFailover, stillWanted, start)) start()
        }
        return true
    }
    return waitForMpvWorker(view, allowEngineFailover, stillWanted, start)
}

private fun PlayerRuntimeController.waitForMpvWorker(
    view: NuvioMpvSurfaceView,
    allowEngineFailover: Boolean,
    stillWanted: () -> Boolean,
    start: () -> Unit
): Boolean {
    val worker = MpvWorker.shared
    if (view.isMpvLoaded || !worker.isBusy) return false
    if (worker.stillHung) {
        failMpvStartBehindHungRelease(allowEngineFailover, waitedMs = 0L)
        return true
    }
    scope.launch {
        val released = worker.awaitIdleSuspending(MPV_RELEASE_WAIT_MS)
        if (!stillWanted()) return@launch
        if (released) {
            start()
        } else {
            worker.noteHungRelease()
            failMpvStartBehindHungRelease(allowEngineFailover, waitedMs = MPV_RELEASE_WAIT_MS)
        }
    }
    return true
}

/** The last MPV player never finished closing, so a new one cannot start: ExoPlayer takes over, or the error shows. */
private fun PlayerRuntimeController.failMpvStartBehindHungRelease(allowEngineFailover: Boolean, waitedMs: Long) {
    val workerBusy = MpvWorker.shared.isBusy
    Log.w(
        PlayerRuntimeController.TAG,
        "MPV_RELEASE_HUNG: previous libmpv still closing waitedMs=$waitedMs workerBusy=$workerBusy" +
            if (waitedMs == 0L) " (an earlier start already gave up on it)" else ""
    )
    playbackAnalyticsDiagnostics.recordRawEventLine("MPV_RELEASE_HUNG: waitedMs=$waitedMs workerBusy=$workerBusy")
    val explanation = context.getString(com.nuvio.tv.R.string.player_error_mpv_playback_failed)
    if (maybeAutoSwitchInternalPlayerOnStartupError(
            detailedError = explanation,
            allowEngineFailover = allowEngineFailover,
            mpvStuck = true
        )
    ) return
    cancelNextEpisodeAutoPlayOnFatalError()
    _uiState.update {
        it.copy(
            error = explanation,
            showLoadingOverlay = false,
            isBuffering = false,
            playbackEnded = false,
            postPlayMode = null
        )
    }
}

private fun String.safeMpvTraceHost(): String {
    return runCatching {
        android.net.Uri.parse(this).host ?: substringBefore("://").takeIf { it.isNotBlank() } ?: "unknown"
    }.getOrDefault("unknown")
}

internal fun PlayerRuntimeController.pauseForLifecycle() {
    cancelStreamFallback(showError = true)
    if (streamFallbackSession != null && debridResolveJob?.isActive == true) {
        debridResolveJob?.cancel()
        debridResolveJob = null
        _uiState.update {
            it.copy(isLoadingSourceStreams = false, isLoadingEpisodeStreams = false, showLoadingOverlay = false)
        }
    }
    // Mark we're in background so onPlayerError can defer recovery to onResume.
    isInBackground = true

    // Release the session while backgrounded so Bluetooth controls cannot resume playback.
    releaseMediaSession()

    // Mark as user-paused so autoplay logic doesn't resume playback.
    userPausedManually = true
    shouldEnforceAutoplayOnFirstReady = false
    finishSeekSettle(seek = false, reason = "background")
    logScrobbleDiagnostic("lifecycle_pause", "userPaused=$userPausedManually")

    if (isUsingMpvEngine()) {
        mpvView?.setPaused(true)
        emitPauseScrobbleForCurrentProgress()
        // The process may be killed while backgrounded; Exo saves on its pause, MPV has to here.
        saveWatchProgress()
        stopWatchProgressSaving()
        stopProgressUpdates()
        _uiState.update { it.copy(isPlaying = false) }
        reportServerPlayback()
        return
    }
    _exoPlayer?.let { player ->
        player.playWhenReady = false
        player.pause()
    }
}

/**
 * Frees the hardware decoder once the app is no longer visible, so the next foreground app gets
 * it without a forced reclaim. Uses the same release and paused rebuild on resume as a decoder
 * that was reclaimed while in the background. Opt-in per device: on devices that never reclaim
 * the decoder it only turns a screensaver or a quick app switch into a full player rebuild.
 */
internal fun PlayerRuntimeController.releaseForBackground(atPause: Boolean = false) {
    if (isUsingMpvEngine() || pendingBackgroundCrashRecovery) return
    val player = _exoPlayer ?: return
    if (currentStreamUrl.isEmpty()) return
    val heldBytes = (_loadControl?.allocator as? androidx.media3.exoplayer.upstream.DefaultAllocator)
        ?.memoryFootprint?.toLong() ?: 0L
    // At the pause only a large buffer goes: the app being started in front needs that memory before Arc stops.
    if (!releasesOnLeavingApp(releaseDecoderOnBackground && !atPause, heldBytes)) return
    Log.i(PlayerRuntimeController.TAG, "BUFFER_MEMORY: player released on leaving the app heldMb=${heldBytes / (1024 * 1024)} " +
        "setting=$releaseDecoderOnBackground at=${if (atPause) "pause" else "stop"}")
    backgroundCrashSavedPositionMs = if (_uiState.value.isLive) 0L else player.currentPosition.coerceAtLeast(0L)
    // Pausing while buffering fires no isPlaying change, so neither the pause save nor the pause
    // scrobble ran; do both while the player still reports a position.
    saveWatchProgress()
    emitPauseScrobbleForCurrentProgress()
    emitBackgroundStopScrobble()
    pendingBackgroundCrashRecovery = true
    errorRetryJob?.cancel()
    // The same off-screen-thread close as leaving the player (Home, the box going to sleep), and the buffer
    // is freed once the player has let go of it instead of while it is still playing into it.
    releasePlayer(flushPlaybackState = false, trimBufferInBackground = true, leavingApp = true)
}

/**
 * A player holding a large buffer is released when the app leaves the foreground even with the setting off:
 * Android closes a background app that holds about a gigabyte. It comes back paused at the same position.
 */
internal fun releasesOnLeavingApp(settingOn: Boolean, heldBytes: Long): Boolean =
    settingOn || heldBytes >= BACKGROUND_RELEASE_HELD_BYTES

internal const val BACKGROUND_RELEASE_HELD_BYTES = 500L * 1024 * 1024

/** True when a player ON_STOP means the app left the foreground, not an in-app navigation or exit. */
internal fun isAppBackgroundStop(
    isFinishing: Boolean,
    isChangingConfigurations: Boolean,
    hostState: androidx.lifecycle.Lifecycle.State
): Boolean = !isFinishing &&
    !isChangingConfigurations &&
    !hostState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)

/** True when a player ON_PAUSE comes from the activity itself pausing (another app in front), not an in-app move. */
internal fun isAppBackgroundPause(
    isFinishing: Boolean,
    isChangingConfigurations: Boolean,
    hostState: androidx.lifecycle.Lifecycle.State
): Boolean = !isFinishing &&
    !isChangingConfigurations &&
    !hostState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)

internal fun PlayerRuntimeController.resumeForLifecycle() {
    isInBackground = false

    // If the codec crashed while in background, the player was released to free
    // resources. Rebuild it now with the saved position so the user comes back
    // to a clean, paused player ready to play.
    if (pendingBackgroundCrashRecovery) {
        pendingBackgroundCrashRecovery = false
        val savedPosition = backgroundCrashSavedPositionMs
        backgroundCrashSavedPositionMs = 0L
        if (savedPosition > 0L) {
            _uiState.update { it.copy(pendingSeekPosition = savedPosition) }
        }
        if (currentStreamUrl.isNotEmpty()) {
            reinitializeCurrentStream(startPaused = true)
        }
        return
    }

    if (isUsingMpvEngine()) {
        installMpvMediaSession()
        if (MpvStartupWatchdogPolicy.restartTickOnResume(
                hasRenderedFirstFrame = hasRenderedFirstFrame,
                hasStream = currentStreamUrl.isNotBlank(),
                mpvLoaded = mpvView?.isMpvLoaded == true
            )
        ) {
            if (MpvStartupWatchdogPolicy.unpauseOnResume(hasRenderedFirstFrame, partyBridge?.inParty == true)) {
                userPausedManually = false
                setPlaybackPaused(false)
            }
            Log.i(PlayerRuntimeController.TAG, "MPV_START_RESUME: restarting start check paused=$userPausedManually")
            mpvNoProgressCheck.arm(android.os.SystemClock.elapsedRealtime())
            startProgressUpdates()
            startWatchProgressSaving()
        }
        return
    }

    val player = _exoPlayer
    if (player != null) {
        // Re-create the MediaSession so media controls work in the foreground.
        if (currentMediaSession == null) runCatching { installExoMediaSession(player) }
            .onFailure { it.printStackTrace() }
        schedulePassthroughReturnCheck("resume")
    }
}

/** Makes the next progress tick re-read the mpv track list. Safe to call from any thread. */
internal fun PlayerRuntimeController.markMpvTracksStale() {
    mpvTrackRefreshGate.markStale()
}

/** Makes the next progress tick re-read mpv chapters. Safe to call from any thread. */
internal fun PlayerRuntimeController.markMpvChaptersStale() {
    mpvChapterRefreshGate.markStale()
}

/**
 * Progress-tick entry point. Reading the track list costs about a dozen synchronous mpv property
 * reads per track on the main thread, so the tick only re-reads it after mpv reports a
 * track-list change. The track decisions are checked on every tick, on the tracks already known:
 * some of them wait on things that are not track-list changes, such as the first frame or
 * add-on subtitles arriving one add-on at a time. The subtitle decision only runs again when
 * one of its inputs has changed.
 */
internal fun PlayerRuntimeController.updateMpvTracksOnTick() {
    updateMpvHdrVideoState()
    if (mpvTrackRefreshGate.isStale) {
        updateMpvAvailableTracks()
        return
    }
    if (!isUsingMpvEngine() || mpvTrackRefreshInProgress || mpvView == null) return
    followMpvAudioOutput()
    val state = _uiState.value
    markMpvTextTracksScannedIfReady(hasInternalSubtitleTracks = state.subtitleTracks.isNotEmpty())
    maybeRestorePendingAudioSelectionAfterSubtitleRefresh(state.audioTracks)
    applyPersistedTrackPreference(
        audioTracks = state.audioTracks,
        subtitleTracks = state.subtitleTracks
    )
    val inputs = AutoSubtitleEvalInputs(
        streamUrl = currentStreamUrl,
        targets = subtitleLanguageTargets(state.subtitleStyle),
        useForcedSubtitles = state.subtitleStyle.useForcedSubtitles,
        preferSdh = state.subtitleStyle.preferSdhSubtitles,
        preferAddonSubtitles = state.subtitleStyle.preferAddonSubtitles,
        preferredAudioLanguages = mpvPreferredAudioLanguages,
        selectedAudioTrack = selectedAudioTrackForSubtitleMatching(state),
        subtitleTracks = state.subtitleTracks,
        selectedSubtitleTrackIndex = state.selectedSubtitleTrackIndex,
        addonSubtitles = state.addonSubtitles,
        selectedAddonSubtitle = state.selectedAddonSubtitle,
        isLoadingAddonSubtitles = state.isLoadingAddonSubtitles,
        textTracksScanned = hasScannedTextTracksOnce,
        playerReady = mpvView != null,
        autoSubtitleSelected = autoSubtitleSelected,
        userSelectedSubtitle = isUserExplicitSubtitleSelection,
        serverBurnedInSubtitle = hasBurnedInServerSubtitle
    )
    if (autoSubtitleEvalGate.shouldEvaluate(inputs)) {
        tryAutoSelectPreferredSubtitleFromAvailableTracks()
    }
}

/**
 * mpv settles its output channels only once audio runs. Dialogue boost's state follows them, and surround played out
 * as stereo gets the limiter after the downmix.
 */
private fun PlayerRuntimeController.followMpvAudioOutput() {
    val view = mpvView ?: return
    val outputChannels = view.audioOutputChannelCount()
    val state = _uiState.value
    val trackChannels = state.audioTracks.getOrNull(state.selectedAudioTrackIndex)?.channelCount ?: 0
    if (mpvStereoDownmixNeedsLimiter(outputChannels, trackChannels)) view.limitStereoDownmix(true)
    if (outputChannels != lastMpvOutputChannels) {
        lastMpvOutputChannels = outputChannels
        updateAudioControlAvailability()
    }
}

/**
 * Reads mpv's chapters off the main thread after mpv reports a chapter-list change, the first frame
 * or the chapters switch turned on. Waits while mpv still reports the outgoing file, so a next
 * episode loaded in place never gets the previous episode's chapters.
 */
internal fun PlayerRuntimeController.updateMpvChaptersOnTick() {
    if (!isUsingMpvEngine() || mpvTrackRefreshInProgress) return
    if (!mpvChapterRefreshGate.isStale) return
    if (!chaptersEnabled && !skipIntroEnabled) return
    val view = mpvView ?: return
    val read = shouldReadMpvChapters(
        fromRequestedMedia = view.isPositionFromRequestedMedia(),
        chaptersStreamUrl = mpvChaptersStreamUrl,
        currentStreamUrl = currentStreamUrl,
        hasSkipDetectionChapters = skipDetectionChapters.isNotEmpty(),
        showChapters = chaptersEnabled,
        hasUiChapters = mpvChapters.isNotEmpty()
    )
    if (!read) {
        if (view.isPositionFromRequestedMedia()) {
            mpvChapterRefreshGate.onRefreshStarted()
            refreshMpvChapters(emptyList())
        }
        return
    }
    mpvChapterRefreshGate.onRefreshStarted()
    val streamUrlAtRefresh = currentStreamUrl
    val generation = view.coreGeneration
    scope.launch {
        val chapters = try {
            withContext(MpvWorker.shared.dispatcher) { view.readChapters(generation) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            Log.w(PlayerRuntimeController.TAG, "Failed to read MPV chapters: ${error.message}")
            return@launch
        }
        if (!isUsingMpvEngine() || mpvView !== view || currentStreamUrl != streamUrlAtRefresh) return@launch
        refreshMpvChapters(chapters)
    }
}

/** mpv only reports the video transfer once it has decoded video params, so this is re-read each tick. */
private fun PlayerRuntimeController.updateMpvHdrVideoState() {
    if (!isUsingMpvEngine()) return
    val isHdrVideo = mpvView?.readVideoIsHdr() ?: return
    if (_uiState.value.isHdrVideo != isHdrVideo) {
        _uiState.update { it.copy(isHdrVideo = isHdrVideo) }
    }
}

/** A file without embedded subtitles only counts as text-scanned once the first frame is up. */
private fun PlayerRuntimeController.markMpvTextTracksScannedIfReady(hasInternalSubtitleTracks: Boolean) {
    if (hasInternalSubtitleTracks || hasRenderedFirstFrame) {
        hasScannedTextTracksOnce = true
    }
}

internal fun PlayerRuntimeController.updateMpvAvailableTracks() {
    if (!isUsingMpvEngine()) return
    if (mpvTrackRefreshInProgress) return
    val view = mpvView ?: return
    val streamUrlAtRefresh = currentStreamUrl
    mpvTrackRefreshGate.onRefreshStarted()
    mpvTrackRefreshInProgress = true
    mpvTrackRefreshJob = scope.launch {
        try {
            val wantChapters = (chaptersEnabled || skipIntroEnabled) && view.isPositionFromRequestedMedia()
            if (!wantChapters) markMpvChaptersStale()
            val token = view.mediaToken()
            // Track reads wait on mpv's core, which a stalled stream can hold for seconds.
            val (snapshot, chapters) = withContext(MpvWorker.shared.dispatcher) {
                view.readTrackSnapshot(token) to if (wantChapters) view.readChapters(token.core) else emptyList()
            }
            if (!isUsingMpvEngine() || mpvView !== view || currentStreamUrl != streamUrlAtRefresh) return@launch
            applyMpvTrackSnapshot(snapshot)
            refreshMpvChapters(chapters)
            tryAutoSelectPreferredSubtitleFromAvailableTracks()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            Log.w(PlayerRuntimeController.TAG, "Failed to refresh MPV track snapshot: ${error.message}")
        } finally {
            mpvTrackRefreshInProgress = false
        }
    }
}

private fun PlayerRuntimeController.applyMpvTrackSnapshot(snapshot: MpvTrackSnapshot) {
    val switchPending = pendingEngineSwitchTrackPreference
        ?.takeIf { it.streamUrl == currentStreamUrl && it.sourceEngine == InternalPlayerEngine.EXOPLAYER }
    logSwitchTrace(
        stage = "mpv-snapshot-read",
        message = "switchPending=${switchPending != null} audioCount=${snapshot.audioTracks.size} " +
            "subtitleCount=${snapshot.subtitleTracks.size} " +
            "selectedAudioId=${snapshot.audioTracks.firstOrNull { it.isSelected }?.id} " +
            "selectedSubtitleId=${snapshot.subtitleTracks.firstOrNull { it.isSelected }?.id}"
    )

    val audioTracks = snapshot.audioTracks
        .mapIndexed { index, track ->
            val codecSuffix = buildList {
                track.codec?.takeIf { it.isNotBlank() }?.let { add(it) }
                track.channelCount?.takeIf { it > 0 }?.let { add("${it}ch") }
            }.joinToString(" ")
            val displayName = if (codecSuffix.isBlank()) {
                track.name
            } else {
                "${track.name} ($codecSuffix)"
            }
            TrackInfo(
                index = index,
                name = displayName,
                language = track.language,
                trackId = track.id.toString(),
                codec = track.codec,
                channelCount = track.channelCount,
                isSelected = track.isSelected,
                sampleRate = track.sampleRate,
                title = track.title,
                role = track.role
            )
        }

    val internalSubtitleTracks = snapshot.subtitleTracks
        .filterNot { it.isExternal }
        .mapIndexed { index, track ->
            TrackInfo(
                index = index,
                name = track.name,
                language = track.language,
                trackId = track.id.toString(),
                codec = track.codec,
                isForced = track.isForced,
                isSdh = track.isSdh,
                isSelected = track.isSelected
            )
        }

    val selectedAudioIndex = audioTracks.indexOfFirst { it.isSelected }
    val selectedSubtitleIndex = internalSubtitleTracks.indexOfFirst { it.isSelected }
    val selectedExternalSubtitleTrack = snapshot.subtitleTracks.firstOrNull { it.isExternal && it.isSelected }
    val selectedExternalSubtitle = selectedExternalSubtitleTrack != null
    logSwitchTrace(
        stage = "mpv-snapshot-mapped",
        message = "selectedAudioIndex=$selectedAudioIndex selectedSubtitleIndex=$selectedSubtitleIndex " +
            "selectedExternalSubtitle=${selectedExternalSubtitleTrack?.id ?: "none"} " +
            "mappedInternalSubtitleCount=${internalSubtitleTracks.size}"
    )

    markMpvTextTracksScannedIfReady(hasInternalSubtitleTracks = internalSubtitleTracks.isNotEmpty())
    maybeRestorePendingAudioSelectionAfterSubtitleRefresh(audioTracks)

    _uiState.update { state ->
        val selectedAddonFromMpvTrack = selectedExternalSubtitleTrack?.let { track ->
            state.addonSubtitles.firstOrNull { subtitle ->
                buildAddonSubtitleTrackId(subtitle).equals(track.name, ignoreCase = true)
            }
        }

        val addonSelection = when {
            selectedAddonFromMpvTrack != null -> selectedAddonFromMpvTrack
            selectedExternalSubtitle -> null
            selectedSubtitleIndex >= 0 -> null
            else -> state.selectedAddonSubtitle
        }
        val normalizedSelectedSubtitleIndex = if (selectedExternalSubtitle) {
            -1
        } else {
            selectedSubtitleIndex
        }

        if (
            state.audioTracks == audioTracks &&
            state.subtitleTracks == internalSubtitleTracks &&
            state.selectedAudioTrackIndex == selectedAudioIndex &&
            state.selectedSubtitleTrackIndex == normalizedSelectedSubtitleIndex &&
            state.selectedAddonSubtitle == addonSelection
        ) {
            state
        } else {
            state.copy(
                audioTracks = audioTracks,
                subtitleTracks = internalSubtitleTracks,
                selectedAudioTrackIndex = selectedAudioIndex,
                selectedSubtitleTrackIndex = normalizedSelectedSubtitleIndex,
                selectedAddonSubtitle = addonSelection
            )
        }
    }
    applyPersistedTrackPreference(
        audioTracks = audioTracks,
        subtitleTracks = internalSubtitleTracks
    )
    applyLosslessAudioDefaultIfUnset(audioTracks)
    updateAudioControlAvailability()
    logSwitchTrace(
        stage = "mpv-snapshot-after-restore",
        message = "uiAudioIndex=${_uiState.value.selectedAudioTrackIndex} " +
            "uiSubtitleIndex=${_uiState.value.selectedSubtitleTrackIndex} " +
            "uiAddonSelected=${_uiState.value.selectedAddonSubtitle?.let { "${it.lang}/${it.addonName}/${it.id}" } ?: "none"}"
    )
}

private fun PlayerRuntimeController.performPendingMpvHardRestartIfNeeded(view: NuvioMpvSurfaceView): Boolean {
    if (!pendingMpvHardRestartOnNextAttach) return false
    pendingMpvHardRestartOnNextAttach = false
    runCatching {
        Log.d(PlayerRuntimeController.TAG, "Applying MPV hard restart for startup engine failover")
        view.releasePlayer()
    }.onFailure {
        Log.w(PlayerRuntimeController.TAG, "MPV hard restart release failed: ${it.message}")
    }
    return true
}

internal fun PlayerRuntimeController.applyPendingMpvSeekIfNeeded(
    view: NuvioMpvSurfaceView,
    currentPositionMs: Long = view.currentPositionMs().coerceAtLeast(0L),
    durationMs: Long = view.durationMs().coerceAtLeast(0L)
) {
    if (!isUsingMpvEngine()) return
    if (delayMpvResumeSeekUntilVideoTrack) {
        if (!view.hasVideoTrackSelectedNow()) return
        delayMpvResumeSeekUntilVideoTrack = false
    }

    val state = _uiState.value
    val savedResume = pendingResumeProgress
    val queuedPosition = state.pendingSeekPosition ?: savedResume?.position
    if (queuedPosition == null) return
    if (queuedPosition <= 0L && savedResume == null) {
        _uiState.update { it.copy(pendingSeekPosition = null) }
        pendingResumeProgress = null
        return
    }

    if (savedResume != null && mpvLastRequestedStartPercent != null &&
        savedResume.isPercentOnlyResume() && !hasRenderedFirstFrame
    ) {
        return
    }

    val target = when {
        savedResume != null && durationMs > 0L -> {
            savedResume.resolveResumePosition(durationMs).coerceAtLeast(0L)
        }
        savedResume != null -> {
            val requiresDurationForPercentResume = savedResume.progressPercent != null &&
                (savedResume.duration <= 0L || savedResume.isPercentOnlyResume())
            if (requiresDurationForPercentResume) {
                return
            }
            savedResume.position.coerceAtLeast(0L)
        }
        else -> queuedPosition.coerceAtLeast(0L)
    }

    if (target <= 0L) {
        _uiState.update { it.copy(pendingSeekPosition = null) }
        pendingResumeProgress = null
        return
    }

    val isAlreadyAtTarget = currentPositionMs >= target ||
        abs(currentPositionMs - target) <= MPV_RESUME_SEEK_TOLERANCE_MS
    if (isAlreadyAtTarget) {
        if (state.pendingSeekPosition != null || savedResume != null) {
            _uiState.update { it.copy(pendingSeekPosition = null) }
            pendingResumeProgress = null
        }
        return
    }

    val canSeekNow = durationMs > 0L || currentPositionMs > 0L || hasRenderedFirstFrame
    if (!canSeekNow) return

    view.seekToMs(target)
    view.setSubtitleDelayMs(mpvSubtitleDelayMs(state.subtitleDelayMs))
    view.setAudioDelayMs(state.audioDelayMs)
    if (state.pendingSeekPosition != target) {
        _uiState.update { it.copy(pendingSeekPosition = target) }
    }
}

internal fun PlayerRuntimeController.isUsingMpvEngine(): Boolean {
    return currentInternalPlayerEngine == InternalPlayerEngine.MVP_PLAYER
}

internal fun PlayerRuntimeController.currentPlaybackPositionMs(): Long? {
    exitPlaybackSnapshot?.let { return it.positionMs }
    return if (isUsingMpvEngine()) {
        mpvView?.currentPositionMs()
    } else {
        _exoPlayer?.currentPosition
    }
}

internal fun PlayerRuntimeController.currentPlaybackDurationMs(): Long {
    exitPlaybackSnapshot?.let { return it.durationMs }
    return if (isUsingMpvEngine()) {
        mpvView?.durationMs() ?: 0L
    } else {
        _exoPlayer?.duration ?: 0L
    }
}

internal fun PlayerRuntimeController.isPlaybackCurrentlyPlaying(): Boolean {
    return if (isUsingMpvEngine()) {
        mpvView?.isPlayingNow() == true
    } else {
        _exoPlayer?.isPlaying == true
    }
}

/**
 * Play intent survives transient states: ExoPlayer reports isPlaying=false while buffering,
 * but pausing on a route change then would strand playback stopped once buffering ends.
 */
internal fun PlayerRuntimeController.hasActivePlayIntent(): Boolean {
    return if (isUsingMpvEngine()) {
        mpvView?.isPlayingNow() == true
    } else {
        _exoPlayer?.playWhenReady == true
    }
}

/**
 * [exact] makes the mpv seek exact even when the file was loaded with `hr-seek=no`, where a plain
 * seek lands on a keyframe; ExoPlayer takes its precision from [seekParameters] alone.
 */
internal fun PlayerRuntimeController.seekPlaybackTo(
    positionMs: Long,
    seekParameters: SeekParameters = SeekParameters.CLOSEST_SYNC,
    exact: Boolean = false
) {
    if (isUsingMpvEngine()) {
        mpvView?.let { view ->
            com.nuvio.tv.core.report.PlaybackRecorder.seek(view.currentPositionMs().coerceAtLeast(0L), positionMs)
            if (exact) view.seekToMsExact(positionMs) else view.seekToMs(positionMs)
            // Keep subtitle/audio delay sticky during FF/RW seeks.
            view.setSubtitleDelayMs(mpvSubtitleDelayMs(_uiState.value.subtitleDelayMs))
            view.setAudioDelayMs(_uiState.value.audioDelayMs)
        }
        refreshMpvMediaSession()
    } else {
        _exoPlayer?.let { player ->
            if (NuvioExoPlayerPerformanceHelper.enabled) {
                val currentPos = player.currentPosition
                val isForwardSeek = positionMs >= currentPos
                val inBuffer = isForwardSeek && NuvioExoPlayerPerformanceHelper.isSeekInBuffer(player, positionMs)
                if (inBuffer) {
                    suppressBufferingUiForSeek = true
                    scheduleSeekSuppressTimeout()
                } else {
                    // Out of buffer or backward seek: show spinner immediately
                    seekBufferingUiDeferred = false
                    suppressBufferingUiForSeek = false
                    seekBufferingUiJob?.cancel()
                    _uiState.update { it.copy(isBuffering = true) }
                }
            }
            player.setSeekParameters(seekParameters)
            player.seekTo(positionMs)
            // SeekParameters is persistent player state. Restore the default so
            // the raw player.seekTo() sites (audio-track-change nudge, long-pause
            // resume, error recovery, resume progress, stall watchdog) do not
            // inherit the direction of the user's last seek: a stale NEXT_SYNC
            // turns the "seek back 1ms to unstick buffering" nudge into a forward
            // jump of up to a full GOP on every audio-track change. Set/seek/reset
            // messages are processed in order on the playback thread, so the
            // requested seek still uses [seekParameters].
            player.setSeekParameters(SeekParameters.DEFAULT)
        }
    }
}

internal fun PlayerRuntimeController.setPlaybackSpeedInternal(speed: Float) {
    if (isUsingMpvEngine()) {
        mpvView?.setPlaybackSpeed(speed)
    } else {
        _exoPlayer?.setPlaybackSpeed(speed)
    }
}

internal fun PlayerRuntimeController.setPlaybackPaused(paused: Boolean) {
    if (isUsingMpvEngine()) {
        mpvView?.setPaused(paused)
        _uiState.update { it.copy(isPlaying = !paused) }
        refreshMpvMediaSession()
    } else {
        _exoPlayer?.let { player ->
            if (paused) player.pause() else player.play()
        }
    }
}

internal fun PlayerRuntimeController.pauseForStillWatchingPrompt() {
    setPlaybackPaused(true)
    if (isUsingMpvEngine()) {
        stopMpvProgressUpdatesForPause()
        stopWatchProgressSaving()
        emitPauseScrobbleForCurrentProgress()
    }
}

internal fun PlayerRuntimeController.keepMpvPlayingIfNeeded(wasPlaying: Boolean) {
    if (!wasPlaying || !isUsingMpvEngine()) return
    scope.launch {
        // If track switch forces a pause, nudge playback back only when needed.
        repeat(6) {
            if (!isUsingMpvEngine()) return@launch
            val view = mpvView ?: return@launch
            val pausedByCache = view.isPausedForCacheNow()
            val coreIdle = view.isCoreIdleNow()
            if (view.isPlayingNow() && !pausedByCache && !coreIdle) {
                _uiState.update { state ->
                    if (state.isPlaying) state else state.copy(isPlaying = true, isBuffering = false)
                }
                return@launch
            }
            view.setPaused(false)
            _uiState.update { it.copy(isPlaying = true, isBuffering = false) }
            delay(120L)
        }
    }
}

/**
 * After an in-buffer seek, automatically clear the buffering-UI suppression
 * flag after a short timeout so normal buffering states resume if the seek
 * takes longer than expected.
 */
internal fun PlayerRuntimeController.scheduleSeekSuppressTimeout() {
    scope.launch {
        delay(NuvioExoPlayerPerformanceHelper.SEEK_SUPPRESS_TIMEOUT_MS)
        suppressBufferingUiForSeek = false
    }
}
