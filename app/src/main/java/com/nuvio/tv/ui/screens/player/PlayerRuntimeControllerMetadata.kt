package com.nuvio.tv.ui.screens.player

import android.util.Log
import com.nuvio.tv.core.player.thumbnail.NextEpisodeThumbs
import com.nuvio.tv.core.util.isEpisodeFlaggedUnavailable
import com.nuvio.tv.core.player.thumbnail.SeekThumbMode
import com.nuvio.tv.core.player.thumbnail.SeekThumbnailPreferences
import com.nuvio.tv.core.player.thumbnail.ThumbSource
import com.nuvio.tv.R
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.player.PlayerSessionTracker
import com.nuvio.tv.core.player.thumbnail.isThumbnailSource
import com.nuvio.tv.data.local.AutoSkipSegmentType
import com.nuvio.tv.data.repository.SkipInterval
import com.nuvio.tv.data.repository.segmentCategory
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.resolveContentLanguage
import com.nuvio.tv.domain.model.normalizeLanguageCode
import com.nuvio.tv.data.local.AudioLanguageOption
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The player asks once more when a series comes back without its episode list, which Next episode needs. */
internal object MetaFetchRetry {
    val waitsMs = listOf(0L, 2_000L, 8_000L)

    /** An answer for a title the player has moved on from is dropped. */
    fun stillCurrent(id: String, type: String, contentId: String?, contentType: String?): Boolean =
        id == contentId && type == contentType

    fun again(result: NetworkResult<Meta>, type: String): Boolean = when (result) {
        is NetworkResult.Error ->
            result.code != NetworkResult.SOURCE_SUFFICIENT_CODE && result.code != NetworkResult.META_NOT_FOUND_CODE
        is NetworkResult.Success -> type.lowercase() in listOf("series", "tv") && result.data.videos.isEmpty()
        NetworkResult.Loading -> false
    }
}

internal fun PlayerRuntimeController.fetchMetaDetails(id: String?, type: String?) {
    if (id.isNullOrBlank() || type.isNullOrBlank()) return

    metaFetchJob = scope.launch {
        for ((attempt, wait) in MetaFetchRetry.waitsMs.withIndex()) {
            if (wait > 0L) delay(wait)
            if (!MetaFetchRetry.stillCurrent(id, type, contentId, contentType)) return@launch
            val result = metaRepository.getMetaFromAllAddons(type = type, id = id)
                .first { it !is NetworkResult.Loading }
            if (!MetaFetchRetry.stillCurrent(id, type, contentId, contentType)) return@launch
            if (result is NetworkResult.Success) applyMetaDetails(result.data)
            if (!MetaFetchRetry.again(result, type)) return@launch
            Log.w(PlayerRuntimeController.TAG, "Show details missing after try ${attempt + 1}; asking again")
        }
    }

    scope.launch {
        enrichDescriptionFromTmdb(id, type)
    }
}

internal fun PlayerRuntimeController.initializeCloudPlaybackSequence() {
    val playbackContext = cloudPlaybackContext ?: return
    metaVideos = playbackContext.asVideos()
    val currentFile = playbackContext.currentFile ?: return
    currentVideoId = playbackContext.videoId(currentFile)
    currentSeason = 1
    currentEpisode = playbackContext.currentIndex + 1
    currentEpisodeTitle = currentFile.name
    _uiState.update {
        it.copy(
            currentVideoId = currentVideoId,
            currentSeason = currentSeason,
            currentEpisode = currentEpisode,
            currentEpisodeTitle = currentEpisodeTitle
        )
    }
    recomputeNextEpisode(resetVisibility = false)
}

internal fun PlayerRuntimeController.applyMetaDetails(meta: Meta) {
    metaVideos = meta.videos
    metaGenres = meta.genres
    metaCountry = meta.country
    // Fill in content language from meta if not provided via navigation args.
    if (contentLanguage == null) {
        contentLanguage = meta.resolveContentLanguage()
    }
    val description = resolveDescription(meta)
    val episodeTitle = meta.videos.firstOrNull {
        it.id == currentVideoId || (it.season == currentSeason && it.episode == currentEpisode && currentSeason != null)
    }?.title?.takeIf(String::isNotBlank)
    if (episodeTitle != null) currentEpisodeTitle = episodeTitle

    recomputeNextEpisode(resetVisibility = false)
    _uiState.update { state ->
        state.copy(
            description = description ?: state.description,
            currentEpisodeTitle = episodeTitle ?: state.currentEpisodeTitle,
            releaseYear = if (contentType == "movie") playerMovieYear(meta.releaseInfo) ?: state.releaseYear else state.releaseYear,
            castMembers = if (meta.castMembers.isNotEmpty()) meta.castMembers else state.castMembers,
            isNextEpisodeMetadataResolved = true
        )
    }
}

internal fun PlayerRuntimeController.resolveDescription(meta: Meta): String? {
    val type = contentType
    if (type in listOf("series", "tv") && currentSeason != null && currentEpisode != null) {
        val episodeOverview = meta.videos.firstOrNull { video ->
            video.season == currentSeason && video.episode == currentEpisode
        }?.overview
        if (!episodeOverview.isNullOrBlank()) return episodeOverview
    }

    return meta.description
}

internal fun PlayerRuntimeController.updateEpisodeDescription() {
    val overview = metaVideos.firstOrNull { video ->
        video.season == currentSeason && video.episode == currentEpisode
    }?.overview

    // Always update description when switching episodes - clear stale description
    _uiState.update { it.copy(description = overview) }

    // Push episode metadata to the MediaSession so Google Home shows the new episode.
    updateMediaSessionMetadata()

    // Cloud library IDs belong to the provider, not TMDB.
    if (!contentType.equals("cloud", ignoreCase = true)) {
        scope.launch {
            enrichDescriptionFromTmdb(contentId, contentType)
        }
    }
}

private suspend fun PlayerRuntimeController.enrichDescriptionFromTmdb(id: String?, type: String?) {
    if (id.isNullOrBlank() || type.isNullOrBlank()) return
    val requestedVideoId = currentVideoId
    val season = currentSeason
    val episode = currentEpisode
    PlayerSessionTracker.settled.first { it }
    if (playerSession.isClosed) return
    val settings = tmdbSettingsDataStore.settings.first()
    if (!settings.enabled || !settings.useBasicInfo) return

    val tmdbId = runCatching { tmdbService.ensureTmdbId(id, type) }.getOrNull() ?: return
    val contentType = when (type.lowercase()) {
        "series", "tv" -> ContentType.SERIES
        else -> ContentType.MOVIE
    }
    val enrichment = runCatching {
        tmdbMetadataService.fetchEnrichment(
            tmdbId = tmdbId,
            contentType = contentType,
            language = settings.language
        )
    }.getOrNull() ?: return

    val isSeries = type.lowercase() in listOf("series", "tv")
    // For series, try to get episode-level overview and title from TMDB.
    val episodeEnrichment = if (isSeries && season != null && episode != null) {
        runCatching {
            tmdbMetadataService.fetchEpisodeEnrichment(
                tmdbId = tmdbId,
                seasonNumbers = listOf(season),
                language = settings.language
            )[season to episode]
        }.getOrNull()
    } else null

    // Requests may finish after the user moves to another episode or source.
    if (id != contentId || type != this.contentType || requestedVideoId != currentVideoId ||
        season != currentSeason || episode != currentEpisode) return

    if (!isSeries) {
        playerMovieYear(enrichment.releaseInfo)?.let { resolvedYear ->
            _uiState.update { it.copy(releaseYear = resolvedYear) }
        }
    }
    val tmdbDescription = episodeEnrichment?.overview ?: enrichment.description
    if (settings.useBasicInfo && !tmdbDescription.isNullOrBlank()) {
        _uiState.update { it.copy(description = tmdbDescription) }
    }

    // Enrich title from TMDB (localized).
    if (settings.useBasicInfo) {
        val tmdbTitle = enrichment.localizedTitle
        if (!tmdbTitle.isNullOrBlank()) {
            _uiState.update { it.copy(title = tmdbTitle) }
        }
    }

    // Enrich logo from TMDB if artwork is enabled.
    if (settings.useArtwork) {
        val tmdbLogo = enrichment.logo
        if (!tmdbLogo.isNullOrBlank()) {
            _uiState.update { it.copy(logo = tmdbLogo) }
        }
    }

    // Also enrich episode title from TMDB if available.
    if (settings.useBasicInfo) {
        val tmdbEpisodeTitle = episodeEnrichment?.title
        if (!tmdbEpisodeTitle.isNullOrBlank()) {
            currentEpisodeTitle = tmdbEpisodeTitle
            _uiState.update { it.copy(currentEpisodeTitle = tmdbEpisodeTitle) }
        }
    }

    // Enrich cast from TMDB if addon didn't provide any.
    if (settings.useBasicInfo && enrichment.castMembers.isNotEmpty()) {
        _uiState.update { state ->
            if (state.castMembers.isEmpty()) state.copy(castMembers = enrichment.castMembers)
            else state
        }
    }

    // Fill in content language from TMDB if still unknown, so "original
    // audio" can resolve correctly even when the addon meta lacks it.
    if (contentLanguage == null) {
        val tmdbLang = normalizeLanguageCode(enrichment.language)
        if (tmdbLang != null) {
            contentLanguage = tmdbLang
            val hasUserAudioSelection = persistedTrackPreference?.audio != null
            if (!hasUserAudioSelection) {
                val playerSettings = playerSettingsDataStore.playerSettings.first()
                if (playerSettings.preferredAudioLanguage == AudioLanguageOption.ORIGINAL) {
                    val resolved = resolvePreferredAudioLanguages(
                        preferredAudioLanguage = playerSettings.preferredAudioLanguage,
                        secondaryPreferredAudioLanguage = playerSettings.secondaryPreferredAudioLanguage,
                        deviceLanguages = resolveDeviceAudioLanguages(),
                        contentOriginalLanguage = tmdbLang
                    )
                    if (resolved.isNotEmpty()) {
                        _exoPlayer?.let { player ->
                            player.trackSelectionParameters = player.trackSelectionParameters
                                .buildUpon()
                                .setPreferredAudioLanguages(*resolved.toTypedArray())
                                .build()
                        }
                        if (isUsingMpvEngine()) {
                            mpvPreferredAudioLanguages = resolved
                            mpvView?.applyAudioLanguagePreferences(resolved)
                        }
                    }
                }
            }
        }
    }

    // Refresh MediaSession metadata with TMDB-enriched title / artwork.
    updateMediaSessionMetadata()
}

internal fun PlayerRuntimeController.recomputeNextEpisode(resetVisibility: Boolean) {
    if (episodeShufflePlayback.inMix(profileId, contentId, currentVideoId)) {
        nextEpisodeVideo = null
        val mixNext = mixNextEpisodeInfo()
        if (mixNext == null) clearNextEpisodeAndCancelPostPlay() else applyRecomputedNextEpisode(mixNext, resetVisibility)
        return
    }
    val normalizedType = contentType?.lowercase()
    if (normalizedType !in listOf("series", "tv", "other", "cloud")) {
        nextEpisodeVideo = null
        clearNextEpisodeAndCancelPostPlay()
        return
    }

    if (normalizedType == "other" || normalizedType == "cloud") {
        val currentId = currentVideoId
        val idx = if (currentId != null) metaVideos.indexOfFirst { it.id == currentId } else -1
        val resolvedNext = if (idx >= 0 && idx < metaVideos.size - 1) metaVideos[idx + 1] else null
        nextEpisodeVideo = resolvedNext
        if (resolvedNext == null) {
            clearNextEpisodeAndCancelPostPlay()
            return
        }
        val nextInfo = NextEpisodeInfo(
            videoId = resolvedNext.id,
            season = resolvedNext.season ?: 1,
            episode = resolvedNext.episode ?: (idx + 2),
            title = resolvedNext.title,
            thumbnail = resolvedNext.thumbnail,
            overview = resolvedNext.overview,
            released = resolvedNext.released,
            hasAired = true,
            unairedMessage = null,
            isOtherType = normalizedType == "other" || normalizedType == "cloud"
        )
        applyRecomputedNextEpisode(nextInfo, resetVisibility)
        return
    }

    val season = currentSeason
    val episode = currentEpisode
    if (season == null || episode == null) {
        nextEpisodeVideo = null
        clearNextEpisodeAndCancelPostPlay()
        return
    }

    val shuffleState = playbackShuffleState ?: run {
        clearNextEpisodeAndCancelPostPlay()
        return
    }
    val resolvedNext = episodeShufflePlayback.nextEpisode(
        profileId, contentId.orEmpty(), metaVideos, season, episode, shuffleState
    )

    nextEpisodeVideo = resolvedNext
    if (resolvedNext == null) {
        clearNextEpisodeAndCancelPostPlay()
        return
    }

    val hasAired = PlayerNextEpisodeRules.hasEpisodeAired(resolvedNext.released)
    val nextInfo = NextEpisodeInfo(
        videoId = resolvedNext.id,
        season = resolvedNext.season ?: return,
        episode = resolvedNext.episode ?: return,
        title = resolvedNext.title,
        thumbnail = resolvedNext.thumbnail,
        overview = resolvedNext.overview,
        released = resolvedNext.released,
        hasAired = hasAired,
        available = resolvedNext.available,
        unairedMessage = if (hasAired) {
            null
        } else {
            context.getString(com.nuvio.tv.R.string.next_episode_not_aired_yet)
        }
    )
    applyRecomputedNextEpisode(nextInfo, resetVisibility)
}

/** The mix's next pick as the player's next episode. It may belong to another show. */
private fun PlayerRuntimeController.mixNextEpisodeInfo(): NextEpisodeInfo? {
    val next = episodeShufflePlayback.mixUpNext(profileId, contentId, currentVideoId) ?: return null
    return NextEpisodeInfo(
        videoId = next.videoId,
        season = next.season ?: 0,
        episode = next.episode ?: 0,
        title = next.title,
        thumbnail = next.thumbnail,
        overview = null,
        released = null,
        hasAired = true,
        unairedMessage = null,
        mixName = next.mixName,
        showName = next.showName
    )
}

/** Inside a mix the card hands the next pick back to the mix page, which plays it. */
private fun PlayerRuntimeController.evaluateMixNextCard(positionMs: Long, durationMs: Long) {
    if (_uiState.value.nextEpisode == null) {
        val mixNext = mixNextEpisodeInfo() ?: return
        applyRecomputedNextEpisode(mixNext, resetVisibility = false)
    }
    val state = _uiState.value
    val next = state.nextEpisode ?: return
    val shouldShow = PlayerNextEpisodeRules.shouldShowNextEpisodeCard(
        positionMs = positionMs,
        durationMs = durationMs,
        skipIntervals = skipIntervals,
        thresholdMode = nextEpisodeThresholdModeSetting,
        thresholdPercent = nextEpisodeThresholdPercentSetting,
        thresholdMinutesBeforeEnd = nextEpisodeThresholdMinutesBeforeEndSetting
    )
    val mode = state.postPlayMode
    if (mode is PostPlayMode.AutoPlay) {
        val step = PlayerNextEpisodeRules.mixCardStep(
            inWindow = shouldShow,
            counting = mode.countdownSec != null,
            previousPositionMs = mixCardPositionMs,
            positionMs = positionMs
        )
        mixCardPositionMs = positionMs
        if (step != PlayerNextEpisodeRules.MixCardStep.KEEP) {
            nextEpisodeAutoPlayJob?.cancel()
            nextEpisodeAutoPlayJob = null
            val stays = if (step == PlayerNextEpisodeRules.MixCardStep.STOP_COUNTING) mode.copy(countdownSec = null) else null
            _uiState.update { it.copy(postPlayMode = stays) }
        }
        return
    }
    if (mode != null || state.postPlayDismissedForCurrentEpisode || state.playbackEnded || !shouldShow) return
    mixCardPositionMs = positionMs
    val startsByItself = episodeShufflePlayback.mixUpNext(profileId, contentId, currentVideoId)?.startsByItself == true
    if (!startsByItself) {
        _uiState.update { it.copy(postPlayMode = PostPlayMode.AutoPlay(nextEpisode = next)) }
        return
    }
    nextEpisodeAutoPlayJob?.cancel()
    nextEpisodeAutoPlayJob = scope.launch {
        PlayerNextEpisodeRules.countMixDown(
            seconds = MIX_NEXT_COUNTDOWN_SECONDS,
            running = { _uiState.value.run { isPlaying || playbackEnded } },
            onSecond = { left ->
                _uiState.update { it.copy(postPlayMode = PostPlayMode.AutoPlay(nextEpisode = next, countdownSec = left)) }
            }
        )
        playMixNext()
    }
}

internal fun PlayerRuntimeController.playMixNext(pressed: Boolean = false) {
    if (pressed) episodeShufflePlayback.pressedMixNext(profileId, contentId, currentVideoId)
    nextEpisodeAutoPlayJob?.cancel()
    nextEpisodeAutoPlayJob = null
    _uiState.update {
        it.copy(postPlayMode = null, postPlayDismissedForCurrentEpisode = true, pendingExitReason = PlayerExitReason.ScoutMixNext)
    }
}

private const val MIX_NEXT_COUNTDOWN_SECONDS = 8

private fun PlayerRuntimeController.clearNextEpisodeAndCancelPostPlay() {
    val mode = _uiState.value.postPlayMode
    if (mode != null) {
        resetPostPlayOverlayState(clearEpisode = true)
        return
    }
    _uiState.update {
        it.copy(
            nextEpisode = null,
            postPlayDismissedForCurrentEpisode = false,
        )
    }
}

private fun PlayerRuntimeController.applyRecomputedNextEpisode(
    nextInfo: NextEpisodeInfo,
    resetVisibility: Boolean,
) {
    val previousState = _uiState.value
    val previousNextEpisode = previousState.nextEpisode
    val previousMode = previousState.postPlayMode
    if (previousMode is PostPlayMode.StillWatching &&
        previousNextEpisode != null &&
        previousNextEpisode.videoId != nextInfo.videoId
    ) {
        resetPostPlayOverlayState(clearEpisode = true)
        return
    }
    _uiState.update { state ->
        val sameEpisode = state.nextEpisode?.videoId == nextInfo.videoId
        val shouldResetVisibility = resetVisibility || !sameEpisode
        val updatedMode = if (shouldResetVisibility) {
            null
        } else {
            state.postPlayMode?.copyWithNextEpisode(nextInfo)
        }
        state.copy(
            nextEpisode = nextInfo,
            postPlayMode = updatedMode,
            postPlayDismissedForCurrentEpisode =
                if (shouldResetVisibility && !state.postPlayDismissedForCurrentEpisode) false
                else state.postPlayDismissedForCurrentEpisode,
        )
    }
}

internal fun PlayerRuntimeController.resetPostPlayOverlayState(clearEpisode: Boolean = false) {
    nextEpisodeAutoPlayJob?.cancel()
    nextEpisodeAutoPlayJob = null
    stillWatchingPromptJob?.cancel()
    stillWatchingPromptJob = null
    _uiState.update { state ->
        state.copy(
            nextEpisode = if (clearEpisode) null else state.nextEpisode,
            postPlayMode = null,
            postPlayDismissedForCurrentEpisode = false,
        )
    }
    if (clearEpisode) {
        nextEpisodeVideo = null
    }
}

/**
 * Binge lookahead: start the next episode's scrape before it is pressed.
 * Called from [evaluatePostPlayOverlayVisibility] on every progress tick.
 *
 * The trigger is near the end of the episode because StreamPrefetchCache
 * entries expire after five minutes. Firing six minutes out means the first
 * entry expires with about a minute left and the next tick re-fires it
 * ([StreamPrefetchCache.prefetch] no-ops on a fresh or in-flight key), so the
 * second entry is still fresh on the post-play card. Two scrape cycles per
 * episode.
 *
 * Only metadata is listed and ranked; provider resolution and media access
 * wait for selection.
 */
internal fun PlayerRuntimeController.maybePrefetchNextEpisodeForBinge(
    positionMs: Long,
    durationMs: Long
) {
    if (!hasRenderedFirstFrame) return
    val type = contentType ?: return
    val nextVideo = nextEpisodeVideo ?: return
    if (_uiState.value.nextEpisode?.hasAired != true) return

    val effectiveDuration = durationMs.takeIf { it > 0L } ?: lastKnownDuration
    if (effectiveDuration <= 0L) return
    val remainingMs = effectiveDuration - positionMs
    if (remainingMs <= 0L || remainingMs > BINGE_LOOKAHEAD_TRIGGER_MS) return

    com.nuvio.tv.core.stream.StreamPrefetchCache.prefetch(
        repository = streamRepository,
        type = type,
        videoId = nextVideo.id,
        season = nextVideo.season,
        episode = nextVideo.episode,
        source = "binge_lookahead",
        background = true,
        rank = { groups ->
            // Mirror what the press SETTLES on, which is not its first
            // attempt. PlayerRuntimeControllerStreams tries
            // tryBingeGroupOnly opportunistically while the scrape is still
            // arriving, but when nothing matches it falls through on timeout
            // to trySelectStream -- a full select carrying
            // currentStreamBingeGroup as a PREFERENCE, not a requirement.
            //
            // Mirroring only the early attempt usually returns no winner, since
            // cross-episode binge-group matches are the exception, not the
            // rule, and the transition then pays a full cold resolve and probe.
            // The fall-through is the common path and the only one worth
            // predicting.
            val preferBinge = playerSettingsDataStore.playerSettings.first()
                .streamAutoPlayPreferBingeGroupForNextEpisode
            val lookaheadBingeGroup = currentStreamBingeGroup?.takeIf { preferBinge }
            prefetchSelectionSupplier.rankForPrefetch(
                groups = groups,
                contentId = contentId,
                season = nextVideo.season,
                episode = nextVideo.episode,
                runtimeMs = rankingRuntimeMs(nextVideo),
                bingeOverride = lookaheadBingeGroup,
                type = type,
                videoId = nextVideo.id,
                originalLanguage = contentLanguage,
                genres = metaGenres,
                episodes = metaVideos,
                name = contentName
            )
        }
    )
    maybeStartNextEpisodeThumbnails(type, nextVideo.id, nextVideo.season, nextVideo.episode)
    maybePrepareNextEpisodeFromAccount(type, nextVideo.id, nextVideo.season, nextVideo.episode)
}

/**
 * Gets the next episode's link ahead of the press when its release is already in the Real-Debrid or AllDebrid
 * account (a season pack), so the next episode starts without the add step. Nothing new is added.
 */
internal fun PlayerRuntimeController.maybePrepareNextEpisodeFromAccount(
    type: String,
    videoId: String,
    season: Int?,
    episode: Int?
) {
    if (!NextEpisodeAccountLinks.mayTry(videoId)) return
    val selection = com.nuvio.tv.core.stream.StreamPrefetchCache.selectionFor(type, videoId, season, episode) ?: return
    NextEpisodeAccountLinks.markTried(videoId)
    scope.launch {
        runCatching { directDebridResolver.prepareFromAccount(selection.winner, season, episode) }
    }
}

private object NextEpisodeAccountLinks {
    private val tried = java.util.Collections.synchronizedSet(LinkedHashSet<String>())
    private var lastLookAtMs = 0L

    @Synchronized
    fun mayTry(videoId: String): Boolean {
        if (videoId in tried) return false
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastLookAtMs < 10_000L) return false
        lastLookAtMs = now
        return true
    }

    fun markTried(videoId: String) {
        if (tried.size > 50) tried.clear()
        tried += videoId
    }
}

/**
 * Makes the next episode's seek thumbnails in the background once the lookahead has ranked its sources.
 * This fetches the winner's playable link ahead of the press. The press usually picks the same release;
 * if not, the thumbnails go unused.
 */
internal fun PlayerRuntimeController.maybeStartNextEpisodeThumbnails(
    type: String,
    videoId: String,
    season: Int?,
    episode: Int?
) {
    if (_exoPlayer == null) return
    if (nextEpisodeThumbsFailedFor == videoId || NextEpisodeThumbs.attempted(videoId)) return
    val now = android.os.SystemClock.elapsedRealtime()
    if (now - nextEpisodeThumbsLookAtMs < 10_000L) return
    nextEpisodeThumbsLookAtMs = now
    val selection = com.nuvio.tv.core.stream.StreamPrefetchCache.selectionFor(type, videoId, season, episode) ?: return
    scope.launch {
        val mode = runCatching { SeekThumbnailPreferences.mode(context) }.getOrNull() ?: return@launch
        if (mode == SeekThumbMode.OFF) return@launch
        val winner = selection.winner
        val resolved = if (directDebridResolver.shouldResolveToPlayableStream(winner)) {
            // A resolved link is cached by the resolver; a failed lookup is not repeated for this episode.
            val result = directDebridResolver.resolveToPlayableStream(winner, season, episode, mayAddToAccount = false)
            (result as? com.nuvio.tv.core.debrid.DirectDebridPlayableResult.Success)?.stream ?: run {
                nextEpisodeThumbsFailedFor = videoId
                return@launch
            }
        } else {
            winner
        }
        if (resolved.isTorrent()) return@launch
        val url = resolved.getStreamUrl()?.takeIf { isThumbnailSource(it) } ?: return@launch
        val headers = if (resolved === winner) winner.behaviorHints?.proxyHeaders?.request.orEmpty() else emptyMap()
        android.util.Log.i("ThumbNext", "lookahead winner for $videoId resolved")
        NextEpisodeThumbs.start(
            context = context,
            source = ThumbSource(url, headers, identity = videoId),
            allow4K = mode == SeekThumbMode.ALL,
            playerProvider = { _exoPlayer }
        )
    }
}

/** How much of the episode may remain when the lookahead prefetch fires. */
private const val BINGE_LOOKAHEAD_TRIGGER_MS = 6L * 60L * 1000L

internal fun PlayerRuntimeController.evaluatePostPlayOverlayVisibility(positionMs: Long, durationMs: Long) {
    if (_playbackTimeline.value.isLive) return
    maybePrefetchNextEpisodeForBinge(positionMs, durationMs)
    if (!hasRenderedFirstFrame) return
    // Short debrid/error clips must never arm next-episode auto-play (see #2819).
    // Prefer the largest known duration; the per-poll value can drop transiently.
    val effectiveDurationEarly = maxOf(durationMs, lastKnownDuration)
    if (isShortPlaceholderDuration(effectiveDurationEarly) || isPlaceholderPlayback()) return
    // Act only after this stream has reported a position away from its end.
    if (!endDetectionArmed) {
        if (!PlayerNextEpisodeRules.isAwayFromEnd(
                positionMs = positionMs,
                durationMs = effectiveDurationEarly,
                skipIntervals = skipIntervals,
                thresholdMode = nextEpisodeThresholdModeSetting,
                thresholdPercent = nextEpisodeThresholdPercentSetting,
                thresholdMinutesBeforeEnd = nextEpisodeThresholdMinutesBeforeEndSetting
            )
        ) return
        endDetectionArmed = true
    }
    if (!_uiState.value.error.isNullOrBlank()) return
    // The end of a disc extra is not the episode's.
    if (isPlayingDiscExtra()) return
    if (episodeShufflePlayback.inMix(profileId, contentId, currentVideoId)) {
        evaluateMixNextCard(positionMs, effectiveDurationEarly)
        return
    }

    val state = _uiState.value
    if (state.nextEpisode == null || nextEpisodeVideo == null) {
        if (state.postPlayMode != null) {
            _uiState.update { it.copy(postPlayMode = null) }
        }
        return
    }
    if (state.postPlayMode != null || state.postPlayDismissedForCurrentEpisode) return

    val effectiveDuration = effectiveDurationEarly

    // Preload: start fetching sources for next episode before the button appears.
    if (preloadNextEpisodeSourcesSetting && !nextEpisodePreloadTriggered && state.nextEpisode != null) {
        val preloadLeadMs = maxOf(streamAutoPlayTimeoutSecondsSetting.toLong() * 1_000L, 10_000L)
            .coerceAtMost(30_000L)
        val shouldPreloadByCard = PlayerNextEpisodeRules.shouldShowNextEpisodeCard(
            positionMs = positionMs + preloadLeadMs,
            durationMs = effectiveDuration,
            skipIntervals = skipIntervals,
            thresholdMode = nextEpisodeThresholdModeSetting,
            thresholdPercent = nextEpisodeThresholdPercentSetting,
            thresholdMinutesBeforeEnd = nextEpisodeThresholdMinutesBeforeEndSetting
        )
        val shouldPreloadByEnd = effectiveDuration > 0L &&
            (effectiveDuration - positionMs) <= preloadLeadMs
        val postCreditsSkipStartMs = PlayerNextEpisodeRules.postCreditsSkipStartMs(
            skipIntervals = skipIntervals,
            durationMs = effectiveDuration
        )
        val shouldPreloadByPostCreditsSkip = postCreditsSkipStartMs != null &&
            positionMs + preloadLeadMs >= postCreditsSkipStartMs
        if (shouldPreloadByCard || shouldPreloadByEnd || shouldPreloadByPostCreditsSkip) {
            preloadNextEpisodeSources()
        }
    }

    val shouldShow = PlayerNextEpisodeRules.shouldShowNextEpisodeCard(
        positionMs = positionMs,
        durationMs = effectiveDuration,
        skipIntervals = skipIntervals,
        thresholdMode = nextEpisodeThresholdModeSetting,
        thresholdPercent = nextEpisodeThresholdPercentSetting,
        thresholdMinutesBeforeEnd = nextEpisodeThresholdMinutesBeforeEndSetting
    )

    if (!shouldShow) return

    if (_uiState.value.postPlayDismissedForCurrentEpisode) return

    val shouldEnterStillWatching = shouldEnterStillWatchingPrompt(
        stillWatchingEnabled = stillWatchingEnabledSetting,
        autoPlayNextEpisodeEnabled = streamAutoPlayNextEpisodeEnabledSetting,
        nextEpisodeHasAired = state.nextEpisode.hasAired,
        consecutiveAutoPlayCount = consecutiveAutoPlayCount,
        threshold = stillWatchingEpisodeThresholdSetting,
    )

    if (shouldEnterStillWatching) {
        enterStillWatchingPromptMode()
    } else {
        val ne = state.nextEpisode
        val isUnplayable = !ne.hasAired ||
            isEpisodeFlaggedUnavailable(ne.videoId, ne.available, ne.released)
        if (isUnplayable) return

        _uiState.update {
            it.copy(postPlayMode = PostPlayMode.AutoPlay(nextEpisode = state.nextEpisode))
        }
        if (streamAutoPlayNextEpisodeEnabledSetting) {
            playNextEpisode()
        }
    }
}

internal fun PlayerRuntimeController.showStreamSourceIndicator(stream: Stream) {
    val chosenSource = (stream.name?.takeIf { it.isNotBlank() } ?: stream.addonName).trim()
    if (chosenSource.isBlank()) return

    hideStreamSourceIndicatorJob?.cancel()
    _uiState.update {
        it.copy(
            showStreamSourceIndicator = true,
            streamSourceIndicatorText = "Source: $chosenSource"
        )
    }
    hideStreamSourceIndicatorJob = scope.launch {
        delay(2200)
        _uiState.update { it.copy(showStreamSourceIndicator = false) }
    }
}

internal fun PlayerRuntimeController.updateActiveSkipInterval(positionMs: Long) {
    if (skipIntervals.isEmpty()) {
        if (_uiState.value.activeSkipInterval != null) {
            _uiState.update { it.copy(activeSkipInterval = null, skipIntervalDismissed = false) }
        }
        return
    }

    // Don't evaluate skip intervals until player settings are loaded from DataStore.
    // Without this, autoSkipSegmentTypes is empty on first iterations, causing the
    // skip button to appear instead of auto-skipping.
    if (!playerSettingsInitialized) return

    val active = nextActiveSkipInterval(skipIntervals, positionMs)
    val currentActive = _uiState.value.activeSkipInterval

    if (active != null) {
        val targetsPostCredits = active.followingPostCreditsScene(skipIntervals, currentPlaybackDurationMs()) != null
        if (currentActive != active || targetsPostCredits != _uiState.value.activeSkipTargetsPostCredits) {
            val keepDismissed = currentActive != null &&
                segmentCategory(currentActive.type) == segmentCategory(active.type)
            lastActiveSkipType = active.type
            _uiState.update { it.copy(
                activeSkipInterval = active,
                activeSkipTargetsPostCredits = targetsPostCredits,
                skipIntervalDismissed = if (keepDismissed) it.skipIntervalDismissed else false
            ) }
        }
        val segmentType = AutoSkipSegmentType.fromSkipIntervalType(active.type)
        val activeKey = active.autoSkipKey()
        if (
            segmentType != null &&
            segmentType in autoSkipSegmentTypes &&
            activeKey !in autoSkippedIntervalKeys
        ) {
            autoSkippedIntervalKeys.add(activeKey)
            skipInterval(active)
        }
    } else if (currentActive != null) {
        // When the same segment type exists just ahead (within 2s), swap to keep the button
        // visible during the brief gap when chapters replace an API interval with a slightly
        // later start time. The 2s tolerance covers the typical 1s "Scene 1" -> "Recap" gap.
        val positionSec = positionMs / 1000.0
        val replacement = skipIntervals.firstOrNull {
            segmentCategory(it.type) == segmentCategory(currentActive.type) &&
                positionSec < it.startTime &&
                it.startTime - positionSec <= 2.0
        }
        if (replacement != null) {
            val targetsPostCredits = replacement.followingPostCreditsScene(skipIntervals, currentPlaybackDurationMs()) != null
            _uiState.update { it.copy(
                activeSkipInterval = replacement,
                activeSkipTargetsPostCredits = targetsPostCredits
            ) }
        } else {
            _uiState.update { it.copy(activeSkipInterval = null, skipIntervalDismissed = false) }
        }
    }
}

private fun SkipInterval.autoSkipKey(): String =
    "$provider:$type:$startTime:$endTime"

internal fun PlayerRuntimeController.tryShowParentalGuide() {
    val state = _uiState.value
    if (!state.isPlaying || state.playbackEnded) return
    if (isUsingMpvEngine() && (!hasRenderedFirstFrame || state.isBuffering)) return
    if (!state.parentalGuideHasShown && state.parentalWarnings.isNotEmpty() && !playbackStartedForParentalGuide) {
        playbackStartedForParentalGuide = true
        _uiState.update { it.copy(showParentalGuide = true, parentalGuideHasShown = true) }
    }
}

internal fun PlayerRuntimeController.fetchParentalGuide(id: String?, type: String?, season: Int?, episode: Int?) {
    if (!parentalGuideEnabled) return
    if (id.isNullOrBlank()) return

    val imdbId = id.split(":").firstOrNull()?.takeIf { it.startsWith("tt") }
        ?: type?.let { metaRepository.getCachedMeta(it, id)?.imdbId }?.takeIf { it.startsWith("tt") }
        ?: return

    scope.launch {
        val guide = parentalGuideRepository.getParentalGuide(imdbId) ?: return@launch

        val labels = mapOf(
            "nudity" to context.getString(R.string.parental_nudity),
            "violence" to context.getString(R.string.parental_violence),
            "profanity" to context.getString(R.string.parental_profanity),
            "alcohol" to context.getString(R.string.parental_alcohol),
            "frightening" to context.getString(R.string.parental_frightening)
        )
        val severityOrder = mapOf(
            "severe" to 0, "moderate" to 1, "mild" to 2
        )

        val entries = listOfNotNull(
            guide.nudity?.let { "nudity" to it },
            guide.violence?.let { "violence" to it },
            guide.profanity?.let { "profanity" to it },
            guide.alcohol?.let { "alcohol" to it },
            guide.frightening?.let { "frightening" to it }
        )

        val warnings = entries
            .sortedBy { severityOrder[it.second.lowercase()] ?: 3 }
            .map {
                val localizedSeverity = when (it.second.lowercase()) {
                    "severe" -> context.getString(R.string.parental_severity_severe)
                    "moderate" -> context.getString(R.string.parental_severity_moderate)
                    "mild" -> context.getString(R.string.parental_severity_mild)
                    else -> it.second
                }
                ParentalWarning(label = labels[it.first] ?: it.first, severity = localizedSeverity)
            }
            .take(5)

        _uiState.update {
            it.copy(
                parentalWarnings = warnings,
                showParentalGuide = false,
                parentalGuideHasShown = false
            )
        }

        if (_uiState.value.isPlaying) {
            tryShowParentalGuide()
        }
    }
}
