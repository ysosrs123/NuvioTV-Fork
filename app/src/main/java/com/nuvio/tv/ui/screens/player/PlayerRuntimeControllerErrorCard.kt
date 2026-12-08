package com.nuvio.tv.ui.screens.player

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.SystemClock
import android.view.Display
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import com.nuvio.tv.core.network.ArcDns
import com.nuvio.tv.core.player.RangeIgnoringLinks
import com.nuvio.tv.core.network.NetworkValidation
import com.nuvio.tv.data.repository.ReportText
import kotlinx.coroutines.flow.update

internal fun PlayerRuntimeController.errorCardFor(error: PlaybackException): PlayerErrorCard? {
    heldFailoverCard = null
    return withSendRule(plainErrorCardFor(error))
}

private fun PlayerRuntimeController.plainErrorCardFor(error: PlaybackException): PlayerErrorCard? =
    runCatching {
        sharpened(error.errorCard(
            context = context,
            source = reportSourceLine(),
            lastLoadErrorClasses = playbackAnalyticsDiagnostics.lastLoadErrorClasses,
            lastLoadErrorMs = playbackAnalyticsDiagnostics.lastLoadErrorDurationMs,
            bytesLoaded = playbackAnalyticsDiagnostics.bytesLoadedSoFar,
            evidence = refusalEvidence(),
            nameLookupIsTheSources = nameLookupIsTheSources(),
            lastLoadConnectFailed = playbackAnalyticsDiagnostics.lastLoadConnectFailed,
        ), fromWatchdog = false)
    }.getOrNull()

/** The card with the sharper cause the stream itself proves: an "Uncached" debrid item, or an archive instead of a video. */
internal fun PlayerRuntimeController.sharpened(card: PlayerErrorCard?, fromWatchdog: Boolean): PlayerErrorCard? {
    val live = LivePlaybackUiPolicy.isLiveContentType(contentType) || ReportText.isIptvLink(currentStreamUrl)
    if (live) return card
    val fileName = currentFilename?.takeIf { it.isNotBlank() } ?: ReportText.fileNameFromLink(currentStreamUrl)
    val uncached = !isServerStream &&
        PlayerErrorCauses.isUncachedStream(_uiState.value.currentStreamName ?: streamName, currentStreamDescription)
    return when (
        PlayerErrorCauses.sharperCause(card?.cause, card?.httpStatus, uncached, PlayerErrorCauses.isNotVideoFileName(fileName))
    ) {
        PlayerErrorCause.NotVideoFile -> notVideoFileCard(
            context, fileName.orEmpty().trim(), reportSourceLine(), card?.fromWatchdog ?: fromWatchdog
        )
        PlayerErrorCause.DebridUncached -> card?.let { uncachedItemCard(context, it) }
        else -> card
    }
}

internal fun PlayerRuntimeController.refusalEvidence(): RefusalEvidence =
    PlaybackConnectionEvents.refusals.evidence(SystemClock.elapsedRealtime()).forStream(
        ownAddress = PlayerMediaSourceFactory.isLoopbackUrl(currentStreamUrl),
        serverOrLive = isServerOrLiveStream(),
        growing = isGrowingStream(),
    )

internal fun PlayerRuntimeController.isServerOrLiveStream(): Boolean =
    isServerStream || isLiveStream()

private fun PlayerRuntimeController.isLiveStream(): Boolean =
    LivePlaybackUiPolicy.isLiveContentType(contentType) || ReportText.isIptvLink(currentStreamUrl)

/** Live, or a media server stream the server makes as it plays; a direct-play file on a server has a fixed end. */
internal fun PlayerRuntimeController.isGrowingStream(): Boolean =
    isLiveStream() || (isServerStream && !isServerDirectPlay)

private fun PlayerRuntimeController.nameLookupIsTheSources(): Boolean = PlayerErrorCauses.nameLookupIsTheSources(
    customDns = ArcDns.choice.value.url != null,
    networkUp = NetworkValidation.state.value.validated,
    firstPictureShown = hasRenderedFirstFrame,
    ownAddress = PlayerMediaSourceFactory.isLoopbackUrl(currentStreamUrl),
)

internal fun PlayerRuntimeController.withSendRule(card: PlayerErrorCard?): PlayerErrorCard? =
    card?.applySendRule(streakKey(), OutsideFailureStreak.shared, sendStreakTitle(), link = currentStreamUrl)

private fun PlayerRuntimeController.streakKey(): String = sendStreakKey(
    addonName = currentAddonName,
    link = currentStreamUrl,
    serverStream = isServerStream,
    live = LivePlaybackUiPolicy.isLiveContentType(contentType) || ReportText.isIptvLink(currentStreamUrl),
)

private fun PlayerRuntimeController.sendStreakTitle(): String? = contentId ?: title

/** Keeps the card for this player error, for the error screen a search for another source may end on. */
internal fun PlayerRuntimeController.holdFailoverCard(error: PlaybackException, detailedError: String) {
    holdFailoverCard(plainErrorCardFor(error), detailedError)
}

internal fun PlayerRuntimeController.holdFailoverCard(card: PlayerErrorCard?, detailedError: String) {
    heldFailoverCard = card?.let {
        HeldFailoverCard.hold(
            currentStreamUrl, detailedError, it, OutsideFailureStreak.shared, streakKey(), sendStreakTitle()
        )
    }
}

/** The held card, with the Send rule, when the search for another source ends on the same link and error. */
internal fun PlayerRuntimeController.takeHeldFailoverCard(detailedError: String): PlayerErrorCard? {
    val held = heldFailoverCard ?: return null
    heldFailoverCard = null
    return held.forEnd(currentStreamUrl, detailedError, OutsideFailureStreak.shared)
}

/** The card for a start-up watchdog reason, or null to keep the general text when Arc cannot prove the cause. */
internal fun PlayerRuntimeController.watchdogErrorCard(
    reason: String,
    elapsedMs: Long,
    player: Player?,
    bufferedAheadMs: Long = 0L,
    playbackThreadAnswers: Boolean = true
): PlayerErrorCard? =
    sharpened(plainWatchdogErrorCard(reason, elapsedMs, player, bufferedAheadMs, playbackThreadAnswers), fromWatchdog = true)

private fun PlayerRuntimeController.plainWatchdogErrorCard(
    reason: String,
    elapsedMs: Long,
    player: Player?,
    bufferedAheadMs: Long,
    playbackThreadAnswers: Boolean
): PlayerErrorCard? {
    val source = reportSourceLine()
    return when {
        reason == "video_track_unsupported" || reason == "video_never_decoded" ->
            boxCannotDecodeCard(context, player?.firstVideoTrackFormat(), source, fromWatchdog = true)
        reason == "video_track_unreadable" -> pictureUnreadableCard(context, source)
        watchdogChecksLoad(reason, bufferedAheadMs, playbackThreadAnswers) -> {
            val status = playbackAnalyticsDiagnostics.lastLoadErrorHttpStatus
            if (status != null) {
                return httpErrorCard(context, status, source, fromWatchdog = true, evidence = refusalEvidence())
            }
            if (reason == "no_video_track") return null
            val classes = playbackAnalyticsDiagnostics.lastLoadErrorClasses
            val failingNow = classes.takeIf { playbackAnalyticsDiagnostics.lastLoadFailed }.orEmpty()
            if (PlayerErrorCauses.isNameNotFound(failingNow, nameLookupIsTheSources())) {
                return unreachableServerCard(context, source, fromWatchdog = true)
            }
            val seconds = (elapsedMs / 1_000L).toInt()
            val bytes = playbackAnalyticsDiagnostics.bytesLoadedSoFar
            if (bytes == 0L && PlaybackConnectionEvents.connects.unreachableSince(PlaybackConnectionEvents.sessionStartMs)) {
                return unreachableServerCard(context, source, fromWatchdog = true)
            }
            if (PlayerErrorCauses.sourceCannotJump(RangeIgnoringLinks.indexJumpTried(currentStreamUrl), bytes)) {
                return noRangesCard(context, source, bytes)
            }
            val filmRate = PlayerErrorCauses.filmBitsPerSecond(
                PlaybackByteCounter.contentLengthFor(currentStreamUrl),
                expectedRuntimeMinutes
            )
            val connectFailed = playbackAnalyticsDiagnostics.lastLoadFailed && playbackAnalyticsDiagnostics.lastLoadConnectFailed
            when (PlayerErrorCauses.forLoadFailure(classes, bytes, connectFailed)) {
                PlayerErrorCause.ServerUnreachable -> unreachableServerCard(context, source, fromWatchdog = true)
                PlayerErrorCause.ServerSilent -> silentServerCard(context, seconds, source, fromWatchdog = true, bytesLoaded = bytes)
                else -> filmRate?.takeIf { PlayerErrorCauses.isSlowSource(bytes, elapsedMs, it) }
                    ?.let { slowSourceCard(context, bytes, elapsedMs, it, source) }
            }
        }
        else -> null
    }
}

/**
 * Whether a watchdog reason is looked at as a loading problem (no answer, silent, slow). A decoder that never
 * answered with little buffered usually means the source is slow, not the decoder, but only while the player's own
 * thread still answers: a stuck thread stops loading too, and the server is not to blame for that.
 */
internal fun watchdogChecksLoad(reason: String, bufferedAheadMs: Long, playbackThreadAnswers: Boolean = true): Boolean =
    when (reason) {
        "tracks_not_read", "no_video_track", "no_data_buffered" -> true
        "decoder_unresponsive" -> playbackThreadAnswers && bufferedAheadMs < StartupWatchdogDecision.WELL_AHEAD_MS
        else -> false
    }

/** What an MPV start card may use: only a fresh HTTP status, and no log line when the start simply stalled. */
internal fun mpvStartCardEvidence(httpCode: Int?, httpFresh: Boolean, logLine: String?, source: String): Pair<Int?, String?> =
    httpCode?.takeIf { httpFresh } to logLine?.takeIf { source != "startup_stall" && source != "startup_absolute" }

/** The card for an MPV start that failed, from MPV's own answer: an HTTP status or a refused connection in its log. */
internal fun PlayerRuntimeController.mpvStartErrorCard(httpCode: Int?, logLine: String?): PlayerErrorCard? {
    heldFailoverCard = null
    return withSendRule(plainMpvStartErrorCard(httpCode, logLine))
}

internal fun PlayerRuntimeController.plainMpvStartErrorCard(httpCode: Int?, logLine: String?): PlayerErrorCard? =
    sharpened(plainMpvStartCard(httpCode, logLine), fromWatchdog = false)

private fun PlayerRuntimeController.plainMpvStartCard(httpCode: Int?, logLine: String?): PlayerErrorCard? {
    val source = reportSourceLine()
    if (httpCode != null) {
        val ownAddress = PlayerMediaSourceFactory.isLoopbackUrl(currentStreamUrl)
        return httpErrorCard(context, httpCode, source, evidence = RefusalEvidence(ownAddress = ownAddress))
    }
    return when (PlayerErrorCauses.forMpvLoadFailure(logLine)) {
        PlayerErrorCause.ServerUnreachable -> unreachableServerCard(context, source, fromWatchdog = false)
        else -> null
    }
}

private fun Player.firstVideoTrackFormat(): Format? =
    currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.length > 0 }?.getTrackFormat(0)

/**
 * The check for a report while the player waits with no card on screen: a server that stopped taking connections,
 * since the start or since playing stopped to buffer.
 */
internal fun PlayerRuntimeController.stallCheckCard(nowMs: Long = SystemClock.elapsedRealtime()): PlayerErrorCard? {
    val player = _exoPlayer ?: return null
    val waiting = _uiState.value.error != null || player.playbackState == Player.STATE_BUFFERING
    val sinceMs = if (hasRenderedFirstFrame) rebufferStartedAtMs else PlaybackConnectionEvents.sessionStartMs
    val unreachable = sinceMs > 0L && PlaybackConnectionEvents.connects.unreachableSince(sinceMs)
    if (!PlayerErrorCauses.stallIsUnreachable(waiting, sinceMs, nowMs, unreachable)) return null
    return withSendRule(unreachableServerCard(context, reportSourceLine(), fromWatchdog = false))
}

/** A report with no card on screen, when Arc's own numbers point outside Arc: a torrent with almost no seeds, or a screen with no rate for the film. */
internal fun PlayerRuntimeController.foundCheckCard(nowMs: Long = SystemClock.elapsedRealtime()): PlayerErrorCard? =
    thinSwarmCheckCard(nowMs) ?: screenRateCheckCard()

private fun PlayerRuntimeController.thinSwarmCheckCard(nowMs: Long): PlayerErrorCard? {
    if (!isTorrentStream) return null
    val player = _exoPlayer
    val ahead = player?.let { (it.bufferedPosition - it.currentPosition).coerceAtLeast(0L) } ?: 0L
    val duration = player?.duration?.takeIf { it != C.TIME_UNSET && it > 0L }
    val size = currentVideoSize ?: PlaybackByteCounter.contentLengthFor(currentStreamUrl)
    val swarm = TorrentSwarmCheck.thin(
        samples = torrentSwarm.recent(),
        nowMs = nowMs,
        filmBitsPerSecond = TorrentSwarmCheck.filmBitsPerSecond(size, duration, expectedRuntimeMinutes),
        totalProgress = _uiState.value.torrentTotalProgress,
        bufferedAheadMs = ahead
    ) ?: return null
    return thinSwarmCard(context, swarm)
}

private fun PlayerRuntimeController.screenRateCheckCard(): PlayerErrorCard? {
    if (!hasRenderedFirstFrame || _uiState.value.error != null) return null
    val fps = _exoPlayer?.videoFormat?.frameRate?.takeIf { it > 0f } ?: return null
    val display = (context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)
        ?.getDisplay(Display.DEFAULT_DISPLAY) ?: return null
    val mode = display.mode ?: return null
    val modes = display.supportedModes.orEmpty().toList()
    val (here, other) = modes
        .partition { it.physicalWidth == mode.physicalWidth && it.physicalHeight == mode.physicalHeight }
    val finding = ScreenRateCheck.find(
        filmFps = fps,
        width = mode.physicalWidth,
        height = mode.physicalHeight,
        screenHz = mode.refreshRate,
        ratesHere = here.map { it.refreshRate },
        ratesOtherSizes = other.map { it.refreshRate },
        resolutionMatching = currentPlayerSettingsForReport.resolutionMatchingEnabled,
        resolutionSwitching = com.nuvio.tv.core.player.DisplayCapabilities.deriveSupport(modes, mode.modeId).second
    ) ?: return null
    return screenRateCard(context, finding)
}

internal fun PlayerRuntimeController.openSourcesFromErrorCard() {
    val fromCheck = _uiState.value.run { showReportPanel && reportPanelCheck != null }
    if (_uiState.value.showReportPanel) closeReportPanel()
    val state = _uiState.value
    val card = state.errorCard.matching(state.error)
    if (card == null) {
        if (fromCheck && state.error == null) showSourcesPanel()
        return
    }
    cancelStartupWatchdog()
    _uiState.update { it.copy(error = null, errorCard = null, errorCardBeforeSources = card) }
    showSourcesPanel()
}

/** Leaving the source list without picking one brings the card back, so the screen is never left empty. */
internal fun PlayerRuntimeController.restoreErrorCardAfterSources() {
    val watchdogMessages = startupWatchdogMessages(context)
    _uiState.update {
        val fromWatchdog = it.errorCard.matching(it.error)?.fromWatchdog == true || it.error in watchdogMessages
        it.withHeldErrorCardRestored(errorFromWatchdog = fromWatchdog)
    }
}

/** A player error that comes after the start-up watchdog's card for the same link must not replace or retry it. */
internal fun PlayerUiState.showsStartupWatchdogCard(watchdogCardUrl: String?, streamUrl: String): Boolean =
    watchdogCardUrl != null && watchdogCardUrl == streamUrl && error != null

/** The start-up watchdog writes only over an empty screen, never while a card waits behind the source list. */
internal fun PlayerUiState.startupWatchdogMayWrite(): Boolean = error == null && errorCardBeforeSources == null

/** A new stream start ends the wait behind the source list: the held card belongs to the stream that failed. */
internal fun PlayerUiState.withHeldErrorCardDropped(): PlayerUiState =
    if (errorCardBeforeSources == null) this else copy(errorCardBeforeSources = null)

/** The held card comes back over an empty screen or a start-up watchdog message; any other error stays. */
internal fun PlayerUiState.withHeldErrorCardRestored(errorFromWatchdog: Boolean): PlayerUiState {
    val held = errorCardBeforeSources ?: return this
    return if (error == null || errorFromWatchdog) {
        copy(error = held.message, errorCard = held, errorCardBeforeSources = null)
    } else {
        copy(errorCardBeforeSources = null)
    }
}
