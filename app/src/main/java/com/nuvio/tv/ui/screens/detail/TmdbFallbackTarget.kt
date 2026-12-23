package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.core.tmdb.TmdbService
import kotlinx.coroutines.withTimeoutOrNull

private const val FILM_LOOKUP_TIMEOUT_MS = 5_000L
private val IMDB_ID = Regex("tt\\d+", RegexOption.IGNORE_CASE)

internal data class TmdbFallbackTarget(val tmdbId: Int, val apiType: String)

/**
 * What TMDB can show for a title no add-on has details for. An IMDb id is looked up as a film whatever type
 * it was listed as, because add-ons sometimes list a film as a series. A series is left out: TMDB alone
 * gives the page no episodes.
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
    val film = withTimeoutOrNull(FILM_LOOKUP_TIMEOUT_MS) { tmdb.imdbToTmdb(id.lowercase(), "movie") } ?: return null
    return TmdbFallbackTarget(film, "movie")
}
