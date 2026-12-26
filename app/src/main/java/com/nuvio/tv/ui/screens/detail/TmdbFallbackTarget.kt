package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.core.tmdb.TmdbEpisodeEnrichment
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.model.isSeriesLikeType
import kotlinx.coroutines.withTimeoutOrNull

private const val LOOKUP_TIMEOUT_MS = 5_000L
private val IMDB_ID = Regex("tt\\d+", RegexOption.IGNORE_CASE)

internal data class TmdbFallbackTarget(val tmdbId: Int, val apiType: String)

/**
 * What TMDB can show for a title no add-on has details for. An IMDb id is looked up as a film first, whatever
 * type it was listed as, because add-ons sometimes list a film as a series.
 */
internal suspend fun tmdbFallbackTarget(
    itemId: String,
    itemType: String,
    hasAddons: Boolean,
    tmdb: TmdbService
): TmdbFallbackTarget? {
    val id = itemId.trim()
    if (id.startsWith("tmdb:", ignoreCase = true)) {
        return id.substringAfter(':').substringBefore(':').toIntOrNull()?.let { TmdbFallbackTarget(it, itemType) }
    }
    if (!hasAddons || !IMDB_ID.matches(id)) return null
    val film = withTimeoutOrNull(LOOKUP_TIMEOUT_MS) { tmdb.imdbToTmdb(id.lowercase(), "movie") }
    if (film != null) return TmdbFallbackTarget(film, "movie")
    if (!isSeriesLikeType(itemType, includeAnime = false)) return null
    val show = withTimeoutOrNull(LOOKUP_TIMEOUT_MS) { tmdb.imdbToTmdb(id.lowercase(), "tv") } ?: return null
    return TmdbFallbackTarget(show, itemType)
}

/** TMDB's episodes as the page's own, under the ids add-ons use: `tt123:1:2`, or `tmdb:45:1:2` without an IMDb id. */
internal fun tmdbFallbackEpisodes(
    contentId: String,
    episodes: Map<Pair<Int, Int>, TmdbEpisodeEnrichment>,
    episodeLabel: String
): List<Video> = episodes.entries
    .sortedWith(compareBy({ it.key.first }, { it.key.second }))
    .map { (key, episode) ->
        val (season, number) = key
        Video(
            id = "$contentId:$season:$number",
            title = episode.title ?: "$episodeLabel $number",
            released = episode.airDate,
            thumbnail = episode.thumbnail,
            season = season,
            episode = number,
            overview = episode.overview,
            runtime = episode.runtimeMinutes,
            seasonPoster = episode.seasonPoster
        )
    }
