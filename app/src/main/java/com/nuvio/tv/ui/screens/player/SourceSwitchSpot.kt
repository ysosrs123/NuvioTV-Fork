package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.domain.model.Video
import kotlinx.coroutines.flow.update

/**
 * Where a source picked by the viewer goes on: where the picture was. The saved progress cannot say so, because from
 * [com.nuvio.tv.domain.model.WatchProgress.COMPLETED_THRESHOLD] on it counts as watched and starts over.
 */
internal object SourceSwitchSpot {

    /**
     * Null keeps the usual start from the saved progress: another episode, a live channel, a clip that is not the film
     * ([otherClip]), a film that has ended, or nothing played yet.
     */
    fun choose(
        sameTitle: Boolean,
        live: Boolean,
        otherClip: Boolean,
        playerPositionMs: Long?,
        pendingSeekMs: Long?,
        shownPositionMs: Long?,
        durationMs: Long
    ): Long? {
        if (!sameTitle || live || otherClip) return null
        val spot = listOf(playerPositionMs, pendingSeekMs, shownPositionMs).firstOrNull { it != null && it > 0L } ?: return null
        return spot.takeUnless { PlayerStartPosition.pastTheEnd(it, durationMs) }
    }

    /** Whether the episode panel's target is the episode that is playing; a target it does not name is that one. */
    fun sameEpisode(
        videoId: String?, season: Int?, episode: Int?,
        targetVideoId: String?, targetSeason: Int?, targetEpisode: Int?
    ): Boolean {
        if (season != null && episode != null && targetSeason != null && targetEpisode != null) {
            return season == targetSeason && episode == targetEpisode
        }
        return targetVideoId == null || targetVideoId == videoId
    }
}

/** Read before the switch stops the player. */
internal fun PlayerRuntimeController.sourceSwitchSpot(sameTitle: Boolean): Long? {
    if (streamFallbackResumePosition != null) return null
    return SourceSwitchSpot.choose(
        sameTitle = sameTitle,
        live = LivePlaybackUiPolicy.isLiveContentType(contentType) || _playbackTimeline.value.isLive,
        otherClip = placeholderRejectedForCurrentStream || isPlaceholderPlayback() || isPlayingDiscExtra(),
        playerPositionMs = currentPlaybackPositionMs(),
        pendingSeekMs = _uiState.value.pendingSeekPosition,
        shownPositionMs = _playbackTimeline.value.playbackPosition.takeIf { hasRenderedFirstFrame },
        durationMs = currentPlaybackDurationMs()
    )
}

internal fun PlayerRuntimeController.isPlayingEpisodePanelTarget(forcedTargetVideo: Video?): Boolean {
    val state = _uiState.value
    val target = forcedTargetVideo ?: state.episodes.firstOrNull { it.id == state.episodeStreamsForVideoId }
    return SourceSwitchSpot.sameEpisode(
        videoId = currentVideoId, season = currentSeason, episode = currentEpisode,
        targetVideoId = target?.id ?: state.episodeStreamsForVideoId,
        targetSeason = target?.season ?: state.episodeStreamsSeason,
        targetEpisode = target?.episode ?: state.episodeStreamsEpisode
    )
}

/** The next player starts at [spotMs] and leaves the saved progress alone. */
internal fun PlayerRuntimeController.startNextSourceAt(spotMs: Long) {
    savedProgressDeferred?.cancel()
    savedProgressDeferred = null
    pendingResumeProgress = null
    _uiState.update { it.copy(pendingSeekPosition = spotMs) }
}
