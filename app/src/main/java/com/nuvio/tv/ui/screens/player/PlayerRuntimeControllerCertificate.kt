package com.nuvio.tv.ui.screens.player

import android.util.Log
import androidx.media3.common.PlaybackException
import com.nuvio.tv.R
import com.nuvio.tv.core.network.AllowedStreamCertificate
import com.nuvio.tv.core.network.CertificateProblem
import com.nuvio.tv.core.network.StreamCertificateException
import com.nuvio.tv.core.network.StreamTrust
import com.nuvio.tv.core.network.findStreamCertificateFault
import com.nuvio.tv.core.network.plainName
import com.nuvio.tv.data.repository.PlaybackIssueErrorInput
import com.nuvio.tv.domain.model.ProxyHeaders
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBehaviorHints
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** False when [error] isn't about a certificate Arc refused: a lost connection goes its usual way. */
internal fun PlayerRuntimeController.handleCertificateError(error: Throwable?): Boolean {
    onCertificateRefused(findStreamCertificateFault(error) ?: return false)
    return true
}

private fun PlayerRuntimeController.onCertificateRefused(fault: StreamCertificateException) {
    val facts = fault.facts
    val step = CertificateRule.step(
        canAsk = facts != null,
        clockWrong = fault.clockWrong,
        allowedMeanwhile = facts != null && StreamTrust.allowed?.allows(facts.fingerprint, facts.site) == true,
        inBackground = isInBackground,
        // A remembered link is the source the viewer had, not one Arc picked now.
        chosenByArc = ProviderNoticeMoveOn.chosenByArc(
            deadSourceFailoverCount, currentStreamUrl, autoSelectedSourceUrl.takeUnless { it == linkCacheSourceUrl }
        ),
        pictureShown = hasRenderedFirstFrame,
        declined = facts != null && facts.key in declinedCertificates
    )
    logCertificate("problem=${fault.problem.plainName} step=${step.name.lowercase()}")
    val refused = facts?.let {
        CertificateRefusedSource(
            question = CertificateQuestion(fault.problem, it, currentAddonName, beforePicture = !hasRenderedFirstFrame),
            title = currentSourceRequestKey(),
            url = currentStreamUrl,
            stream = refusedStream()
        )
    }
    when (step) {
        CertificateStep.TRY_AGAIN -> scope.launch { startAgainAfterCertificate() }
        CertificateStep.WAIT -> {
            // The rebuild on return meets the same certificate, with the viewer there.
            backgroundCrashSavedPositionMs = if (_uiState.value.isLive) 0L else certificateStopPositionMs()
            pendingBackgroundCrashRecovery = true
            errorRetryJob?.cancel()
            errorRetryJob = scope.launch { releasePlayer(flushPlaybackState = false) }
        }
        CertificateStep.WRONG_CLOCK -> showCertificateCard(wrongClockCard())
        CertificateStep.NEXT_SOURCE -> {
            if (!fault.clockWrong && certificateRefusedFirst?.title != currentSourceRequestKey()) certificateRefusedFirst = refused
            val card = if (fault.clockWrong) wrongClockCard() else certificateCard(fault.problem)
            holdFailoverCard(card, card.message)
            if (!advanceToNextLiveSource(card.message)) {
                heldFailoverCard = null
                showCertificateCard(card, certificateQuestionAtEnd())
            }
        }
        CertificateStep.ASK -> {
            certificateAsked = refused
            showCertificateCard(certificateCard(fault.problem), refused?.question)
        }
        CertificateStep.CARD -> showCertificateCard(certificateCard(fault.problem))
    }
}

/** For the error screen a search ends on: the first source a certificate stopped, if the viewer started the title. */
internal fun PlayerRuntimeController.certificateQuestionAtEnd(): CertificateQuestion? {
    val refused = certificateRefusedFirst ?: return null
    if (!CertificateRule.asksAtEnd(
            startedByViewer = !currentEpisodeAutoPlayed,
            sameTitle = refused.title != null && refused.title == currentSourceRequestKey(),
            declined = refused.question.facts.key in declinedCertificates
        )
    ) return null
    certificateAsked = refused
    return refused.question
}

/** An answer to any other than the open question is dropped: the PIN for it may have taken its time. */
internal fun PlayerRuntimeController.answerCertificateQuestion(question: CertificateQuestion, playAnyway: Boolean) {
    if (_uiState.value.run { certificateQuestion.matching(error) } !== question) return
    val source = certificateAsked ?: return
    if (certificateAnswerJob?.isActive == true) return
    logCertificate("answer=${if (playAnyway) "play" else "declined"}")
    if (!playAnyway) {
        declinedCertificates += question.facts.key
        _uiState.update { it.copy(certificateQuestion = null) }
        return
    }
    certificateAnswerJob = scope.launch {
        StreamTrust.allowed?.allow(
            AllowedStreamCertificate(
                fingerprint = question.facts.fingerprint,
                label = question.sourceName?.takeIf { it.isNotBlank() } ?: question.facts.site,
                site = question.facts.site,
                problem = question.problem,
                allowedAtMs = System.currentTimeMillis(),
                validUntilMs = question.facts.validUntilMs
            )
        )
        if (_uiState.value.certificateQuestion !== question || certificateAsked !== source) return@launch
        certificateAsked = null
        certificateRefusedFirst = null
        allowedServerUrls += source.url
        noLongerDead(source)
        if (source.url == currentStreamUrl) {
            startAgainAfterCertificate()
        } else {
            _uiState.update { it.copy(error = null, errorCard = null, certificateQuestion = null) }
            switchToSourceStream(source.stream)
        }
    }
}

/**
 * True while Arc finds out whether the certificate stopped Libmpv; [otherwise] runs when it was something else. An
 * allowed server plays in the main player, because Libmpv can only be told to accept every certificate or none.
 */
internal fun PlayerRuntimeController.checksCertificateAfterMpvFailure(otherwise: () -> Unit): Boolean {
    val url = currentStreamUrl
    if (mpvCertificateLookedAtUrl == url) {
        mpvCertificateLookedAtUrl = null
        return false
    }
    if (!CertificateSecondLook.isSecureConnectionFailure(mpvLastErrorLogLine)) return false
    val request = PlayerPlaybackNetworking.prewarmRequest(url, currentHeaders) ?: return false
    scope.launch {
        val answer = withContext(Dispatchers.IO) { CertificateSecondLook.ask(request) }
        if (currentStreamUrl != url || !isUsingMpvEngine() || isReleasingPlayer || _uiState.value.error != null) return@launch
        when (answer) {
            is OwnCertificateAnswer.Refused -> onCertificateRefused(answer.fault)
            OwnCertificateAnswer.AllowedByViewer ->
                if (allowedServerUrls.add(url)) {
                    logCertificate("allowed server, main player instead of Libmpv")
                    startAgainAfterCertificate()
                } else {
                    logCertificate("allowed server, file needs Libmpv")
                    showCertificateCard(needsLibmpvCard())
                }
            OwnCertificateAnswer.NotTheReason -> {
                mpvCertificateLookedAtUrl = url
                mpvErrorRecoveryArmed = false
                otherwise()
                mpvCertificateLookedAtUrl = null
            }
        }
    }
    return true
}

/**
 * True when [url] has to start in the main player: its server is right only because the viewer said so. What Arc's own
 * connections have shown so far decides; for a server not seen yet, Libmpv's failure still does.
 */
internal fun PlayerRuntimeController.allowedServerNeedsMainPlayer(
    url: String,
    needsAnswer: (String) -> Boolean = StreamTrust::needsAnswer
): Boolean {
    if (url in mpvFormatFallbackStreamUrls) return false
    val address = url.toHttpUrlOrNull()
    if (address != null && address.isHttps && needsAnswer(address.host)) allowedServerUrls += url
    return url in allowedServerUrls
}

private fun PlayerRuntimeController.startAgainAfterCertificate() {
    val position = certificateStopPositionMs()
    if (position > 0L) _uiState.update { it.copy(pendingSeekPosition = position) }
    onEvent(PlayerEvent.OnRetry)
}

/** Libmpv has no position before its first picture, so the one its start asked for counts, or a later jump by the viewer. */
private fun PlayerRuntimeController.certificateStopPositionMs(): Long =
    if (isUsingMpvEngine() && !hasRenderedFirstFrame) _uiState.value.pendingSeekPosition ?: mpvFailedStartPositionMs()
    else currentPlaybackPositionMs()?.coerceAtLeast(0L) ?: 0L

private fun PlayerRuntimeController.showCertificateCard(card: PlayerErrorCard, question: CertificateQuestion? = null) {
    finishLoadingDiagnostics("certificate_error")
    cancelNextEpisodeAutoPlayOnFatalError()
    cancelStartupWatchdog()
    errorRetryJob?.cancel()
    lastPlaybackIssueError = PlaybackIssueErrorInput(
        displayMessage = card.message,
        errorCode = PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        errorCodeName = "CERTIFICATE",
        exceptionClass = StreamCertificateException::class.java.name,
        causeClass = null,
        causeMessage = null,
        httpStatus = null
    )
    val shown = withSendRule(card)
    _uiState.update {
        it.copy(
            error = card.message,
            errorCard = shown,
            canPlayWithoutAudio = false,
            showSwitchToMpvErrorAction = false,
            isBuffering = false,
            showLoadingOverlay = false,
            showPauseOverlay = false,
            loadingIssueReportVisible = false,
            loadingIssueElapsedMs = 0L,
            playbackEnded = false,
            postPlayMode = null
        ).withCertificateQuestion(question)
    }
}

private fun PlayerRuntimeController.certificateCard(problem: CertificateProblem): PlayerErrorCard = PlayerErrorCard(
    cause = PlayerErrorCause.Certificate,
    title = context.getString(R.string.certificate_card_title),
    message = context.getString(
        when (problem) {
            CertificateProblem.EXPIRED -> R.string.certificate_card_expired
            CertificateProblem.NAME_MISMATCH -> R.string.certificate_card_other_name
            CertificateProblem.UNTRUSTED -> R.string.certificate_card_unknown_issuer
        }
    ),
    facts = PlayerErrorCauses.factsLine(reportSourceLine())
)

private fun PlayerRuntimeController.wrongClockCard(): PlayerErrorCard = PlayerErrorCard(
    cause = PlayerErrorCause.BoxClock,
    title = context.getString(R.string.certificate_card_clock_title),
    message = context.getString(R.string.certificate_card_clock, DateFormat.getDateInstance(DateFormat.LONG).format(Date())),
    facts = null
)

private fun PlayerRuntimeController.needsLibmpvCard(): PlayerErrorCard = PlayerErrorCard(
    cause = PlayerErrorCause.Certificate,
    title = context.getString(R.string.certificate_card_title),
    message = context.getString(R.string.certificate_card_needs_libmpv),
    facts = PlayerErrorCauses.factsLine(reportSourceLine())
)

private fun PlayerRuntimeController.refusedStream(): Stream {
    val state = _uiState.value
    state.sourceAllStreams.firstOrNull { it.getStreamUrl() == currentStreamUrl }?.let { return it }
    return Stream(
        name = state.currentStreamName,
        title = null,
        description = state.currentStreamDescription,
        url = currentStreamUrl,
        ytId = null,
        infoHash = state.currentStreamInfoHash,
        fileIdx = state.currentStreamFileIdx,
        externalUrl = null,
        behaviorHints = StreamBehaviorHints(
            notWebReady = null,
            bingeGroup = currentStreamBingeGroup,
            countryWhitelist = null,
            proxyHeaders = ProxyHeaders(request = currentHeaders, response = null),
            videoHash = currentVideoHash,
            videoSize = currentVideoSize,
            filename = currentFilename
        ),
        addonName = currentAddonName.orEmpty(),
        addonLogo = currentAddonLogo
    )
}

/** The source list greys out a source that failed; an allowed one is as good as the others again. */
private fun PlayerRuntimeController.noLongerDead(source: CertificateRefusedSource) {
    val entries = _uiState.value.sourceAllStreams.filter {
        it.addonName == source.stream.addonName && it.name == source.stream.name && it.description == source.stream.description
    }
    val keys = entries.mapNotNull(SourceFailoverSelection::failoverKey) + source.url
    if (deadSourceStreamUrls.removeAll(keys.toSet())) {
        _uiState.update { it.copy(deadSourceStreamUrls = deadSourceStreamUrls.toSet()) }
    }
}

private fun PlayerRuntimeController.logCertificate(what: String) {
    val line = "CERTIFICATE $what"
    Log.i(PlayerRuntimeController.TAG, line)
    playbackAnalyticsDiagnostics.recordRawEventLine(line)
}
