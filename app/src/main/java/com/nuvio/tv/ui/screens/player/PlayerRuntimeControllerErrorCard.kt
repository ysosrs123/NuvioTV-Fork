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
import com.nuvio.tv.core.network.ArcProxy
import com.nuvio.tv.core.player.RangeIgnoringLinks
import com.nuvio.tv.core.network.NetworkValidation
import com.nuvio.tv.core.report.ProvenOutsideTally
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
            failedManifestBytes = playbackAnalyticsDiagnostics.lastFailedManifestBytes,
            decodeProof = { DecodeProof.forFormat(it, arcConvertsVideo()) },
        ), fromWatchdog = false)
    }.getOrNull()

/** The card with the sharper cause the stream itself proves: an "Uncached" debrid item, or an archive instead of a video. */
internal fun PlayerRuntimeController.sharpened(card: PlayerErrorCard?, fromWatchdog: Boolean): PlayerErrorCard? {
    proxyCardFor(card, fromWatchdog)?.let { return it }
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

/** A stream proxy that couldn't be reached or turned the sign-in down explains a failed start better than the source. */
private fun PlayerRuntimeController.proxyCardFor(card: PlayerErrorCard?, fromWatchdog: Boolean): PlayerErrorCard? {
    if (!ProxyCardRule.replaces(card?.cause) || PlayerMediaSourceFactory.isLoopbackUrl(currentStreamUrl)) return null
    val problem = ArcProxy.problemSince(PlaybackConnectionEvents.sessionStartMs) ?: return null
    return proxyFailedCard(context, problem, ArcProxy.settings.value, reportSourceLine(), card?.fromWatchdog ?: fromWatchdog)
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
        ?.also { if (!it.sendAllowed) ProvenOutsideTally.count(context, it.cause.key, once = "${it.cause.key}|$currentStreamUrl") }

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

/** The server's error answer counts only while loading still fails: a refusal the player retried past is not the cause. */
internal fun watchdogHttpStatus(lastStatus: Int?, loadStillFailing: Boolean): Int? = lastStatus?.takeIf { loadStillFailing }

private fun PlayerRuntimeController.plainWatchdogErrorCard(
    reason: String,
    elapsedMs: Long,
    player: Player?,
    bufferedAheadMs: Long,
    playbackThreadAnswers: Boolean
): PlayerErrorCard? {
    val source = reportSourceLine()
    return when {
        reason == "video_track_unsupported" -> {
            val format = player?.firstVideoTrackFormat()
            boxCannotDecodeCard(
                context, format, source, fromWatchdog = true,
                proven = player?.firstVideoTrackSupport()?.let { it in DECODER_LIST_SAYS_NO } == true &&
                    DecodeProof.forFormat(format, arcConvertsVideo())
            )
        }
        reason == "video_never_decoded" -> neverDecodedCard(player, source)
        reason == "video_track_unreadable" -> pictureUnreadableCard(context, source)
        reason == "decoder_unresponsive" && SoftwareDecodeCheck.unresponsiveInSoftware(
            SoftwareDecodeCheck.isSoftware(playbackAnalyticsDiagnostics.activeVideoDecoder),
            player?.firstVideoTrackSupport()
        ) -> boxSoftwareCard(context, player?.firstVideoTrackFormat(), null, source, fromWatchdog = true)
        watchdogChecksLoad(reason, bufferedAheadMs, playbackThreadAnswers) -> {
            val status = watchdogHttpStatus(
                playbackAnalyticsDiagnostics.lastLoadErrorHttpStatus,
                playbackAnalyticsDiagnostics.lastLoadFailed
            )
            if (status != null) {
                return httpErrorCard(
                    context, status, source, fromWatchdog = true, evidence = refusalEvidence(),
                    retryAfterSeconds = playbackAnalyticsDiagnostics.lastLoadErrorRetryAfterS
                )
            }
            if (isTorrentStream) torrentCheckCard(SystemClock.elapsedRealtime(), fromWatchdog = true)?.let { return it }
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
                else -> filmRate?.takeIf { PlayerErrorCauses.isSlowSource(bytes, elapsedMs, it) }?.let { rate ->
                    val card = slowSourceCard(context, bytes, elapsedMs, rate, source, PlayerMediaSourceFactory.isLoopbackUrl(currentStreamUrl))
                    if (!card.proven) return@let card
                    val arc = rebufferDelivery.sinceStart(SystemClock.elapsedRealtime(), bytes, ArcTraffic.rxBytes())?.arcBytes
                    slowEverywhereOr(card, PlayerErrorCauses.bitsPerSecond(bytes, elapsedMs), rate, SlowSourcesSeen.lineWasPlayers(bytes, arc))
                }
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

private fun Player.firstVideoTrackSupport(): Int? =
    currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.length > 0 }?.getTrackSupport(0)

/**
 * A proven slow source joins the others seen in the last minutes; when that makes [SlowSourcesSeen.SERVERS] different
 * servers, the card says every source is this slow instead.
 */
private fun PlayerRuntimeController.slowEverywhereOr(
    card: PlayerErrorCard,
    bitsPerSecond: Long,
    filmBitsPerSecond: Long,
    lineWasPlayers: Boolean,
): PlayerErrorCard {
    val now = SystemClock.elapsedRealtime()
    SlowSourcesSeen.shared.record(currentStreamUrl.safeHost().takeIf { it != "unknown" }, bitsPerSecond, now, lineWasPlayers)
    val everywhere = SlowSourcesSeen.shared.everywhere(now) ?: return card
    return slowEverywhereCard(context, everywhere, filmBitsPerSecond, card.fromWatchdog)
}

/** A decoder that took the film and never showed a picture: proven only for software decoding or a rare profile. */
private fun PlayerRuntimeController.neverDecodedCard(player: Player?, source: String?): PlayerErrorCard {
    val format = player?.firstVideoTrackFormat()
    val mime = format?.sampleMimeType
    val rare = VideoProfiles.rare(format?.codecs)
    val software = SoftwareDecodeCheck.isSoftware(playbackAnalyticsDiagnostics.activeVideoDecoder)
    return when (
        SoftwareDecodeCheck.neverDecoded(
            software = software,
            hardwareDecoderExists = !software || BoxDecoders.hasHardware(mime),
            rare = rare,
            profileListed = rare?.let { BoxDecoders.listsProfile(mime, it.androidProfile) } ?: true
        )
    ) {
        SoftwareDecodeCheck.NeverDecoded.Software -> boxSoftwareCard(context, format, null, source, fromWatchdog = true)
        SoftwareDecodeCheck.NeverDecoded.Profile -> boxCannotDecodeCard(
            context, format, source, fromWatchdog = true, proven = DecodeProof.forFormat(format, arcConvertsVideo())
        )
        null -> boxCannotDecodeCard(context, format, source, fromWatchdog = true)
    }
}

/** A torrent that sends nothing, has almost no seeds, or sends half of what the film needs or less. */
private fun PlayerRuntimeController.torrentCheckCard(nowMs: Long, fromWatchdog: Boolean): PlayerErrorCard? {
    val player = _exoPlayer
    val ahead = player?.let { (it.bufferedPosition - it.currentPosition).coerceAtLeast(0L) } ?: 0L
    val samples = torrentSwarm.recent()
    val progress = _uiState.value.torrentTotalProgress
    TorrentSwarmCheck.dead(samples, nowMs, progress, ahead)?.let { return torrentDeadCard(context, it, fromWatchdog) }
    val duration = player?.duration?.takeIf { it != C.TIME_UNSET && it > 0L }
    val size = currentVideoSize ?: PlaybackByteCounter.contentLengthFor(currentStreamUrl)
    val filmRate = TorrentSwarmCheck.filmBitsPerSecond(size, duration, expectedRuntimeMinutes) ?: return null
    TorrentSwarmCheck.thin(samples, nowMs, filmRate, progress, ahead)?.let { return thinSwarmCard(context, it) }
    return TorrentSwarmCheck.slow(samples, nowMs, filmRate, progress, ahead)
        ?.let { torrentSlowCard(context, it, filmRate, fromWatchdog) }
}

/** Playback that keeps stopping to buffer while the film arrives at half of what it needs or less. */
private fun PlayerRuntimeController.slowDeliveryCheckCard(nowMs: Long): PlayerErrorCard? {
    if (!hasRenderedFirstFrame || isTorrentStream || _uiState.value.error != null) return null
    if (PlayerMediaSourceFactory.isLoopbackUrl(currentStreamUrl)) return null
    val player = _exoPlayer ?: return null
    val buffering = player.playbackState == Player.STATE_BUFFERING && player.isLoading
    val delivery = rebufferDelivery.measured(nowMs, PlaybackByteCounter.mediaBytesFor(currentStreamUrl), ArcTraffic.rxBytes())
    val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0L }
    val size = currentVideoSize ?: PlaybackByteCounter.contentLengthFor(currentStreamUrl)
    val filmRate = TorrentSwarmCheck.filmBitsPerSecond(size, duration, expectedRuntimeMinutes) ?: return null
    if (!SlowDeliveryCheck.slow(delivery, filmRate, rebufferCount, buffering)) return null
    val measured = delivery ?: return null
    val card = slowDeliveryCard(context, measured.bitsPerSecond, filmRate, reportSourceLine(), (measured.ms / 1_000L).toInt())
    return slowEverywhereOr(card, measured.bitsPerSecond, filmRate, SlowSourcesSeen.lineWasPlayers(measured.bytes, measured.arcBytes))
}

/** Arc turns Dolby Vision into another form itself on these paths, so a decoder's "no" is about Arc's output. */
internal fun PlayerRuntimeController.arcConvertsVideo(): Boolean =
    forceDv7ToHevc || isMapDv7ToHevcActiveForCurrentPlayback || isManualDv81Mode2ActiveForCurrentPlayback ||
        isExperimentalDv7ToDv81ActiveForCurrentPlayback

/** Software decoding, on a box with no chip for this video, that drops a fifth of the frames or more. */
private fun PlayerRuntimeController.softwareDecodeCheckCard(): PlayerErrorCard? {
    if (!hasRenderedFirstFrame || _uiState.value.error != null) return null
    if (isUsingMpvEngine()) return mpvSoftwareDecodeCheckCard()
    val player = _exoPlayer ?: return null
    if (!SoftwareDecodeCheck.isSoftware(playbackAnalyticsDiagnostics.activeVideoDecoder)) return null
    val format = player.videoFormat ?: return null
    val counters = player.videoDecoderCounters ?: return null
    counters.ensureUpdated()
    val percent = SoftwareDecodeCheck.droppedPercent(counters.renderedOutputBufferCount, counters.droppedBufferCount)
    if (!SoftwareDecodeCheck.tooSlow(true, BoxDecoders.hasHardware(format.sampleMimeType), percent)) return null
    return boxSoftwareCard(context, format, percent, reportSourceLine(), fromWatchdog = false)
}

/** The same for a film Arc gave to MPV's software decoder because the box's chip can't take its video. */
private fun PlayerRuntimeController.mpvSoftwareDecodeCheckCard(): PlayerErrorCard? {
    if (currentStreamUrl !in mpvSoftwareDecodeStreamUrls) return null
    val format = mpvSoftwareDecodeFormat ?: return null
    val fps = mpvView?.frameTiming()?.containerFps ?: _uiState.value.detectedFrameRate.toDouble()
    val percent = mpvDropMeter.droppedPercent(currentStreamUrl, fps)
    if (!SoftwareDecodeCheck.tooSlow(software = true, hardwareDecoderExists = false, droppedPercent = percent)) return null
    return boxSoftwareCard(context, format, percent, reportSourceLine(), fromWatchdog = false)
}

/**
 * The check for a report while the player waits with no card on screen: a server that stopped taking connections,
 * or servers that keep answering with a server error, since the start or since playing stopped to buffer.
 */
internal fun PlayerRuntimeController.stallCheckCard(nowMs: Long = SystemClock.elapsedRealtime()): PlayerErrorCard? {
    val player = _exoPlayer ?: return null
    val waiting = _uiState.value.error != null || player.playbackState == Player.STATE_BUFFERING
    val sinceMs = if (hasRenderedFirstFrame) rebufferStartedAtMs else PlaybackConnectionEvents.sessionStartMs
    val unreachable = sinceMs > 0L && PlaybackConnectionEvents.connects.unreachableSince(sinceMs)
    if (PlayerErrorCauses.stallIsUnreachable(waiting, sinceMs, nowMs, unreachable)) {
        return withSendRule(unreachableServerCard(context, reportSourceLine(), fromWatchdog = false))
    }
    val serverError = if (sinceMs > 0L) PlaybackConnectionEvents.connects.serverErrorSince(sinceMs) else null
    if (!PlayerErrorCauses.stallIsServerError(waiting, sinceMs, nowMs, serverError)) return null
    val card = httpErrorCard(context, serverError ?: return null, reportSourceLine()) ?: return null
    return withSendRule(card)
}

/**
 * A report with no card on screen, when Arc's own numbers point outside Arc: a torrent that sends nothing or too
 * little, a film that arrives too slowly, software decoding that can't keep up, or a screen with no rate for the film.
 */
internal fun PlayerRuntimeController.foundCheckCard(nowMs: Long = SystemClock.elapsedRealtime()): PlayerErrorCard? {
    val card = (if (isTorrentStream) torrentCheckCard(nowMs, fromWatchdog = false) else null)
        ?: slowDeliveryCheckCard(nowMs)
        ?: softwareDecodeCheckCard()
        ?: screenRateCheckCard()
        ?: wrongLengthCheckCard()
        ?: return null
    val player = _exoPlayer
    val stopped = ReportOpenCheck.playbackStopped(
        firstFrameShown = hasRenderedFirstFrame,
        errorShown = _uiState.value.error != null,
        bufferingNow = player?.playbackState == Player.STATE_BUFFERING
    )
    return if (stopped) withSendRule(card) else card
}

/** An episode whose file runs far longer than the episode should: likely another title from the source. */
private fun PlayerRuntimeController.wrongLengthCheckCard(): PlayerErrorCard? {
    if (!hasRenderedFirstFrame || _uiState.value.error != null) return null
    if (!isEpisode(contentType, currentSeason, currentEpisode)) return null
    val expectedMs = expectedRuntimeMinutes?.takeIf { it > 0 }?.let { it * 60_000L } ?: return null
    val durationMs = currentPlaybackDurationMs().takeIf { it > 0L } ?: lastKnownDuration.takeIf { it > 0L } ?: return null
    if (!com.nuvio.tv.core.player.PlaceholderStreamPolicy.isFarLongerThanEpisode(durationMs, expectedMs)) return null
    return wrongLengthCard(context, durationMs / 60_000L, expectedMs / 60_000L, reportSourceLine())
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
    _uiState.update { it.copy(error = null, errorCard = null, errorCardBeforeSources = card, errorBeforeSources = null) }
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
internal fun PlayerUiState.startupWatchdogMayWrite(): Boolean = error == null && !errorWaitsBehindSources

/** A new stream start ends the wait behind the source list: the held card belongs to the stream that failed. */
internal fun PlayerUiState.withHeldErrorCardDropped(): PlayerUiState =
    if (!errorWaitsBehindSources) this else copy(errorCardBeforeSources = null, errorBeforeSources = null)

/** The held card comes back over an empty screen or a start-up watchdog message; any other error stays. */
internal fun PlayerUiState.withHeldErrorCardRestored(errorFromWatchdog: Boolean): PlayerUiState {
    if (!errorWaitsBehindSources) return this
    val held = errorCardBeforeSources
    return if (error == null || errorFromWatchdog) {
        copy(error = held?.message ?: errorBeforeSources, errorCard = held, errorCardBeforeSources = null, errorBeforeSources = null)
    } else {
        copy(errorCardBeforeSources = null, errorBeforeSources = null)
    }
}
