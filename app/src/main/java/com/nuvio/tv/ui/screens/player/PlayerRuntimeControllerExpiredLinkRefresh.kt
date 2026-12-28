package com.nuvio.tv.ui.screens.player

import android.os.SystemClock
import android.util.Log
import androidx.media3.common.PlaybackException
import com.nuvio.tv.core.debrid.DirectDebridPlayableResult
import com.nuvio.tv.domain.model.Stream
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val CACHED_LINK_REFRESH_POLL_COUNT = 30
private const val CACHED_LINK_REFRESH_POLL_INTERVAL_MS = 500L

/** Waits between asking a refused link again, when its add-on has no other address for the file. */
private val REFUSED_LINK_ASK_AGAIN_MS = listOf(2_000L, 3_000L, 5_000L)

/** A proxy add-on's address never changes, so a later refusal of the same one is a new case after this long. */
internal const val LINK_REFRESH_AGAIN_MS = 10L * 60L * 1_000L

/** What is known about the source behind a saved link, used to find it again among fresh streams. */
internal data class CachedSourceIdentity(
    val addonName: String?,
    val streamName: String?,
    val infoHash: String?,
    val filename: String?,
    val bingeGroup: String?,
    val fileIdx: Int? = null,
    val videoSize: Long? = null,
    val description: String? = null
)

/**
 * Fetches the playing source again from its add-on (re-resolving debrid) and continues from the
 * saved position when its link has likely expired:
 * - a link reopened from the reuse-last-link cache, which may have expired since it was saved;
 * - a link with expiring credentials in its URL, which may already be stale when picked from
 *   cached results or may expire during playback.
 * - a link that had been sending the film and is refused after a long pause or while it plays ([refusedAfterPlaying]).
 *   The link itself is asked again first: a proxy add-on's address stays the same while the debrid link behind it is
 *   new at each opening.
 * Only the same file is ever started ([isSameFile]). Without it the card for the refusal shows.
 * Each failed URL is refreshed at most once; one that was refused after playing again [LINK_REFRESH_AGAIN_MS] later.
 *
 * Returns `true` when a refresh was started and the error must not be shown yet.
 */
internal fun PlayerRuntimeController.tryRefreshExpiredLinkAfterError(
    errorMessage: String,
    linkError: Boolean,
    refusedAfterPlaying: Boolean = false
): Boolean {
    val failedUrl = currentStreamUrl
    val nowMs = SystemClock.elapsedRealtime()
    val attemptedUrl = linkRefreshAttemptedUrl.takeUnless { refusedAfterPlaying && nowMs - linkRefreshAttemptedAtMs >= LINK_REFRESH_AGAIN_MS }
    if (!expiredLinkRefreshApplies(failedUrl, linkCacheSourceUrl, attemptedUrl, linkError, refusedAfterPlaying)) {
        return false
    }
    if (!hasRenderedFirstFrame && freshLinkForReusedLinkTried) return false
    linkRefreshAttemptedUrl = failedUrl
    linkRefreshAttemptedAtMs = nowMs
    linkCacheSourceUrl = null

    val state = _uiState.value
    val expected = CachedSourceIdentity(
        addonName = currentAddonName,
        streamName = state.currentStreamName ?: streamName,
        infoHash = state.currentStreamInfoHash ?: navigationArgs.infoHash,
        filename = currentFilename,
        bingeGroup = currentStreamBingeGroup,
        fileIdx = state.currentStreamFileIdx,
        videoSize = currentVideoSize,
        description = currentStreamDescription
    )
    val headers = currentHeaders.toMap()
    val fileLength = PlaybackByteCounter.contentLengthFor(failedUrl)
    val season = currentSeason
    val episode = currentEpisode
    val savedPosition = currentPlaybackPositionMs()?.takeIf { it > 0L } ?: 0L
    Log.i(PlayerRuntimeController.TAG, "Link likely expired, fetching the source again from ${expected.addonName}")

    errorRetryJob?.cancel()
    errorRetryJob = scope.launch {
        showRecoveryOverlay()
        if (refusedAfterPlaying && openedAgainWhenAnswering(failedUrl, headers, fileLength, savedPosition)) return@launch
        streamCacheKey?.let { streamLinkCacheDataStore.remove(it) }
        loadSourceStreams(forceRefresh = true)

        var candidate: Stream? = null
        var polls = 0
        while (polls < CACHED_LINK_REFRESH_POLL_COUNT) {
            val sources = _uiState.value
            candidate = findCachedSourceRefreshCandidate(sources.sourceAllStreams, failedUrl, expected)
            if (candidate != null || (!sources.isLoadingSourceStreams && sources.sourceAllStreams.isNotEmpty())) break
            delay(CACHED_LINK_REFRESH_POLL_INTERVAL_MS)
            polls++
        }

        val refreshed = candidate?.let { found ->
            // Debrid links are always requested anew; a prepared or in-memory one may be the expired link.
            val unresolved = if (found.debridResolved) {
                found.copy(url = null, externalUrl = null, debridResolved = false)
            } else {
                found
            }
            val result = directDebridResolver.resolveToPlayableStream(
                stream = unresolved,
                season = season,
                episode = episode,
                forceRefresh = true
            )
            (result as? DirectDebridPlayableResult.Success)?.stream
        }?.takeIf { stream ->
            val url = stream.getStreamUrl()
            !url.isNullOrBlank() && url != failedUrl
        }

        if (refreshed == null) {
            if (refusedAfterPlaying) {
                for (waitMs in REFUSED_LINK_ASK_AGAIN_MS) {
                    delay(waitMs)
                    if (openedAgainWhenAnswering(failedUrl, headers, fileLength, savedPosition)) return@launch
                }
            }
            Log.w(PlayerRuntimeController.TAG, "No fresh link was found for the failed source")
            if (refusedAfterPlaying || !advanceToNextLiveSource(errorMessage)) surfaceSourceFailoverError(errorMessage)
            return@launch
        }
        val wasAutoSelected = failedUrl == autoSelectedSourceUrl
        if (savedPosition > 0L) _uiState.update { it.copy(pendingSeekPosition = savedPosition) }
        // Saves the fresh link for reuse and resumes from the saved position.
        switchToSourceStream(refreshed, automatic = true)
        if (refusedAfterPlaying) freshLinkForReusedLinkTried = true
        if (wasAutoSelected) autoSelectedSourceUrl = currentStreamUrl
    }
    return true
}

/** Goes on with the playing link from [positionMs] when it sends the same file again; false when it still refuses. */
private suspend fun PlayerRuntimeController.openedAgainWhenAnswering(
    url: String,
    headers: Map<String, String>,
    fileLength: Long?,
    positionMs: Long
): Boolean {
    if (!PlayerMediaSourceFactory.linkAnswers(url, headers, fileLength) || currentStreamUrl != url) return false
    Log.i(PlayerRuntimeController.TAG, "The refused link answers again; the same file goes on")
    errorRetryJob = null
    // Should it be refused at once again, the film must not go on from another entry of the list.
    freshLinkForReusedLinkTried = true
    if (isUsingMpvEngine()) reopenMpvAt(positionMs) else scheduleOwnedPlaybackRecovery(positionMs, 0L)
    return true
}

/**
 * Only a refused or dead link is fetched again; a decoder or renderer failure keeps the usual recovery order.
 * [linkError] comes from [ReusedLinkRefresh.isLinkError].
 */
internal fun expiredLinkRefreshApplies(
    failedUrl: String,
    linkCacheSourceUrl: String?,
    attemptedUrl: String?,
    linkError: Boolean,
    refusedAfterPlaying: Boolean = false
): Boolean {
    if (!linkError) return false
    if (failedUrl.isBlank() || failedUrl.startsWith("torrent://")) return false
    if (failedUrl == attemptedUrl) return false
    return refusedAfterPlaying || failedUrl == linkCacheSourceUrl || failedUrl.hasLikelyExpiringPlaybackCredentials()
}

/**
 * A link that had been sending the film is refused, after a long pause or while it plays: its source is asked for a
 * fresh link once and the film goes on from where it stopped. Media server, live and torrent streams never carry
 * this evidence.
 */
internal fun PlayerRuntimeController.tryFreshLinkAfterRefusal(error: PlaybackException, detailedError: String): Boolean {
    val status = error.findInvalidResponseCodeException()?.responseCode
    val evidence = refusalEvidence()
    val reason = when {
        pausedLinkRefreshApplies(status, evidence, hasRenderedFirstFrame) -> "paused_run_out"
        playingLinkRefreshApplies(status, evidence, hasRenderedFirstFrame) -> "refused_while_playing"
        else -> return false
    }
    val started = tryRefreshExpiredLinkAfterError(detailedError, linkError = true, refusedAfterPlaying = true)
    if (started) queuePlaybackRawEventLine("LINK_REFRESH reason=$reason status=$status")
    return started
}

internal fun pausedLinkRefreshApplies(httpStatus: Int?, evidence: RefusalEvidence, firstPictureShown: Boolean): Boolean =
    firstPictureShown && httpStatus != null && PlayerErrorCauses.ranOutInPause(httpStatus, evidence)

/** A link that had been sending the film and is refused while it plays, with no long pause before. */
internal fun playingLinkRefreshApplies(httpStatus: Int?, evidence: RefusalEvidence, firstPictureShown: Boolean): Boolean =
    firstPictureShown && httpStatus != null && !evidence.ownAddress &&
        PlayerErrorCauses.ranOutWhilePlaying(httpStatus, evidence)

/**
 * Whether [stream] is the file that was playing: the same torrent and file in it, or the same file name and size. An
 * add-on that names neither the torrent nor the file is matched by its entry's whole text.
 */
internal fun isSameFile(stream: Stream, expected: CachedSourceIdentity): Boolean {
    val hash = stream.getEffectiveInfoHash()?.takeIf { it.isNotBlank() }
    val expectedHash = expected.infoHash?.takeIf { it.isNotBlank() }
    val listedName = stream.behaviorHints?.filename?.takeIf { it.isNotBlank() }
    val expectedName = expected.filename?.takeIf { it.isNotBlank() }
    val size = stream.behaviorHints?.videoSize?.takeIf { it > 0L }
    val expectedSize = expected.videoSize?.takeIf { it > 0L }
    val otherSize = size != null && expectedSize != null && size != expectedSize

    if (hash != null && expectedHash != null && hash.equals(expectedHash, ignoreCase = true)) {
        val fileIdx = stream.getEffectiveFileIdx()
        if (fileIdx != null && expected.fileIdx != null) return fileIdx == expected.fileIdx
        val otherName = listedName != null && expectedName != null && !listedName.equals(expectedName, ignoreCase = true)
        return !(otherName && otherSize)
    }
    if (listedName != null && expectedName != null) return listedName.equals(expectedName, ignoreCase = true) && !otherSize
    // Some add-ons end every address in the same name, such as video.mp4, so there the size has to agree as well.
    val addressName = stream.getStreamUrl()?.let(::streamFilenameFromUrl)
    if (addressName != null && addressName.equals(expectedName, ignoreCase = true) && size != null && size == expectedSize) return true
    if (hash != null && expectedHash != null) return false
    val text = expected.description?.takeIf { it.isNotBlank() } ?: return false
    return !otherSize && stream.description == text && (stream.name ?: stream.addonName) == expected.streamName
}

/** The playing file in the add-on's fresh list, with a new address or one that can be made; see [isSameFile]. */
internal fun findCachedSourceRefreshCandidate(
    streams: List<Stream>,
    failedUrl: String,
    expected: CachedSourceIdentity
): Stream? {
    val addonName = expected.addonName?.takeIf { it.isNotBlank() } ?: return null
    return streams
        .asSequence()
        .filter { it.addonName == addonName }
        .mapNotNull { stream ->
            val url = stream.getStreamUrl()
            val hasFreshUrl = !url.isNullOrBlank() && url != failedUrl
            val canResolve = stream.debridResolved ||
                (url.isNullOrBlank() && (stream.isDirectDebrid() || stream.needsLocalDebridResolve()))
            if (!hasFreshUrl && !canResolve) return@mapNotNull null
            if (!isSameFile(stream, expected)) return@mapNotNull null

            var score = 100
            if (!expected.infoHash.isNullOrBlank() &&
                stream.getEffectiveInfoHash().equals(expected.infoHash, ignoreCase = true)
            ) {
                score += 60
            }
            val name = stream.name?.takeIf { it.isNotBlank() } ?: stream.addonName
            if (!expected.streamName.isNullOrBlank() && name == expected.streamName) score += 40
            if (!expected.filename.isNullOrBlank() && stream.behaviorHints?.filename == expected.filename) score += 30
            if (!expected.bingeGroup.isNullOrBlank() && stream.behaviorHints?.bingeGroup == expected.bingeGroup) {
                score += 20
            }
            if (url?.hasLikelyExpiringPlaybackCredentials() == true) score += 5
            score to stream
        }
        .maxByOrNull { (score, _) -> score }
        ?.second
}
