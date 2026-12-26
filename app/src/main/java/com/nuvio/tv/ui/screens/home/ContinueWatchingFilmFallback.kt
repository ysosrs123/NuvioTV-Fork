package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.core.tmdb.TmdbEnrichment
import com.nuvio.tv.core.tmdb.TmdbMetadataService
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.ui.screens.detail.tmdbFallbackTarget

/** A film whose saved progress can't fill its card: no name, or no picture at all. */
internal fun needsFilmDetails(progress: WatchProgress): Boolean =
    !isSeriesTypeCW(progress.contentType) &&
        (progress.name.isBlank() || (progress.poster.isNullOrBlank() && progress.backdrop.isNullOrBlank()))

/** What TMDB knows about a film no add-on has details for, as on its details page. Null leaves the card as it is. */
internal suspend fun filmDetailsFromTmdb(
    progress: WatchProgress,
    hasAddons: Boolean,
    language: String,
    tmdb: TmdbService,
    metadata: TmdbMetadataService
): CwMetaSummary? {
    if (!needsFilmDetails(progress)) return null
    val target = tmdbFallbackTarget(progress.contentId, progress.contentType, hasAddons, tmdb) ?: return null
    return metadata.fetchEnrichment(
        tmdbId = target.tmdbId.toString(),
        contentType = ContentType.MOVIE,
        language = language
    )?.toFilmSummary(progress.contentId)
}

internal fun TmdbEnrichment.toFilmSummary(id: String): CwMetaSummary? {
    val title = localizedTitle?.takeIf { it.isNotBlank() } ?: originalTitle?.takeIf { it.isNotBlank() } ?: return null
    return CwMetaSummary(
        id = id,
        name = title,
        poster = poster,
        backdropUrl = backdrop,
        logo = logo,
        description = description,
        genres = genres,
        releaseInfo = releaseInfo,
        imdbRating = null,
        language = language,
        country = countries?.firstOrNull(),
        videos = emptyList(),
        status = status,
        runtime = runtimeMinutes?.toString(),
        ageRating = ageRating
    )
}
