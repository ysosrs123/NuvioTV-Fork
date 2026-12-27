package com.nuvio.tv.domain.repository

import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream
import kotlinx.coroutines.flow.Flow

/** An add-on a search before Play left out because it keeps failing. */
data class SkippedAddon(val name: String, val baseUrl: String)

interface StreamRepository {
    /** Opt-in pre-Play search. Implementations must keep work owned by the collector. */
    fun getStreamsForPrefetch(
        type: String, videoId: String, season: Int?, episode: Int?
    ): Flow<NetworkResult<List<AddonStreams>>> = kotlinx.coroutines.flow.emptyFlow()

    /** As above; add-ons left out because they keep failing are reported through [onSkipped] before any result. */
    fun getStreamsForPrefetch(
        type: String, videoId: String, season: Int?, episode: Int?,
        onSkipped: (List<SkippedAddon>) -> Unit
    ): Flow<NetworkResult<List<AddonStreams>>> = getStreamsForPrefetch(type, videoId, season, episode)

    /** Asks only these add-ons (by base URL); no plugins, servers or Usenet. */
    fun getStreamsFromAddons(
        type: String, videoId: String, season: Int?, episode: Int?, baseUrls: List<String>
    ): Flow<NetworkResult<List<AddonStreams>>> = kotlinx.coroutines.flow.emptyFlow()

    /** How many sources the newest full search asked and how many have answered. */
    val searchProgress: kotlinx.coroutines.flow.StateFlow<com.nuvio.tv.core.stream.SourceSearchProgress?>
        get() = kotlinx.coroutines.flow.MutableStateFlow(null)

    /** Suspends local plugin work while playback owns the device, then resumes the same search. */
    fun setLocalPluginSearchPaused(paused: Boolean)

    /** Drops finished source searches already past their reuse limit; returns how many went. */
    fun dropStaleSearches(): Int = 0

    /** Ends next-episode plugin searches, which run through a playback pause, once their episode has started or playback ends. */
    fun stopNextEpisodePluginSearches() {}

    /** Every add-on and server of the running search has answered; only local plugins are still out (or paused). */
    fun sourcesAnsweredExceptPlugins(type: String, videoId: String, season: Int?, episode: Int?): Boolean = false

    /** Sources still searching for a title by name, or null when no search for it is known. */
    fun sourcesStillSearching(type: String, videoId: String, season: Int?, episode: Int?): Set<String>? = null

    /** A built-in Usenet search for this title ended at or after [sinceElapsedMs] (elapsed realtime) and none is running. */
    fun builtInUsenetAnswered(type: String, videoId: String, season: Int?, episode: Int?, sinceElapsedMs: Long): Boolean = true

    /**
     * Links from media servers that answered after the search for this title stopped waiting for them, all of them each
     * time one arrives. Never ends on its own and never starts a search.
     */
    fun lateServerStreams(type: String, videoId: String, season: Int?, episode: Int?): Flow<List<AddonStreams>> =
        kotlinx.coroutines.flow.emptyFlow()

    /**
     * Fetches streams from all installed addons for a given video ID
     * @param type The content type (movie, series, etc.)
     * @param videoId The video ID (for movies: IMDB ID, for series: IMDB_ID:season:episode)
     * @param season Optional season number for TV shows (used by local plugins)
     * @param episode Optional episode number for TV shows (used by local plugins)
     * @param contentId The title's own id (its meta's), when known; built-in Usenet reads it when
     * the video id is an anime catalog's
     * @return Flow of AddonStreams grouped by addon
     */
    fun getStreamsFromAllAddons(
        type: String,
        videoId: String,
        season: Int? = null,
        episode: Int? = null,
        forceRefresh: Boolean = false,
        priorityBingeGroup: String? = null,
        preferredPluginOnly: Boolean = false,
        continuePluginOnly: Boolean = false,
        contentId: String? = null
    ): Flow<NetworkResult<List<AddonStreams>>>

    /**
     * Returns streams a recent search already holds for this video, including a plugin
     * continuation stored under a different search mode. Never starts a search.
     */
    suspend fun getCachedStreamsFromAllAddons(
        type: String,
        videoId: String,
        season: Int? = null,
        episode: Int? = null
    ): List<AddonStreams>?

    /**
     * Fetches streams from a specific addon.
     *
     * Takes the installed [Addon] rather than a bare base URL so the display name and logo
     * stamped onto the returned streams come from the manifest already held in memory.
     *
     * @param addon The installed addon to query
     * @param type The content type
     * @param videoId The video ID
     * @return NetworkResult containing list of streams
     */
    suspend fun getStreamsFromAddon(
        addon: Addon,
        type: String,
        videoId: String
    ): NetworkResult<List<Stream>>
}
