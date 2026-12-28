package com.nuvio.tv.ui.screens.player
import com.nuvio.tv.data.local.InternalPlayerEngine

import android.os.SystemClock
import android.util.Log
import com.nuvio.tv.core.logging.redactLinksForLog
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.mediacodec.MediaCodecRenderer
import com.nuvio.tv.R
import com.nuvio.tv.core.player.usenetFailureExplanation
import com.nuvio.tv.core.player.usenetFailureKind
import com.nuvio.tv.core.util.findCause
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.ui.screens.player.iec.LiveDirectAudioPlayback
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val MAX_STARTUP_AUTO_RETRIES = 2
private const val MAX_AUTO_RETRIES = 2
private const val MAX_DEAD_SOURCE_FAILOVERS = 3
private const val FAILOVER_SOURCE_LIST_WAIT_MS = 20_000L
private const val FAILOVER_SOURCE_LIST_POLL_MS = 250L

// Ceiling on TOTAL automatic recoveries for one stream URL, across
// every fallback ladder combined (DV modes, safe audio, PCM, timeout, NPE, 416,
// engine failover, dead-source, auto-retry). Each ladder is individually
// bounded, but chained they can loop a dead decoder pipeline for minutes
// (about 40 s per cycle on a large moov-at-tail MP4). Five covers the
// deepest legitimate chain while bounding the pathological case.
private const val MAX_TOTAL_AUTO_RECOVERIES_PER_STREAM = 5
private const val RETRY_DELAY_MS = 1_500L
private const val STABLE_PROGRESS_RESET_DELAY_MS = 5_000L
private const val VC1_DECODER_RETRY_DELAY_MS = 1_500L

internal fun PlayerRuntimeController.showRecoveryOverlay() {
    _uiState.update { state ->
        state.copy(
            error = null,
            isBuffering = true,
            showLoadingOverlay = true,
            loadingMessage = context.getString(R.string.player_loading_buffering),
            showPauseOverlay = false
        )
    }
}

internal fun PlayerRuntimeController.attemptStartupRecovery(
    error: PlaybackException,
    detailedError: String
): Boolean {
    if (Vc1VideoFormatHeuristics.isVc1PlaybackFailure(
            error,
            currentVideoTrackIsLikelyVc1,
            _uiState.value.currentStreamName ?: streamName
        )
    ) {
        return false
    }
    if (hasRenderedFirstFrame) return false
    if (!isRetryablePlaybackError(error)) return false
    if (startupRetryCount >= MAX_STARTUP_AUTO_RETRIES) return false

    val paused = pausedByUser
    val attempt = startupRetryCount
    startupRetryCount++

    Log.w(
        PlayerRuntimeController.TAG,
        "Startup recovery ${attempt + 1}/$MAX_STARTUP_AUTO_RETRIES after ${RETRY_DELAY_MS}ms for: ${detailedError.redactLinksForLog()}"
    )

    errorRetryJob?.cancel()
    errorRetryJob = scope.launch {
        _uiState.update {
            it.copy(
                error = null,
                isBuffering = true,
                showLoadingOverlay = it.loadingOverlayEnabled,
                loadingMessage = context.getString(R.string.player_loading_buffering),
                showPauseOverlay = false
            )
        }

        delay(RETRY_DELAY_MS)

        releasePlayer(flushPlaybackState = false)
        reinitializeCurrentStream(startPaused = paused)
    }
    return true
}

/**
 * Determines whether the given [PlaybackException] is transient and worth retrying.
 *
 * Retryable errors include source/IO errors, parsing glitches, and unexpected runtime
 * exceptions that commonly occur after pause/resume or seek on flaky streams.
 * Decoder-init and DRM errors are considered fatal.
 */
internal fun isRetryablePlaybackError(error: PlaybackException): Boolean {
    return when (error.errorCode) {
        // --- Source / IO errors (the 2xxx range) ---
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
        PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
        PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED,
        PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE, -> true

        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> {
            val httpCause = error.findCause<HttpDataSource.InvalidResponseCodeException>()
            if (httpCause != null) {
                !isPermanentHttpStatus(httpCause.responseCode)
            } else {
                true
            }
        }
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,

        // --- Decoder errors (often transient after pause/resume on some hardware) ---
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> true

        // --- Behind-the-scenes / unexpected errors (often IllegalStateException / NPE) ---
        PlaybackException.ERROR_CODE_UNSPECIFIED -> {
            val cause = error.cause
            cause is IllegalStateException || cause is NullPointerException
        }

        else -> false
    }
}

/** HTTP statuses a retry of the same request gets again, so retrying only delays the error. */
internal fun isPermanentHttpStatus(code: Int): Boolean =
    code in 400..499 && code !in RETRYABLE_CLIENT_STATUSES

private val RETRYABLE_CLIENT_STATUSES = setOf(408, 416, 421, 425, 429)

/**
 * Audio-track failures that the safe-audio → audio-disabled fallback ladder can recover from.
 *
 * - [PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED] (5001): the AudioTrack could not be
 *   created (e.g. the requested passthrough/offload encoding is not actually accepted by the sink).
 * - [PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED] (5002): a write to the AudioTrack
 *   failed, most commonly with `AudioTrack.ERROR_DEAD_OBJECT` (-6) when an HDMI/audio-route
 *   renegotiation invalidates an E-AC-3/AC-3 passthrough or offload track mid-playback.
 *
 * Both are remedied by re-selecting audio with tunneling/passthrough off and the channel count
 * constrained to the device's capabilities (safe-audio mode), or by dropping audio entirely — so
 * a write failure must take the same recovery path as an init failure rather than landing on the
 * fatal error screen.
 *
 * [combinedMessage] is the concatenated exception/cause messages; the string checks are a safety
 * net for devices that surface the same failure under a generic error code.
 */
internal fun isAudioTrackFailure(errorCode: Int, combinedMessage: String): Boolean {
    if (errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED) return true
    if (errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED) return true
    return combinedMessage.contains("audiotrack init failed", ignoreCase = true) ||
        combinedMessage.contains("audiotrack write failed", ignoreCase = true)
}

/**
 * A runtime check that tripped in the audio output path (audio renderer, audio sink or the IEC
 * engine). Video fallbacks such as dropping Dolby Vision cannot cure it. Read from the failing
 * renderer's format when there is one, otherwise from the cause's stack. media3 class names
 * survive minification and every audio output stack passes through them; the app's own iec
 * package only shows by name in debug builds.
 */
internal fun isAudioOutputRuntimeFailure(
    errorCode: Int,
    rendererSampleMimeType: String?,
    cause: Throwable?
): Boolean {
    if (errorCode != PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK) return false
    if (rendererSampleMimeType != null) return MimeTypes.isAudio(rendererSampleMimeType)
    return generateSequence(cause) { it.cause }.take(8).any { throwable ->
        throwable.stackTrace.any { frame -> isAudioOutputFrame(frame.className) }
    }
}

private fun isAudioOutputFrame(className: String): Boolean =
    className.startsWith("androidx.media3.exoplayer.audio.") ||
        className.startsWith("com.nuvio.tv.ui.screens.player.iec.")

/**
 * The first audio rung turns the app's own IEC output off, when the failing player sent the
 * current TrueHD or DTS-HD track through it. A known failing format must be one of those too.
 */
internal fun iecOffRungApplies(audioPathFailure: Boolean, iecInvolved: Boolean, failingMimeType: String?): Boolean =
    audioPathFailure && iecInvolved &&
        (failingMimeType == null || PassthroughWaterLevelPacer.isHbrMime(failingMimeType))

internal const val IEC_FAILURES_BEFORE_OFF = 2

/**
 * Counts an own IEC output failure for [url]. The first one only lets the film carry on through
 * the normal output, the next rebuild tries IEC again; a second one keeps the stream off IEC.
 * Returns the failure count for the stream.
 */
internal fun noteIecFailure(strikes: MutableMap<String, Int>, iecOff: MutableSet<String>, url: String): Int {
    val count = (strikes[url] ?: 0) + 1
    strikes[url] = count
    if (count >= IEC_FAILURES_BEFORE_OFF) iecOff.add(url)
    return count
}

internal fun PlayerRuntimeController.onOwnIecOutputFailed() {
    val url = currentStreamUrl
    val nowMs = SystemClock.elapsedRealtime()
    if (IecFailureReturn.forgetsEarlierFailure(iecLastFailureMs[url], nowMs)) iecFailureStrikes.remove(url)
    iecLastFailureMs[url] = nowMs
    val count = noteIecFailure(iecFailureStrikes, iecOffStreamUrls, url)
    Log.i(
        PlayerRuntimeController.TAG,
        if (url in iecOffStreamUrls) {
            "IEC_OFF_FOR_STREAM: own IEC output failed $count times host=${url.safeHost()}"
        } else {
            "IEC_FAILURE_NOTED: own IEC output failed once, tried again on the next rebuild host=${url.safeHost()}"
        }
    )
    val player = _exoPlayer
    val mimeType = player?.audioFormat?.sampleMimeType
    if (IecFailureReturn.retriesAfter(count, mimeType)) {
        startIecFailureReturnChecks()
    } else if (player != null && url in iecOffStreamUrls && decodeStreamAfterIecFailure(mimeType)) {
        scheduleDeferredPlayerReinitialize(fromPositionMs = player.currentPosition)
    }
}

internal fun PlayerRuntimeController.retryCurrentStreamWithoutIec(
    fromPositionMs: Long,
    failingMimeType: String? = null
) {
    iecOffStreamUrls.add(currentStreamUrl)
    Log.i(
        PlayerRuntimeController.TAG,
        "IEC_OFF_AUDIO_FALLBACK: rebuilding without IEC output host=${currentStreamUrl.safeHost()}"
    )
    decodeStreamAfterIecFailure(failingMimeType ?: _exoPlayer?.audioFormat?.sampleMimeType)
    scheduleDeferredPlayerReinitialize(fromPositionMs = fromPositionMs)
}

/**
 * A video decoder that throws while tunnelled (some TVs time out flushing their Dolby Vision decoder on the start
 * seek) is retried once for the stream with tunnelling off; audio output failures keep their own ladder.
 */
internal fun tunnelledCodecRuntimeFailure(
    errorCode: Int,
    codecFailed: Boolean,
    audioOutputFailure: Boolean,
    tunnelled: Boolean,
    tunnelAlreadyOff: Boolean,
    /** The failing renderer's format; only a video one (or unknown) counts. */
    failingMimeType: String? = null
): Boolean = errorCode == PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK && codecFailed && !audioOutputFailure &&
    tunnelled && !tunnelAlreadyOff && (failingMimeType == null || MimeTypes.isVideo(failingMimeType))

internal fun isStuckBufferingWatchdog(errorCode: Int, combinedMessage: String): Boolean {
    if (errorCode != PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK) return false
    return combinedMessage.contains("stuck buffering and not loading", ignoreCase = true)
}

/**
 * An audio DRM failure still moves on to the other sources first; "Play without audio" is offered on the
 * error card once none of them played.
 */
internal const val AUDIO_DRM_TRIES_OTHER_SOURCES = true

/**
 * True when a DRM failure comes from the audio renderer, so playing the video
 * track alone can still succeed (for example a ClearKey stream whose audio key
 * is missing from the add-on). Video DRM failures are left to the normal error
 * path because disabling audio cannot recover them.
 */
internal fun isAudioDrmFailure(errorCode: Int, failingMimeType: String?, details: String): Boolean {
    if (errorCode != PlaybackException.ERROR_CODE_DRM_SYSTEM_ERROR) return false
    if (failingMimeType != null) return MimeTypes.isAudio(failingMimeType)
    val message = details.lowercase()
    return message.contains("mediacodecaudiorenderer") ||
        message.contains("media codec audio renderer") ||
        message.contains("audiotrack")
}

internal fun httpStatusExplanation(context: android.content.Context, code: Int): String {
    return when (code) {
        401, 410 -> context.getString(com.nuvio.tv.R.string.player_error_stream_expired)
        404 -> context.getString(com.nuvio.tv.R.string.player_error_stream_removed)
        429 -> context.getString(com.nuvio.tv.R.string.player_error_stream_rate_limited)
        in 500..599 -> context.getString(com.nuvio.tv.R.string.player_error_stream_unavailable)
        in 400..499 -> context.getString(com.nuvio.tv.R.string.player_error_stream_blocked)
        else -> ""
    }
}

internal fun PlaybackException.findInvalidResponseCodeException(): HttpDataSource.InvalidResponseCodeException? {
    var current: Throwable? = cause
    while (current != null) {
        if (current is HttpDataSource.InvalidResponseCodeException) return current
        current = current.cause
    }
    return null
}

@androidx.annotation.OptIn(UnstableApi::class)
internal fun PlaybackException.toDisplayMessage(context: android.content.Context): String {
    val responseException = findInvalidResponseCodeException()
    if (responseException != null) {
        val code = responseException.responseCode
        val statusText = responseException.responseMessage?.takeIf { it.isNotBlank() }
        // A stream the Usenet engine gave up on says why instead of reading as an expired link.
        val providerHint = usenetFailureExplanation(usenetFailureKind(responseException.headerFields))
            ?.let(context::getString) ?: httpStatusExplanation(context, code)
        return buildString {
            append("HTTP $code")
            statusText?.let { append(" $it") }
            append(" [$errorCodeName]")
            append(providerHint)
        }
    }

    // Check for unrecognized format (provider returned non-video content)
    val isUnrecognizedFormat = findCause<androidx.media3.exoplayer.source.UnrecognizedInputFormatException>() != null
    if (isUnrecognizedFormat) {
        return context.getString(com.nuvio.tv.R.string.player_error_source_invalid_content, errorCodeName)
    }

    val decoderInit = findCause<MediaCodecRenderer.DecoderInitializationException>()
    if (decoderInit != null) {
        val decoderMessage = decoderInit.message?.trim()?.takeIf { it.isNotBlank() }
            ?: decoderInit.diagnosticInfo?.trim()?.takeIf { it.isNotBlank() }
        return if (decoderMessage != null) {
            "$decoderMessage [$errorCodeName]"
        } else {
            errorCodeName
        }
    }

    val meaningfulMessage = findMostRelevantCauseMessage() ?: cause?.message ?: message
    return if (meaningfulMessage != null) {
        "$meaningfulMessage [$errorCodeName]"
    } else {
        errorCodeName
    }
}

internal fun Throwable.toDisplayMessage(context: android.content.Context, fallback: String? = null): String {
    val meaningfulMessage = findMostRelevantCauseMessage()
    return meaningfulMessage
        ?: message?.takeIf { it.isNotBlank() }
        ?: fallback
        ?: context.getString(com.nuvio.tv.R.string.player_error_playback_fallback)
}

private fun Throwable.findMostRelevantCauseMessage(): String? {
    val candidates = buildList {
        var current: Throwable? = this@findMostRelevantCauseMessage
        while (current != null) {
            current.message
                ?.trim()
                ?.takeIf {
                    it.isNotBlank() &&
                        !it.equals("Playback error", ignoreCase = true) &&
                        !it.equals("Source error", ignoreCase = true) &&
                        !it.equals("Unexpected runtime error", ignoreCase = true)
                }
                ?.let(::add)
            current = current.cause
        }
    }
    return candidates.firstOrNull()
}

/**
 * Attempts an automatic retry of the current stream, preserving the playback position.
 *
 * The first retry re-prepares the current player, and the second retry fully rebuilds it,
 * so recovery stays on the loading overlay until playback succeeds or finally fails.
 *
 * Returns `true` if a retry was scheduled, `false` if the error should be shown to the user.
 */
@androidx.annotation.OptIn(UnstableApi::class)
internal fun PlayerRuntimeController.attemptAutoRetry(
    error: PlaybackException,
    detailedError: String
): Boolean {
    if (Vc1VideoFormatHeuristics.isVc1PlaybackFailure(
            error,
            currentVideoTrackIsLikelyVc1,
            _uiState.value.currentStreamName ?: streamName
        )
    ) {
        return false
    }
    if (!isRetryablePlaybackError(error)) return false
    // Dead URLs (non-media body, 404/410) never benefit from same-URL retries;
    // they are handled by attemptDeadSourceFailover before this is reached.
    if (isDeadSourcePlaybackError(error)) return false
    if (errorRetryCount >= MAX_AUTO_RETRIES) return false
    if (RateLimitStartGiveUp.skipsPlayerRetry(
            httpStatus = error.findInvalidResponseCodeException()?.responseCode,
            firstFrameRendered = hasRenderedFirstFrame,
            mediaBytesRead = PlaybackByteCounter.mediaBytesFor(currentStreamUrl)
        )
    ) {
        Log.w(PlayerRuntimeController.TAG, "429 since the start with no media bytes; no player retry for host=${currentStreamUrl.safeHost()}")
        return false
    }
    if (ProxyCardRule.stopsRetrying(
            beforeFirstFrame = !hasRenderedFirstFrame,
            proxyFailed = com.nuvio.tv.core.network.ArcProxy.problemSince(PlaybackConnectionEvents.sessionStartMs) != null,
            sourceAnswered = error.findInvalidResponseCodeException() != null,
            goesDirect = !com.nuvio.tv.core.network.ArcProxy.routes(currentStreamUrl)
        )
    ) {
        Log.w(PlayerRuntimeController.TAG, "stream proxy failed before the first frame; no player retry")
        return false
    }

    val paused = pausedByUser
    val attempt = errorRetryCount
    errorRetryCount++
    RecoveryStepNote.record(
        if (attempt == 0) RecoveryStepNote.SAME_PLAYER_RETRY else RecoveryStepNote.SAME_LINK_REBUILD
    )

    Log.w(
        PlayerRuntimeController.TAG,
        "Auto-retry ${attempt + 1}/$MAX_AUTO_RETRIES after ${RETRY_DELAY_MS}ms for: ${detailedError.redactLinksForLog()}"
    )

    // Capture the current position so we can resume after re-init.
    val savedPosition = _exoPlayer?.currentPosition?.takeIf { it > 0L } ?: 0L
    val isFirstAttempt = attempt == 0

    errorRetryJob?.cancel()
    errorRetryJob = scope.launch {
        _uiState.update {
            it.copy(
                error = null,
                showLoadingOverlay = if (isFirstAttempt) false else it.loadingOverlayEnabled,
                showPauseOverlay = false
            )
        }

        delay(RETRY_DELAY_MS)

        if (isFirstAttempt) {
            // Lightweight recovery: re-prepare the same source without destroying the player.
            val player = _exoPlayer
            if (player != null) {
                if (savedPosition > 0L) {
                    player.seekTo((savedPosition - 1).coerceAtLeast(0L))
                }
                player.prepare()
                // Only resume playback if the user hadn't paused.
                player.playWhenReady = !paused
            } else {
                releasePlayer(flushPlaybackState = false)
                if (savedPosition > 0L) {
                    _uiState.update { it.copy(pendingSeekPosition = savedPosition) }
                }
                reinitializeCurrentStream(startPaused = paused)
            }
        } else {
            // Full teardown — clears any corrupt decoder/internal state.
            releasePlayer(flushPlaybackState = false)
            if (savedPosition > 0L) {
                _uiState.update { it.copy(pendingSeekPosition = savedPosition) }
            }
            reinitializeCurrentStream(startPaused = paused)
        }
    }
    return true
}

internal fun PlayerRuntimeController.markAudioPcmFallbackTried(
    reason: AudioInitPcmRule.Reason = AudioInitPcmRule.Reason.OTHER
) {
    hasTriedAudioPcmFallback = true
    com.nuvio.tv.ui.screens.player.iec.LiveDirectAudioPlayback.setDecodedOnlyPlayer(true)
    if (AudioInitPcmRule.keepsPcmForStream(reason)) pcmFallbackStreamUrls.add(currentStreamUrl)
    pendingAudioPcmFallbackRebuild = true
}

/**
 * Resets the retry counter. Call this whenever playback enters a healthy state
 * (first frame rendered, or user-initiated retry). The automatic source-switch
 * count is not part of it: that only restarts on a manual source pick, an
 * episode change or a manual retry.
 */
internal fun PlayerRuntimeController.resetErrorRetryState() {
    startupRetryCount = 0
    errorRetryCount = 0
    hasRetriedAfterMimeOverrideClear = false
    parsingErrorProbeAttempted = false
    pendingAudioPcmFallbackRebuild = false
    errorRetryJob?.cancel()
    errorRetryJob = null
}

internal fun PlayerRuntimeController.scheduleStableProgressReset() {
    stableProgressResetJob?.cancel()
    stableProgressResetJob = scope.launch {
        val playingSinceMs = android.os.SystemClock.elapsedRealtime()
        delay(STABLE_PROGRESS_RESET_DELAY_MS)
        val player = _exoPlayer ?: return@launch
        if (player.playbackState == Player.STATE_READY && player.isPlaying) {
            // Seconds of steady playback confirm a tunneled stream really decodes.
            tunneledFirstFrameAssumed = false
            resetErrorRetryState()
            delay(PlaybackRecoveryGate.AUDIO_RETRY_STABLE_RESET_MS - STABLE_PROGRESS_RESET_DELAY_MS)
            if (_exoPlayer === player && player.playbackState == Player.STATE_READY && player.isPlaying) {
                autoRecoveryCountForCurrentStream = 0
                stallRebuildStreamUrl = null
            }
            if (_exoPlayer === player && player.playbackState == Player.STATE_READY && player.isPlaying &&
                playbackRecoveryGate.noteStablePlayback(playingSinceMs, android.os.SystemClock.elapsedRealtime())
            ) {
                Log.i(PlayerRuntimeController.TAG, "AUDIO_BITSTREAM_RETRY_RESET after stable playback")
            }
        }
    }
}

internal fun PlayerRuntimeController.cancelStableProgressReset() {
    stableProgressResetJob?.cancel()
    stableProgressResetJob = null
}

internal fun PlayerRuntimeController.refreshStableProgressResetGate() {
    if (!hasRenderedFirstFrame) return
    val player = _exoPlayer ?: return
    val healthy = player.playbackState == Player.STATE_READY && player.isPlaying
    if (healthy) {
        if (stableProgressResetJob?.isActive != true) {
            scheduleStableProgressReset()
        }
    } else {
        cancelStableProgressReset()
    }
}

/**
 * Silent PCM audio fallback for ERROR_CODE_AUDIO_TRACK_INIT_FAILED (5001).
 *
 * Whatever the decoder setting, with tunnelling off, the player is rebuilt once with PCM forced and
 * Force AC-3 let go (see [AudioInitPcmRule]). The stream stays on PCM for later rebuilds of the same
 * film; if it fails again the normal retry logic takes over.
 */
@androidx.annotation.OptIn(UnstableApi::class)
internal fun PlayerRuntimeController.tryAudioTrackPcmFallback(
    error: PlaybackException
): Boolean {
    if (error.errorCode != PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED) return false
    if (!audioTrackPcmFallbackAvailable()) return false

    markAudioPcmFallbackTried(
        AudioInitPcmRule.reasonForInitFailure(outputBusy = bitstreamOutputReading(error)?.outputUnavailable == true)
    )

    val player = _exoPlayer ?: return false
    val savedPosition = player.currentPosition.takeIf { it > 0L } ?: 0L
    val paused = pausedByUser

    Log.d(PlayerRuntimeController.TAG, "Audio track init failed (5001) — rebuilding player with PCM forcing, position=${savedPosition}ms")
    showRecoveryOverlay()

    errorRetryJob?.cancel()
    errorRetryJob = scope.launch {
        releasePlayer(flushPlaybackState = false)
        if (savedPosition > 0L) {
            _uiState.update { it.copy(pendingSeekPosition = savedPosition) }
        }
        reinitializeCurrentStream(startPaused = paused)
    }

    return true
}

internal fun PlayerRuntimeController.audioTrackPcmFallbackAvailable(): Boolean =
    AudioInitPcmRule.pcmFallbackAvailable(
        pcmTried = hasTriedAudioPcmFallback,
        tunnelingEnabled = _uiState.value.tunnelingEnabled
    )

/**
 * A passthrough output that keeps failing with recoverable errors never reaches the fatal-error chain:
 * Media3 resets the renderers at the same position forever. Decode to PCM once for this stream instead.
 */
internal fun PlayerRuntimeController.tryStuckAudioSinkPcmFallback(trigger: AudioSinkStuckDetector.Trigger): Boolean {
    if (hasTriedAudioPcmFallback || !isAudioOutputBypassing) return false
    val player = _exoPlayer ?: return false
    val routeKey = runCatching { AudioOutputRouteDetector.detect(context)?.key }.getOrNull()
    val decision = AudioSinkStuckDetector.decide(
        outputReady = AudioSinkStuckDetector.outputPresent(PassthroughOutputReturn.liveEncodings(context), routeKey),
        recoveryRunning = playbackRecoveryJob?.isActive == true,
        tunneling = _uiState.value.tunnelingEnabled,
        nowMs = SystemClock.elapsedRealtime(),
        lastOutputChangeMs = lastOutputChangeForTunnelMs
    )
    if (decision != AudioSinkStuckDetector.Decision.FIRE) {
        Log.i(PlayerRuntimeController.TAG, "audio_pcm_fallback held decision=$decision reason=${trigger.reason.label} route=$routeKey")
        audioSinkStuckDetector.reset()
        return false
    }
    val positionMs = player.currentPosition.coerceAtLeast(0L)
    val nowMs = SystemClock.elapsedRealtime()
    val retryPassthrough = ReplugPassthroughRetry.allowed(
        reason = trigger.reason,
        nowMs = nowMs,
        hdmiReturnedAtMs = hdmiReturnedAtMs,
        retriedReturnAtMs = passthroughRetriedReturnAtMs,
        recoveriesLeft = autoRecoveriesLeft(
            if (currentStreamUrl == autoRecoveryBudgetUrl) autoRecoveryCountForCurrentStream else 0
        )
    )
    if (retryPassthrough) {
        if (!consumeAutoRecoveryBudget("passthrough retry after HDMI replug")) return false
        passthroughRetriedReturnAtMs = hdmiReturnedAtMs
        audioSinkStuckDetector.reset()
        val line = "passthrough_retry reason=${trigger.reason.label} count=${trigger.count} " +
            "sinceReplugMs=${nowMs - hdmiReturnedAtMs} positionMs=$positionMs"
        Log.w(PlayerRuntimeController.TAG, line)
        com.nuvio.tv.core.report.PlaybackRecorder.event(com.nuvio.tv.core.report.RecorderEvent.AUDIO_OUTPUT, line)
        RecoveryStepNote.record(RecoveryStepNote.SAME_LINK_REBUILD)
        scheduleOwnedPlaybackRecovery(
            positionMs,
            0L,
            awaitOutputFor = PassthroughOutputReturn.encodingOf(player.audioFormat)
        )
        return true
    }
    if (!consumeAutoRecoveryBudget("stuck audio output PCM fallback")) return false
    val line = "audio_pcm_fallback reason=${trigger.reason.label} count=${trigger.count} positionMs=$positionMs"
    Log.w(PlayerRuntimeController.TAG, line)
    com.nuvio.tv.core.report.PlaybackRecorder.event(com.nuvio.tv.core.report.RecorderEvent.AUDIO_OUTPUT, line)
    markAudioPcmFallbackTried()
    showRecoveryOverlay()
    retryCurrentStreamWithSafeAudioFallback(positionMs)
    return true
}

/**
 * Android's own route took over TrueHD or DTS-HD from a slow IEC output but its sound does not move. First the
 * playback restarts at the same spot, which opens the route afresh; if it still stands, the film decodes to PCM.
 */
internal fun PlayerRuntimeController.onIecFallbackNotMoving(step: com.nuvio.tv.ui.screens.player.iec.IecFallbackStartWatch.Step) {
    val player = _exoPlayer ?: return
    if (isReleasingPlayer) return
    val positionMs = player.currentPosition.coerceAtLeast(0L)
    val line = "iec_fallback_not_moving step=${step.label} positionMs=$positionMs"
    Log.w(PlayerRuntimeController.TAG, line)
    com.nuvio.tv.core.report.PlaybackRecorder.event(com.nuvio.tv.core.report.RecorderEvent.AUDIO_OUTPUT, line)
    when (step) {
        com.nuvio.tv.ui.screens.player.iec.IecFallbackStartWatch.Step.RESTART -> {
            // A rebuild or a seek already on its way restarts the route by itself.
            if (playbackRecoveryJob?.isActive == true || _uiState.value.pendingSeekPosition != null) return
            player.seekTo(fallbackRestartSeekMs(positionMs))
        }
        com.nuvio.tv.ui.screens.player.iec.IecFallbackStartWatch.Step.DECODE ->
            decodeAfterIecFallbackStuck(
                player = player,
                stuckAtMs = positionMs,
                generation = playbackRecoveryGate.generation,
                streamUrl = currentStreamUrl,
                waits = 0
            )
    }
}

private fun PlayerRuntimeController.decodeAfterIecFallbackStuck(
    player: androidx.media3.exoplayer.ExoPlayer,
    stuckAtMs: Long,
    generation: Long,
    streamUrl: String,
    waits: Int
) {
    if (_exoPlayer !== player || isReleasingPlayer) return
    val routeKey = runCatching { AudioOutputRouteDetector.detect(context)?.key }.getOrNull()
    val positionMs = player.currentPosition.coerceAtLeast(0L)
    val decision = AudioSinkStuckDetector.decide(
        outputReady = AudioSinkStuckDetector.outputPresent(PassthroughOutputReturn.liveEncodings(context), routeKey),
        recoveryRunning = playbackRecoveryJob?.isActive == true,
        tunneling = false,
        nowMs = SystemClock.elapsedRealtime(),
        lastOutputChangeMs = lastOutputChangeForTunnelMs
    )
    val action = IecFallbackPcmStep.next(
        sameStream = playbackRecoveryGate.generation == generation && currentStreamUrl == streamUrl,
        pcmTried = hasTriedAudioPcmFallback,
        tunneling = _uiState.value.tunnelingEnabled,
        movedMs = positionMs - stuckAtMs,
        playing = player.isPlaying,
        decision = decision,
        waits = waits
    )
    when (action) {
        IecFallbackPcmStep.Action.STOP -> {
            if (waits > 0 || decision != AudioSinkStuckDetector.Decision.FIRE) {
                Log.i(PlayerRuntimeController.TAG, "iec_fallback_pcm stopped decision=$decision waits=$waits route=$routeKey")
            }
        }
        IecFallbackPcmStep.Action.WAIT -> {
            if (waits == 0) {
                Log.i(PlayerRuntimeController.TAG, "iec_fallback_pcm held decision=$decision route=$routeKey")
            }
            scope.launch {
                delay(IecFallbackPcmStep.RETRY_MS)
                decodeAfterIecFallbackStuck(player, stuckAtMs, generation, streamUrl, waits + 1)
            }
        }
        IecFallbackPcmStep.Action.DECODE -> {
            val line = "audio_pcm_fallback reason=iec_fallback_not_moving waits=$waits positionMs=$positionMs"
            Log.w(PlayerRuntimeController.TAG, line)
            com.nuvio.tv.core.report.PlaybackRecorder.event(com.nuvio.tv.core.report.RecorderEvent.AUDIO_OUTPUT, line)
            markAudioPcmFallbackTried()
            showRecoveryOverlay()
            retryCurrentStreamWithSafeAudioFallback(positionMs)
        }
    }
}

/** Media3 skips a seek to the position it is already at, so the restart goes one millisecond away. */
internal fun fallbackRestartSeekMs(positionMs: Long): Long = if (positionMs > 0L) positionMs - 1L else 1L

/** Bounded retry of a verified bitstream sink configuration; delays are policy, not a root-cause claim. */
internal fun PlayerRuntimeController.tryBitstreamAudioTrackSameConfigRetry(error: PlaybackException): Boolean {
    if (error.errorCode != PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED) return false
    if (!AudioInitPcmRule.sameOutputRetryAllowed(hasTriedAudioPcmFallback, isSafeAudioModeActiveForCurrentPlayback)) {
        return false
    }
    val mime = failedAudioTrackInputFormat(error)?.sampleMimeType
    if (AudioTrackRejectionLog.labelForMime(mime) == null || currentAudioPassthroughPolicy?.deniesPassthrough(mime) != false) return false
    val pcmFallbackAvailable = audioTrackPcmFallbackAvailable()
    val reading = if (pcmFallbackAvailable) bitstreamOutputReading(error) else null
    if (reading != null && CompressedOutputCheck.skipSameConfigRetry(
            pcmFallbackAvailable = pcmFallbackAvailable,
            refusedListedLive = reading.refusedListedLive,
            ownTrackMayHold = CompressedOutputCheck.ownTrackMayHoldOutput(
                LiveDirectAudioPlayback.ownTrackOpen(),
                LiveDirectAudioPlayback.msSinceOwnTrackClosed()
            ),
            companionOpened = reading.companionOpened
        )
    ) {
        Log.w(PlayerRuntimeController.TAG, "AUDIO_BITSTREAM_RETRY skipped: bitstream output unavailable, decoding to PCM")
        return false
    }
    val player = _exoPlayer ?: return false
    if (!playbackRecoveryGate.canRetryAudio()) return false
    if (!consumeAutoRecoveryBudget("bitstream initialization retry")) return false
    val delayMs = playbackRecoveryGate.nextAudioDelayMs() ?: return false
    Log.w(PlayerRuntimeController.TAG, "AUDIO_BITSTREAM_RETRY delayMs=$delayMs")
    scheduleOwnedPlaybackRecovery(
        player.currentPosition,
        delayMs,
        awaitOutputFor = PassthroughOutputReturn.encodingOf(failedAudioTrackInputFormat(error))
    )
    return true
}

/**
 * Some VC-1 hardware decoders (Amlogic) refuse to start while any other video decoder is still alive, for
 * example a trailer or the previous title being released. One delayed retry per stream.
 */
internal fun PlayerRuntimeController.tryVc1DecoderStartRetry(error: PlaybackException): Boolean {
    if (error.errorCode != PlaybackException.ERROR_CODE_DECODER_INIT_FAILED) return false
    val initFailure = generateSequence<Throwable>(error) { it.cause }
        .filterIsInstance<androidx.media3.exoplayer.mediacodec.MediaCodecRenderer.DecoderInitializationException>()
        .firstOrNull()
    // No VC-1 decoder on this device at all: nothing to wait for.
    if (initFailure != null && initFailure.codecInfo == null) return false
    val player = _exoPlayer ?: return false
    if (!vc1DecoderRetryStreamUrls.add(currentStreamUrl)) return false
    if (!consumeAutoRecoveryBudget("VC-1 decoder start retry")) return false
    Log.w(PlayerRuntimeController.TAG, "VC1_DECODER_RETRY delayMs=$VC1_DECODER_RETRY_DELAY_MS")
    scheduleOwnedPlaybackRecovery(player.currentPosition, VC1_DECODER_RETRY_DELAY_MS)
    return true
}

/**
 * The learned-rejection entry for a refused open, or null when it must not be learned:
 * a same-configuration retry is already scheduled, or the failure is not a bitstream open.
 */
internal fun audioRejectionToStash(
    errorCode: Int,
    retryScheduled: Boolean,
    failingMime: String?,
    routeKey: String?
): String? {
    if (retryScheduled) return null
    if (errorCode != PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED) return null
    val group = com.nuvio.tv.core.player.AudioPassthroughPolicy.groupOf(failingMime) ?: return null
    if (routeKey == null) return null
    return AudioRejectionLedger.entry(routeKey, group)
}

internal fun PlayerRuntimeController.retryCurrentStreamWithoutNativeFel(fromPositionMs: Long) {
    if (!consumeAutoRecoveryBudget("native FEL fallback")) {
        _uiState.update { it.copy(error = "Native FEL recovery budget exhausted", showLoadingOverlay = false) }
        return
    }
    scheduleOwnedPlaybackRecovery(fromPositionMs, 0L)
}

/** Snapshot identity before releasing. A LAZY job is assigned before it can run on Main.immediate. */
internal fun PlayerRuntimeController.scheduleOwnedPlaybackRecovery(
    positionMs: Long,
    delayMs: Long,
    awaitOutputFor: Int? = null
) {
    val url = currentStreamUrl
    val headers = currentHeaders.toMap()
    val generation = playbackRecoveryGate.generation
    val stableRoute = currentAudioOutputRoute?.key
    val routeAtError = runCatching { AudioOutputRouteDetector.detect(context)?.key }.getOrNull()
    val paused = pausedByUser
    val position = _uiState.value.pendingSeekPosition ?: positionMs.coerceAtLeast(0L)
    // The track that plays is kept: a restored choice is cleared once it matched, so it is not always remembered.
    val playingAudio = _uiState.value.audioTracks.firstOrNull { it.isSelected }
    val preference = (rememberedTrackPreference ?: persistedTrackPreference).let { base ->
        if (playingAudio == null) base else (base ?: currentTrackPreferenceForPersistence()).copy(
            audio = PlayerRuntimeController.RememberedTrackSelection(
                language = playingAudio.language,
                name = playingAudio.name,
                trackId = playingAudio.trackId
            )
        )
    }
    cancelFirstFrameWatchdog()
    cancelTunnelAvSyncWatchdog()
    cancelStallWatchdog()
    cancelStartupWatchdog()
    pendingResumeProgress = null
    showRecoveryOverlay()
    playbackRecoveryJob?.cancel()
    val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
        kotlinx.coroutines.yield()
        if (!playbackRecoveryGate.isCurrent(generation, url, headers)) return@launch
        releasePlayer(flushPlaybackState = false, preserveRecovery = true)
        delay(delayMs)
        if (!playbackRecoveryGate.isCurrent(generation, url, headers) || currentStreamUrl != url || currentHeaders != headers) return@launch
        val waited = if (awaitOutputFor != null) {
            awaitAudioOutputForRetry(awaitOutputFor) {
                playbackRecoveryGate.isCurrent(generation, url, headers)
            } ?: return@launch
        } else {
            false
        }
        val routeNow = runCatching { AudioOutputRouteDetector.detect(context)?.key }.getOrNull()
        when (
            RecoveryRouteCheck.decide(
                stableRoute = stableRoute,
                routeAtError = routeAtError,
                routeNow = routeNow,
                waitedForOutput = waited,
                pcmFallbackAvailable = audioTrackPcmFallbackAvailable()
            )
        ) {
            RecoveryRouteCheck.Action.RETRY -> Unit
            RecoveryRouteCheck.Action.RETRY_PCM -> {
                Log.w(PlayerRuntimeController.TAG, "RECOVERY output changed $stableRoute -> $routeNow, decoding to PCM")
                markAudioPcmFallbackTried()
            }
            RecoveryRouteCheck.Action.STOP -> {
                _uiState.update { it.copy(error = "Audio output changed during recovery. Start playback again.", showLoadingOverlay = false) }
                return@launch
            }
        }
        if (preference != null) pendingEngineSwitchTrackPreference = PlayerRuntimeController.PendingEngineSwitchTrackPreference(
            streamUrl = url, preference = preference, sourceEngine = InternalPlayerEngine.EXOPLAYER
        )
        _uiState.update { it.copy(pendingSeekPosition = position, error = null) }
        playbackRecoveryJob = null
        initializePlayer(url, headers, startPaused = paused || pausedByUser)
    }
    playbackRecoveryJob = job
    job.start()
}

/**
 * Waits until the audio output is back before a refused bitstream open of [encoding] is retried.
 * Without this, a refusal while HDMI is unplugged (TV on another input) rebuilds the player
 * with PCM-only capabilities. Returns whether it had to wait, or null when the recovery became
 * stale while waiting.
 */
internal suspend fun PlayerRuntimeController.awaitAudioOutputForRetry(
    encoding: Int,
    stillCurrent: () -> Boolean
): Boolean? {
    val startedMs = SystemClock.elapsedRealtime()
    var logged = false
    while (true) {
        if (!stillCurrent()) return null
        val routeKey = runCatching { AudioOutputRouteDetector.detect(context)?.key }.getOrNull()
        val ready = PassthroughOutputReturn.outputReadyForRetry(
            live = PassthroughOutputReturn.liveEncodings(context),
            routeIsHdmi = PassthroughOutputReturn.isHdmiRoute(routeKey)
        )
        val waitedMs = SystemClock.elapsedRealtime() - startedMs
        if (PassthroughOutputReturn.retryMayProceed(ready, waitedMs)) {
            if (logged) {
                Log.i(PlayerRuntimeController.TAG, "AUDIO_BITSTREAM_RETRY output back after ${waitedMs}ms ready=$ready route=$routeKey")
            }
            return logged
        }
        if (!logged) {
            Log.w(PlayerRuntimeController.TAG, "AUDIO_BITSTREAM_RETRY waiting for audio output encoding=$encoding route=$routeKey")
            logged = true
        }
        delay(PassthroughOutputReturn.POLL_MS)
    }
}

/**
 * FFmpeg-preferred rebuild for ERROR_CODE_DECODER_INIT_FAILED (4001) on an audio
 * renderer whose failing format belongs to a policy-denied group.
 *
 * A hybrid track (e.g. DTS-HD MA in Matroska) is selected under its base MIME
 * (audio/vnd.dts), then upgrades mid-stream to the denied MIME
 * (audio/vnd.dts.hd), leaving the selected renderer without a decoder. media3
 * never remaps a track mid-stream, so a plain retry fails the same way.
 * Preferring FFmpeg audio makes it win the tie for the whole family.
 *
 * While active (this stream only) FFmpeg decodes every audio format it
 * supports, so a track that could have passed through plays as PCM.
 */
@androidx.annotation.OptIn(UnstableApi::class)
internal fun PlayerRuntimeController.tryDeniedAudioFfmpegFallback(
    error: PlaybackException
): Boolean {
    if (error.errorCode != PlaybackException.ERROR_CODE_DECODER_INIT_FAILED) return false
    if (currentStreamUrl in preferFfmpegAudioStreamUrls) return false
    if (cachedDecoderPriority == 0) return false // No FFmpeg renderer without extensions.
    val failingMime = (error as? androidx.media3.exoplayer.ExoPlaybackException)
        ?.rendererFormat?.sampleMimeType
    if (failingMime == null || !androidx.media3.common.MimeTypes.isAudio(failingMime)) return false
    val policy = currentAudioPassthroughPolicy ?: return false
    if (!policy.deniesPassthrough(failingMime)) return false

    preferFfmpegAudioStreamUrls.add(currentStreamUrl)

    val paused = pausedByUser
    val savedPosition = _exoPlayer?.currentPosition?.takeIf { it > 0L } ?: 0L

    Log.d(
        PlayerRuntimeController.TAG,
        "Decoder init failed (4001) on policy-denied audio $failingMime - retrying with FFmpeg audio preferred, position=${savedPosition}ms"
    )

    resetErrorRetryState()

    errorRetryJob = scope.launch {
        showRecoveryOverlay()

        releasePlayer(flushPlaybackState = false)
        if (savedPosition > 0L) {
            _uiState.update { it.copy(pendingSeekPosition = savedPosition) }
        }
        initializePlayer(currentStreamUrl, currentHeaders, startPaused = paused)
    }
    return true
}

/**
 * Takes the next step of [PlayerAudioFallbackPolicy] for an audio failure on the current stream.
 * Returns false once every step is in force, so the caller falls through to the rest of the chain.
 */
internal fun PlayerRuntimeController.tryNextAudioFallbackStep(positionMs: Long): Boolean {
    val step = PlayerAudioFallbackPolicy.nextStep(
        safeAudioActive = isSafeAudioModeActiveForCurrentPlayback,
        pcmForced = hasTriedAudioPcmFallback,
        audioDisabled = isAudioDisabledForCurrentPlayback
    ) ?: return false
    when (step) {
        PlayerAudioFallbackPolicy.Step.SAFE_AUDIO -> {
            safeAudioForcedStreamUrls.add(currentStreamUrl)
            retryCurrentStreamWithSafeAudioFallback(positionMs)
        }
        PlayerAudioFallbackPolicy.Step.FORCE_PCM -> {
            markAudioPcmFallbackTried()
            retryCurrentStreamWithSafeAudioFallback(positionMs)
        }
        PlayerAudioFallbackPolicy.Step.DISABLE_AUDIO -> {
            pendingAudioPcmFallbackRebuild = true
            audioDisabledForcedStreamUrls.add(currentStreamUrl)
            retryCurrentStreamWithAudioDisabled(positionMs)
            if (SoundReturn.tries(currentStreamUrl in audioPlayedStreamUrls, currentStreamUrl in soundReturnTriedStreamUrls)) {
                startSoundReturnChecks()
            }
        }
    }
    return true
}

/**
 * DV7-to-HEVC decoder fallback for ERROR_CODE_DECODER_INIT_FAILED (4003).
 *
 * When decoderPriority == 1 (EXTENSION_RENDERER_MODE_ON) and the decoder
 * fails to initialise, this is often caused by Dolby Vision profile 7
 * content on devices without a DV decoder.  Enabling the DV7-to-HEVC
 * mapping allows the HEVC decoder to handle the stream instead.
 *
 * Unlike the PCM fallback this requires a full player rebuild because
 * the mapping is baked into the renderers factory at build time.
 * Tunneling state does not matter for this fallback.
 */
@androidx.annotation.OptIn(UnstableApi::class)
internal fun PlayerRuntimeController.tryDv7HevcFallback(
    error: PlaybackException
): Boolean {
    if (error.errorCode != PlaybackException.ERROR_CODE_DECODER_INIT_FAILED) return false
    if (hasTriedDv7HevcFallback) return false
    if (cachedDecoderPriority != 1) return false
    // Skip if DV7-to-HEVC is already active — nothing more we can do.
    if (forceDv7ToHevc) return false

    hasTriedDv7HevcFallback = true
    forceDv7ToHevc = true

    val paused = pausedByUser
    val savedPosition = _exoPlayer?.currentPosition?.takeIf { it > 0L } ?: 0L

    Log.d(
        PlayerRuntimeController.TAG,
        "Decoder init failed (4003) — retrying with DV7-to-HEVC mapping, position=${savedPosition}ms"
    )

    resetErrorRetryState()

    // Show loading overlay with fallback info instead of error screen.
    errorRetryJob = scope.launch {
        showRecoveryOverlay()

        releasePlayer(flushPlaybackState = false)
        if (savedPosition > 0L) {
            _uiState.update { it.copy(pendingSeekPosition = savedPosition) }
        }
        reinitializeCurrentStream(startPaused = paused)
    }
    return true
}

internal fun PlayerRuntimeController.tryParsingErrorProbeFallback(
    error: PlaybackException,
    detailedError: String,
    allowEngineFailover: Boolean,
    savedPosition: Long = 0L,
    paused: Boolean = pausedByUser
): Boolean {
    if (Vc1VideoFormatHeuristics.isVc1PlaybackFailure(
            error,
            currentVideoTrackIsLikelyVc1,
            _uiState.value.currentStreamName ?: streamName
        )
    ) {
        return false
    }
    val isSourceOrParsingError = error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
        error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ||
        error.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED ||
        error.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED ||
        error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW ||
        error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED ||
        error.findCause<androidx.media3.exoplayer.source.UnrecognizedInputFormatException>() != null ||
        error.cause?.toString()?.contains("UnrecognizedInputFormatException") == true

    if (!isSourceOrParsingError) return false
    // Mid-play, the container already played for a
    // while under a known non-HLS mimeType - re-probing the format cannot help
    // (the data is corrupt, not the container label) and costs ~6s against the
    // NNTP engine. Skip the probe; the dispatcher's auto-retry and the mid-play
    // failover after the budget gate handle it. HLS (M3U8) still probes for
    // live-window recovery.
    if (hasRenderedFirstFrame &&
        currentStreamMimeType != null &&
        currentStreamMimeType != androidx.media3.common.MimeTypes.APPLICATION_M3U8
    ) {
        return false
    }
    if (parsingErrorProbeAttempted) return false
    parsingErrorProbeAttempted = true

    val previousMimeType = currentStreamMimeType
    Log.w(
        PlayerRuntimeController.TAG,
        "Source/parsing error [${error.errorCode}] detected (previous mimeType=$previousMimeType). " +
            "Probing stream format..."
    )

    errorRetryJob?.cancel()
    errorRetryJob = scope.launch {
        showRecoveryOverlay()
        val probedUrl = currentStreamUrl
        // A Blu-ray clip under another name, or a web listing of a disc folder. Probed only now,
        // so streams that play never pay for it.
        if (BlurayPlaylistResolver.READ_IN_EXOPLAYER && !isInBackground && currentStreamBluray == null &&
            !HlsParameterSetInitDataSource.videoFiles.containsKey(probedUrl) &&
            !BlurayPlaylistResolver.isLikelyBdavM2tsName(probedUrl, currentFilename)
        ) {
            val bluray = PlayerMediaSourceFactory.probeBlurayLayout(url = probedUrl, headers = currentHeaders)
            if (currentStreamUrl != probedUrl) return@launch
            if (bluray != null && !isInBackground) {
                Log.i(PlayerRuntimeController.TAG, "Stream probe found Blu-ray ${bluray::class.simpleName}. Retrying playback...")
                currentStreamBluray = bluray
                releasePlayer(flushPlaybackState = false)
                if (savedPosition > 0L) {
                    _uiState.update { it.copy(pendingSeekPosition = savedPosition) }
                }
                initializePlayer(
                    currentStreamUrl,
                    currentHeaders,
                    overrideInternalPlayerEngine = runtimeInternalPlayerEngineOverride,
                    startPaused = paused
                )
                return@launch
            }
        }
        val checkedBluray = mayBeBlurayTransportStream(error)
        val probe = PlayerMediaSourceFactory.probeNetworkFormat(
            url = probedUrl,
            headers = currentHeaders,
            checkBluray = checkedBluray
        )
        // Named like a Blu-ray clip but made of plain 188-byte packets: once more without the Blu-ray reader.
        if (checkedBluray && !probe.isBlurayTransportStream &&
            (probe.mimeType != null || probe.isPlainTransportStream) && !isInBackground &&
            currentStreamUrl == probedUrl && mediaSourceFactory.markPlainTransportStream(probedUrl, currentFilename)
        ) {
            currentStreamBluray = null
            releasePlayer(flushPlaybackState = false)
            if (savedPosition > 0L) {
                _uiState.update { it.copy(pendingSeekPosition = savedPosition) }
            }
            reinitializeCurrentStream(startPaused = paused)
            return@launch
        }
        if (probe.isBlurayTransportStream) {
            if (currentStreamUrl != probedUrl) return@launch
            if (isInBackground) {
                // The rebuild on return meets the same refusal; let the probe run again then.
                parsingErrorProbeAttempted = false
                backgroundCrashSavedPositionMs = savedPosition.coerceAtLeast(0L)
                pendingBackgroundCrashRecovery = true
                releasePlayer(flushPlaybackState = false)
                return@launch
            }
            if (mayBeBlurayTransportStream(error) && switchToMpvForUnsupportedFormat("bluray-transport-stream")) {
                return@launch
            }
        }
        // A Blu-ray file ExoPlayer cannot read gains nothing from a transport stream override; let it fail over.
        val probedMime = probe.mimeType.takeUnless { probe.isBlurayTransportStream }

        if (probedMime != null && probedMime != previousMimeType) {
            Log.i(
                PlayerRuntimeController.TAG,
                "Stream probe resolved mimeType=$probedMime (was $previousMimeType). Retrying playback..."
            )
            currentStreamMimeType = probedMime
            currentStreamResponseHeaders = emptyMap()
            releasePlayer(flushPlaybackState = false)
            if (savedPosition > 0L) {
                _uiState.update { it.copy(pendingSeekPosition = savedPosition) }
            }
            reinitializeCurrentStream(startPaused = paused)
        } else if (previousMimeType == androidx.media3.common.MimeTypes.APPLICATION_M3U8) {
            currentStreamMimeType = null
            currentStreamResponseHeaders = emptyMap()
            releasePlayer(flushPlaybackState = false)
            if (savedPosition > 0L) {
                _uiState.update { it.copy(pendingSeekPosition = savedPosition) }
            }
            reinitializeCurrentStream(startPaused = paused)
        } else {
            // Dead-source rung: the probe failed to
            // name a better container, so a sniff-failure body (HTML page behind
            // HTTP 200, .rar/.zip payload) or HTTP 404/410 is permanent for this
            // URL. Advance to the next source instead of burning both same-URL
            // retries on a doomed link. Checked before the engine failover: a
            // dead URL is dead on either engine.
            if (isDeadSourcePlaybackError(error) && attemptDeadSourceFailover(error, detailedError)) {
                return@launch
            }
            val linkError = ReusedLinkRefresh.isLinkError(
                error.findInvalidResponseCodeException()?.responseCode,
                isDeadSourcePlaybackError(error)
            )
            if (tryRefreshExpiredLinkAfterError(detailedError, linkError)) {
                return@launch
            }
            if (maybeAutoSwitchInternalPlayerOnStartupError(detailedError = detailedError, allowEngineFailover = allowEngineFailover)) {
                return@launch
            }
            if (attemptAutoRetry(error, detailedError)) {
                return@launch
            }
            if (tryServerFallback(error)) {
                return@launch
            }
            if (tryNextStream(detailedError)) return@launch
            if (isServerDirectPlay && advanceToNextLiveSource(detailedError)) {
                return@launch
            }
            val card = errorCardFor(error)
            val userFacingError = card?.message ?: error.toDisplayMessage(context)
            cancelStartupWatchdog()
            _uiState.update {
                it.copy(
                    error = userFacingError,
                    errorCard = card,
                    isBuffering = false,
                    showLoadingOverlay = false,
                    showPauseOverlay = false
                )
            }
        }
    }
    return true
}

/**
 * A link ExoPlayer refused before the first frame that is named .m2ts / .mts, or has no name that says what it is,
 * gets its first bytes checked for the Blu-ray layout during the probe; MPV reads those files. Checked again after
 * the probe, since the viewer may have left or the stream changed meanwhile.
 */
private fun PlayerRuntimeController.mayBeBlurayTransportStream(error: PlaybackException): Boolean =
    isExoPlayerActiveForFormatFallback &&
        !hasRenderedFirstFrame &&
        !isInBackground &&
        error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED &&
        currentStreamUrl !in mpvFormatFallbackStreamUrls &&
        UnsupportedFormatMpvFallbackPolicy.shouldCheckForBlurayTransportStream(
            fileName = currentFilename ?: currentStreamUrl,
            streamMimeType = currentStreamMimeType
        )

/** @return true if a mimeType override was present and has been cleared. */
private fun PlayerRuntimeController.clearMimeOverrideForParsingError(error: PlaybackException): Boolean {
    if (error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
        error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ||
        error.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED ||
        error.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED
    ) {
        if (currentStreamMimeType != null) {
            Log.w(
                PlayerRuntimeController.TAG,
                "Parsing error [${error.errorCode}] detected with mimeType=$currentStreamMimeType. " +
                        "Clearing mimeType override for fallback."
            )
            currentStreamMimeType = null
            currentStreamResponseHeaders = emptyMap()
            return true
        }
    }
    return false
}

/**
 * Dead-source classification.
 *
 * A container-sniff failure where the content is NOT malformed media - media3's
 * [androidx.media3.exoplayer.source.UnrecognizedInputFormatException], surfaced as
 * ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED (3003) - means the body is not media at
 * all: an HTML error page behind HTTP 200, or a .rar/.zip payload from a torrent.
 * HTTP 404/410 are equally permanent for the URL. Same-URL retries only make the
 * user sit through doomed rebuild cycles.
 *
 * Deliberately NOT classified dead: timeouts and short 429s - auto-advancing on a
 * debrid rate limit (TorBox parallel-connection 429s are transient) would wrongly
 * burn perfectly good sources. A 429 naming a long wait is dead for that long.
 */
internal fun PlayerRuntimeController.isDeadSourcePlaybackError(error: PlaybackException): Boolean {
    if (isDeadSourceHttpError(error)) return true
    return error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED &&
        error.findCause<androidx.media3.exoplayer.source.UnrecognizedInputFormatException>() != null
}

/**
 * The HTTP arm of the dead-source classification. 404/410 is certain-dead with
 * no probe value, so callers can advance without spending the
 * parsing-error probe on it.
 */
internal fun PlayerRuntimeController.isDeadSourceHttpError(error: PlaybackException): Boolean {
    val http = error.findInvalidResponseCodeException()
    return http != null && (http.responseCode == 404 || http.responseCode == 410 || longRefusalMs(http) != null ||
        isIncompleteFileAnswer(http.responseCode, refusalEvidence()))
}

/** A 416 past the end of the provider's own copy: no retry or fresh link reaches the part it does not hold. */
internal fun isIncompleteFileAnswer(code: Int?, evidence: RefusalEvidence): Boolean = code == 416 && evidence.pastEnd416

/**
 * Handles a dead-source error: one narrowly-scoped same-URL retry if a mimeType
 * override was steering the extractor (the only genuinely recoverable sub-case),
 * otherwise mark the URL dead for the session and auto-advance to the next source
 * in the user's existing sort order. Returns false when out of options (failover
 * cap reached or no live sources left) so the caller surfaces the error screen.
 */
internal fun PlayerRuntimeController.attemptDeadSourceFailover(
    error: PlaybackException,
    detailedError: String
): Boolean {
    // The override is baked into the MediaItem, so only a FULL re-init applies the
    // clear - a bare prepare() retry cannot (which is why the old auto-retry's first
    // attempt never fixed this case). One full retry, then the URL is treated as dead.
    if (clearMimeOverrideForParsingError(error) && !hasRetriedAfterMimeOverrideClear) {
        hasRetriedAfterMimeOverrideClear = true
        val paused = pausedByUser
        val savedPosition = _exoPlayer?.currentPosition?.takeIf { it > 0L } ?: 0L
        Log.w(
            PlayerRuntimeController.TAG,
            "Dead-source check: mimeType override cleared; one full re-init (" +
                "${com.nuvio.tv.core.player.thumbnail.ConnectionLedger.app.inFlightNote(currentStreamUrl)}, " +
                "speed-up requests ${AutoSpeedup.requestsNow()}) for: ${detailedError.redactLinksForLog()}"
        )
        errorRetryJob?.cancel()
        errorRetryJob = scope.launch {
            _uiState.update {
                it.copy(error = null, showLoadingOverlay = it.loadingOverlayEnabled, showPauseOverlay = false)
            }
            delay(RETRY_DELAY_MS)
            releasePlayer(flushPlaybackState = false)
            if (savedPosition > 0L) {
                _uiState.update { it.copy(pendingSeekPosition = savedPosition) }
            }
            initializePlayer(currentStreamUrl, currentHeaders, startPaused = paused)
        }
        return true
    }

    if (error.findInvalidResponseCodeException()?.responseCode in setOf(404, 410)) {
        val positionMs = _exoPlayer?.currentPosition?.takeIf { it > 0L } ?: 0L
        val reopening = tryNewServerSession(positionMs) {
            val listener = currentExoPlayerListener
            if (listener != null) listener.onPlayerError(error) else surfaceSourceFailoverError(detailedError)
        }
        if (reopening) return true
    }

    val serverKey = serverPlayback.session(currentStreamUrl)?.target?.key()
    if (ServerDeadAnswerRetry.shouldRetry(serverKey, isDeadSourceHttpError(error), serverDeadAnswerRetried)) {
        serverKey?.let { serverDeadAnswerRetried += it }
        val paused = pausedByUser
        val savedPosition = _exoPlayer?.currentPosition?.takeIf { it > 0L } ?: 0L
        Log.w(
            PlayerRuntimeController.TAG,
            "Dead-source check: media server answered ${error.findInvalidResponseCodeException()?.responseCode}; " +
                "asking it once more in ${ServerDeadAnswerRetry.WAIT_MS} ms"
        )
        errorRetryJob?.cancel()
        errorRetryJob = scope.launch {
            _uiState.update {
                it.copy(error = null, showLoadingOverlay = it.loadingOverlayEnabled, showPauseOverlay = false)
            }
            delay(ServerDeadAnswerRetry.WAIT_MS)
            releasePlayer(flushPlaybackState = false)
            if (savedPosition > 0L) {
                _uiState.update { it.copy(pendingSeekPosition = savedPosition) }
            }
            initializePlayer(currentStreamUrl, currentHeaders, startPaused = paused)
        }
        return true
    }

    val refusal = error.findInvalidResponseCodeException()?.let { longRefusalMs(it) }
    val message = if (refusal == null) detailedError
        else context.getString(com.nuvio.tv.R.string.player_source_rate_limited, ((refusal + 59_999L) / 60_000L).toInt())
    if (refusal != null) heldFailoverCard = heldFailoverCard?.shownAs(detailedError, message)
    return advanceToNextLiveSource(message)
}

/**
 * Marks the current stream URL dead for this session (greying it in the source
 * panel), then auto-advances to the next live source in the user's existing
 * sort order. Shared by the dead-source path and the startup-exhausted path;
 * both draw on the same MAX_DEAD_SOURCE_FAILOVERS cap. Returns false when out
 * of options (cap reached or no live sources left) so the caller surfaces the
 * error screen.
 *
 * The source list must belong to the title or episode that is playing. When it
 * is missing, belongs to another episode or is still loading, it is loaded first
 * and the switch happens once it is there, or the error screen shows if nothing
 * usable turned up.
 */
internal fun PlayerRuntimeController.advanceToNextLiveSource(
    detailedError: String,
    carryPosition: Boolean = true
): Boolean {
    // A built-in Usenet release moves on within its own queue; every other source takes the failover below.
    if (tryNextStream(detailedError)) return true
    com.nuvio.tv.core.player.BusyHosts.app.onSourceLeft()
    deadSourceStreamUrls.add(currentStreamUrl)
    serverPlayback.session(currentStreamUrl)?.target?.let { deadSourceStreamUrls.add(it.key()) }
    _uiState.update { it.copy(deadSourceStreamUrls = deadSourceStreamUrls.toSet()) }

    if (deadSourceFailoverCount >= MAX_DEAD_SOURCE_FAILOVERS) {
        Log.w(
            PlayerRuntimeController.TAG,
            "Dead-source failover cap ($MAX_DEAD_SOURCE_FAILOVERS) reached; surfacing error"
        )
        return false
    }
    val requestKey = currentSourceRequestKey() ?: return false
    val savedPosition = if (carryPosition) currentPlaybackPositionMs()?.takeIf { it > 0L } ?: 0L else 0L

    if (sourceStreamsCacheRequestKey == requestKey) {
        val next = nextFailoverSource()
        if (next != null) {
            errorRetryJob?.cancel()
            scope.launch { failOverToSource(next, detailedError, savedPosition) }
            return true
        }
        if (sourceStreamsFetchCompleted) {
            Log.w(PlayerRuntimeController.TAG, "Dead source and no live sources left; surfacing error")
            return false
        }
    }

    Log.w(PlayerRuntimeController.TAG, "Dead source (${detailedError.redactLinksForLog()}) - loading the source list before failing over")
    val attemptNo = deadSourceFailoverCount + 1
    loadSourceStreams(forceRefresh = false)
    errorRetryJob?.cancel()
    errorRetryJob = scope.launch {
        showSourceFailoverOverlay(attemptNo, savedPosition)
        val deadline = SystemClock.elapsedRealtime() + FAILOVER_SOURCE_LIST_WAIT_MS
        var next: Stream? = null
        while (true) {
            if (currentSourceRequestKey() != requestKey) return@launch
            if (sourceStreamsCacheRequestKey == requestKey) {
                next = nextFailoverSource()
                if (next != null || sourceStreamsFetchCompleted) break
            }
            if (SystemClock.elapsedRealtime() >= deadline) break
            delay(FAILOVER_SOURCE_LIST_POLL_MS)
        }
        errorRetryJob = null
        if (next != null) {
            failOverToSource(next, detailedError, savedPosition)
        } else {
            Log.w(PlayerRuntimeController.TAG, "Dead source and no live sources in the loaded list; surfacing error")
            surfaceSourceFailoverError(detailedError)
        }
    }
    return true
}

/** Marks the list entry that is playing as dead and returns the next playable one after it. */
private fun PlayerRuntimeController.nextFailoverSource(): Stream? {
    val state = _uiState.value
    val streams = state.sourceAllStreams
    if (streams.isEmpty()) return null
    val serverTarget = serverPlayback.session(currentStreamUrl)?.target
    val currentIdx = findCurrentStreamIndex(
        streams = streams,
        currentStreamInfoHash = state.currentStreamInfoHash,
        currentStreamFileIdx = state.currentStreamFileIdx,
        currentStreamAddonName = state.currentStreamAddonName,
        currentStreamUrl = state.currentStreamUrl,
        currentStreamName = state.currentStreamName,
        currentStreamDescription = state.currentStreamDescription,
        currentFilename = currentFilename
    ).takeIf { it >= 0 } ?: indexOfServerTarget(streams, serverTarget)
    if (currentIdx >= 0) {
        streams.getOrNull(currentIdx)?.let(SourceFailoverSelection::failoverKey)?.let { url ->
            if (deadSourceStreamUrls.add(url)) {
                _uiState.update { it.copy(deadSourceStreamUrls = deadSourceStreamUrls.toSet()) }
            }
        }
    }
    val request = currentSourceStreamsRequest()
    fun next(leaveOut: Set<Stream>): Stream? = SourceFailoverSelection.selectNext(
        streams = streams,
        currentIndex = currentIdx,
        listRequestKey = sourceStreamsCacheRequestKey,
        currentRequestKey = currentSourceRequestKey(),
        deadUrls = deadSourceStreamUrls + leaveOut.mapNotNull(SourceFailoverSelection::failoverKey),
        season = request?.season,
        episode = request?.episode,
        busy = com.nuvio.tv.core.player.BusyHosts.app::isBusy
    )
    val rules = streamRulesFor(currentVideoId, currentSeason, currentEpisode)
    val otherTitles = com.nuvio.tv.core.streamrules.FileTitles.another(streams, rules.titles).keys
    val foreign = com.nuvio.tv.core.streamrules.StreamChoice.foreign(streams, rules, contentLanguage, animeTitle())
    val found = next(otherTitles + foreign) ?: if (foreign.isEmpty()) null else next(otherTitles)
    if (found == null) noteOtherTitlesLeft { SourceFailoverSelection.failoverKey(it) !in deadSourceStreamUrls }
    return found
}

private fun PlayerRuntimeController.showSourceFailoverOverlay(attemptNo: Int, savedPosition: Long, sourceName: String? = null) {
    _uiState.update {
        it.copy(
            error = null,
            showPauseOverlay = false,
            showLoadingOverlay = it.loadingOverlayEnabled,
            loadingMessage = if (sourceName != null) {
                context.getString(com.nuvio.tv.R.string.player_dead_source_failover_named, attemptNo, MAX_DEAD_SOURCE_FAILOVERS, sourceName)
            } else {
                context.getString(com.nuvio.tv.R.string.player_dead_source_failover, attemptNo, MAX_DEAD_SOURCE_FAILOVERS)
            },
            pendingSeekPosition = if (savedPosition > 0L) savedPosition else it.pendingSeekPosition
        )
    }
}

private fun PlayerRuntimeController.failOverToSource(next: Stream, detailedError: String, savedPosition: Long) {
    deadSourceFailoverCount++
    if (serverPlayback.session(currentStreamUrl) != null) stopServerPlayback()
    RecoveryStepNote.record(RecoveryStepNote.NEXT_SOURCE)
    val attemptNo = deadSourceFailoverCount
    Log.w(
        PlayerRuntimeController.TAG,
        "Dead source (${detailedError.redactLinksForLog()}) - failing over to next source ($attemptNo/$MAX_DEAD_SOURCE_FAILOVERS): " +
                "host=${next.getStreamUrl()?.safeHost()}"
    )
    val sourceName = next.name?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim() ?: next.addonName
    showSourceFailoverOverlay(attemptNo, savedPosition, sourceName.takeIf { it.isNotBlank() })
    switchToSourceStream(next, automatic = true)
}

internal fun PlayerRuntimeController.surfaceSourceFailoverError(detailedError: String) {
    cancelNextEpisodeAutoPlayOnFatalError()
    val card = takeHeldFailoverCard(detailedError)
    _uiState.update {
        it.copy(
            error = card?.message ?: detailedError,
            errorCard = card,
            isBuffering = false,
            showLoadingOverlay = false,
            showPauseOverlay = false
        ).withCertificateQuestion(certificateQuestionAtEnd())
    }
}

/**
 * A startup-phase failure that has exhausted the fallback
 * ladders and both same-URL auto-retries advances to the next source instead
 * of surfacing the error screen. A URL that could not
 * produce a first frame through every recovery path is treated like a dead
 * source for this session.
 */
internal fun PlayerRuntimeController.attemptStartupExhaustedSourceFailover(detailedError: String): Boolean {
    if (hasRenderedFirstFrame && !tunneledFirstFrameAssumed) return false
    Log.w(
        PlayerRuntimeController.TAG,
        "Startup recovery exhausted; attempting next-source failover for: ${detailedError.redactLinksForLog()}"
    )
    if (tryFreshLinkAfterStartupExhausted(detailedError)) return true
    return advanceToNextLiveSource(detailedError)
}

/**
 * See [ServerErrorStartMoveOn]. Media server playback keeps its own fallback. [afterWatchdogCard]: the start-up
 * watchdog's card is already up, so the card for this error is held here for the end of the search.
 */
internal fun PlayerRuntimeController.movedOnAfterServerErrorAtStart(
    error: PlaybackException,
    detailedError: String,
    afterWatchdogCard: Boolean = false
): Boolean {
    if (serverPlayback.session(currentStreamUrl) != null) return false
    val http = error.findInvalidResponseCodeException()
    val retryAfter = http?.headerFields?.entries
        ?.firstOrNull { it.key?.equals("Retry-After", ignoreCase = true) == true }?.value?.firstOrNull()
    val chosenByArc = deadSourceFailoverCount > 0 ||
        (currentStreamUrl.isNotBlank() && currentStreamUrl == autoSelectedSourceUrl)
    return ServerErrorStartMoveOn.movesOn(
        errorCode = error.errorCode,
        httpStatus = http?.responseCode,
        retryAfter = retryAfter,
        chosenByArc = chosenByArc,
        firstFrameRendered = hasRenderedFirstFrame
    ) {
        Log.w(
            PlayerRuntimeController.TAG,
            "Server error ${http?.responseCode} before the first frame on an automatically chosen source; " +
                "trying the next source"
        )
        if (afterWatchdogCard) holdFailoverCard(error, detailedError)
        advanceToNextLiveSource(detailedError).also { moved ->
            if (moved) cancelStartupWatchdog() else if (afterWatchdogCard) heldFailoverCard = null
        }
    }
}

internal fun autoRecoveriesLeft(spent: Int): Int = (MAX_TOTAL_AUTO_RECOVERIES_PER_STREAM - spent).coerceAtLeast(0)

/**
 * Consumes one unit of the per-stream auto-recovery budget.
 *
 * Self-keys on the current stream URL: a genuine source switch resets the
 * counter without any external reset call. Returns false once the budget is
 * spent, at which point onPlayerError skips every fallback ladder and surfaces
 * the error to the user instead of silently re-preparing again.
 */
internal fun PlayerRuntimeController.consumeAutoRecoveryBudget(detailedError: String): Boolean {
    val url = currentStreamUrl
    if (url != autoRecoveryBudgetUrl) {
        autoRecoveryBudgetUrl = url
        autoRecoveryCountForCurrentStream = 0
    }
    autoRecoveryCountForCurrentStream += 1
    if (autoRecoveryCountForCurrentStream > MAX_TOTAL_AUTO_RECOVERIES_PER_STREAM) {
        Log.w(
            PlayerRuntimeController.TAG,
            "Auto-recovery budget exhausted ($MAX_TOTAL_AUTO_RECOVERIES_PER_STREAM recoveries) " +
                "for host=${url.safeHost()}; surfacing error instead of retrying: ${detailedError.redactLinksForLog()}"
        )
        return false
    }
    return true
}
