package com.nuvio.tv.domain.model

import androidx.compose.runtime.Immutable

/**
 * Represents the watch progress for a content item (movie or episode).
 */
@Immutable
data class WatchProgress(
    val contentId: String,           // IMDB ID of the movie/series
    val contentType: String,         // "movie" or "series"
    val name: String,                // Movie or series name
    val poster: String?,             // Poster URL
    val backdrop: String?,           // Backdrop URL
    val logo: String?,               // Logo URL
    val videoId: String,             // Specific video/episode ID being watched
    val season: Int?,                // Season number (null for movies)
    val episode: Int?,               // Episode number (null for movies)
    val episodeTitle: String?,       // Episode title (null for movies)
    val position: Long,              // Current playback position in ms
    val duration: Long,              // Total duration in ms
    val lastWatched: Long,           // Timestamp when last watched
    val addonBaseUrl: String? = null, // Addon that was used to play
    val progressPercent: Float? = null, // 0..100 from remote sources like Trakt playback
    val source: String = SOURCE_LOCAL,
    val traktPlaybackId: Long? = null,
    val traktMovieId: Int? = null,
    val traktShowId: Int? = null,
    val traktEpisodeId: Int? = null,
    val simklPlaybackId: Long? = null,
    /** MDBList paused-session id, used to clear the session server-side. */
    val mdbListPlaybackId: Long? = null,
    override val trackingProviderId: String? = null,
    override val trackingProviderItemId: String? = null,
    override val trackingSourceUrl: String? = null,
    val completionThresholdOverride: Float? = null,
    val excludedNextUpSeasons: Set<Int> = emptySet(),
    val tvdbEpisodeId: Long? = null,
    val tvdbEpisodeIds: List<Long>? = null,
    val tvdbCompletedEpisodeIds: List<Long>? = null,
    val tvdbContext: TvdbPlaybackContext? = null,
    val providerDefaultPlayback: Boolean = false,
    val tvdbCoverageVerified: Boolean? = null,
    /** Show activity for Home's history window when the chosen next-up seed is an older episode. */
    @Transient val latestSeriesActivity: Long? = null,
    /** Original Trakt history coordinates before matching the addon's episode catalogue. */
    val traktHistoryEpisode: EpisodeCoordinates? = null,
    /** Local undo identity, never included in tracker scrobble/history payloads. */
    val deviceWatchEventId: String? = null,
    /** Read-only native timeline percentage for CW's pre-translation minimum. */
    val nativeProgressPercent: Float? = null,
    /** A provider's open playback position is distinct from its verified history. */
    val isProviderPlaybackPosition: Boolean = false,
    @Transient val rewatchRun: com.nuvio.tv.core.tracking.RewatchRunPosition? = null,
    @Transient val confirmedProviderReplay: Boolean = false,
    /** The playback row before addon or TVDB episode numbering was applied. */
    val nativePause: NativeEpisodePause? = null,
    /** Native MDBList completions verified to cover this selected-order episode. */
    @Transient val mdbListHistoryEpisodes: Set<EpisodeCoordinates>? = null
) : TrackingAttributedItem {
    val isReplayAnchor: Boolean get() = rewatchRun != null || confirmedProviderReplay
    override val trackingContentId: String
        get() = contentId

    val tvdbContentIds: Set<Long> get() = (tvdbContext?.episodeIds ?: tvdbEpisodeIds ?: listOfNotNull(tvdbEpisodeId)).toSet()
    val tvdbWatchedIds: Set<Long> get() = if (tvdbCoverageVerified == false) emptySet() else tvdbCompletedEpisodeIds?.toSet()
        ?: if (isCompleted()) tvdbContentIds else emptySet()

    companion object {
        const val SOURCE_LOCAL = "local"
        const val SOURCE_TRAKT_PLAYBACK = "trakt_playback"
        const val SOURCE_TRAKT_HISTORY = "trakt_history"
        const val SOURCE_TRAKT_SHOW_PROGRESS = "trakt_show_progress"
        const val SOURCE_SIMKL_PLAYBACK = "simkl_playback"
        const val SOURCE_REMOTE_PLAYBACK = "remote_playback"
        const val SOURCE_REMOTE_HISTORY = "remote_history"
        const val SOURCE_NUVIO_WATCHED = "nuvio_watched"
        const val STARTED_THRESHOLD = 0.02f
        const val COMPLETED_THRESHOLD = 0.90f
        const val SIMKL_COMPLETED_THRESHOLD = 0.80f
    }

    /**
     * Progress percentage (0.0 to 1.0)
     */
    val progressPercentage: Float
        get() {
            progressPercent?.let { explicitPercent ->
                return (explicitPercent / 100f).coerceIn(0f, 1f)
            }
            return if (duration > 0) (position.toFloat() / duration.toFloat()).coerceIn(0f, 1f) else 0f
        }

    /**
     * Returns true if the content has been watched past the threshold (default 90%). A row a provider
     * keeps open never completes on its percentage, whatever threshold it is read with. Only a watch
     * the provider really recorded, which arrives as history, completes such a row. Unverified TVDB
     * coverage also holds completion back so a missing catalogue does not silently complete episodes.
     */
    fun isCompleted(threshold: Float = completionThreshold()): Boolean =
        !isProviderPlaybackPosition && tvdbCoverageVerified != false && progressPercentage >= threshold

    /**
     * Returns true if the content has been started but not completed. The default zero start
     * threshold keeps the fork/NuvioMobile rule "any saved progress counts"; callers that want a
     * minimum-start cutoff pass one in explicitly.
     */
    fun isInProgress(startThreshold: Float = 0f, endThreshold: Float = completionThreshold()): Boolean {
        if (isCompleted(endThreshold)) return false
        if (startThreshold <= 0f) return position > 0L || progressPercentage > 0f
        return progressPercentage >= startThreshold && position > 0L
    }

    fun hasRemovableEpisodePause(): Boolean = season != null && episode != null &&
        progressPercentage > 0f && progressPercentage < 1f && !isCompleted()

    fun isResumableForContinueWatching(): Boolean {
        if (isCompleted() || isBelowCwMinimum()) return false
        if (progressPercentage >= 0.01f) return true
        return (position > 0 || (progressPercent ?: 0f) > 0f) &&
            source != SOURCE_TRAKT_HISTORY && source != SOURCE_TRAKT_SHOW_PROGRESS
    }

    fun hasRemovableTraktWatch(): Boolean = season != null && episode != null && lastWatched > 0 && when (source) {
        SOURCE_TRAKT_PLAYBACK -> traktPlaybackId != null && traktEpisodeId != null
        SOURCE_TRAKT_HISTORY, SOURCE_TRAKT_SHOW_PROGRESS ->
            traktEpisodeId != null || (traktShowId != null && traktHistoryEpisode != null)
        else -> false
    }

    fun hasRemovableWatchEvent(): Boolean = hasRemovableTraktWatch() ||
        (deviceWatchEventId != null && season != null && episode != null && lastWatched > 0 && progressPercentage >= .01f)

    /** CW_RULES 2.1, before selected-order translation. Unknown duration is not proof of <1%. */
    fun isBelowCwMinimum(): Boolean {
        val percent = nativeProgressPercent ?: progressPercent
        return if (percent != null) percent > 0f && percent < 1f
            else duration > 0 && progressPercentage > 0f && progressPercentage < .01f
    }

    internal fun completionThreshold(): Float =
        completionThresholdOverride?.takeIf { it.isFinite() && it > 0f && it <= 1f }
            ?: if (source == SOURCE_SIMKL_PLAYBACK) SIMKL_COMPLETED_THRESHOLD else COMPLETED_THRESHOLD

    /**
     * Returns the remaining time in milliseconds
     */
    val remainingTime: Long
        get() = (duration - position).coerceAtLeast(0)

    fun resolveResumePosition(actualDuration: Long): Long {
        if (actualDuration <= 0) return position.coerceAtLeast(0L)
        // Position is the most precise resume indicator. Prefer it over
        // progressPercent even when saved duration is 0 (e.g. progress was
        // saved while paused and getEffectiveDuration returned 0).
        if (position > 0 && position < actualDuration) {
            return position
        }
        progressPercent?.let { explicitPercent ->
            val fraction = (explicitPercent / 100f).coerceIn(0f, 1f)
            return (actualDuration * fraction).toLong()
        }
        return 0L
    }
}

data class NativeEpisodePause(val contentId: String, val season: Int, val episode: Int, val tvdbId: Long?)

internal fun WatchProgress.originalEpisodePause(): NativeEpisodePause? = nativePause ?:
    if (hasRemovableEpisodePause() && tvdbContext == null && source in setOf(
            WatchProgress.SOURCE_TRAKT_PLAYBACK, WatchProgress.SOURCE_SIMKL_PLAYBACK, WatchProgress.SOURCE_REMOTE_PLAYBACK))
        NativeEpisodePause(contentId, requireNotNull(season), requireNotNull(episode), tvdbEpisodeId)
    else null

/**
 * Represents the next item to watch for a series or a movie to resume.
 */
@Immutable
data class NextToWatch(
    val watchProgress: WatchProgress?,  // Null if nothing has been watched yet
    val isResume: Boolean,              // True if resuming current item, false if next episode
    val nextVideoId: String?,           // Video ID to play next
    val nextSeason: Int?,               // Next season number
    val nextEpisode: Int?,              // Next episode number
    val displayText: String,            // Text to show on button (e.g., "Resume S1E2", "Play S1E3")
    val completedFinalEpisode: WatchProgress? = null,
    /**
     * Fork: true when every available episode of a series is
     * watched and none is resumable - e.g. the newest aired episode was just
     * finished and the next is unreleased. The Play target is then the LAST
     * episode (an honest replay) and the details-page hero source line
     * suppresses itself (no preview, no prefetch). Default false keeps every
     * other construction site unchanged.
     */
    val isCaughtUp: Boolean = false
)