package com.nuvio.tv.data.trakt

import com.nuvio.tv.domain.model.WatchedItem

/** Finished films and show episodes as Trakt lists them, newest first, for Scout's taste. Dropped shows are left out. */
internal fun TraktSyncSnapshot.tasteHistory(): List<WatchedItem> {
    val movies = watchedMovies.mapNotNull { movie ->
        val ids = movie.media.ids
        val contentId = ids.tmdb?.let { "tmdb:$it" } ?: ids.imdb?.takeIf(String::isNotBlank) ?: return@mapNotNull null
        WatchedItem(
            contentId = contentId,
            contentType = "movie",
            title = movie.media.title.orEmpty(),
            watchedAt = movie.lastWatchedAtMs ?: 0L,
            releaseInfo = movie.media.year?.toString()
        )
    }
    val dropped = droppedShows.flatMapTo(hashSetOf()) { it.ids.showKeys() }
    val episodes = watchedShows.flatMap { show ->
        if (show.media.ids.showKeys().any { it in dropped }) return@flatMap emptyList()
        val contentId = show.media.ids.contentId().takeIf(String::isNotBlank) ?: return@flatMap emptyList()
        val title = show.media.title.orEmpty()
        val year = show.media.year?.toString()
        val showWatchedAt = show.lastWatchedAtMs ?: 0L
        show.countedEpisodes()
            .map { episode ->
                WatchedItem(contentId, "series", title, episode.season, episode.number, episode.lastWatchedAtMs ?: showWatchedAt, releaseInfo = year)
            }
            .ifEmpty { listOf(WatchedItem(contentId, "series", title, watchedAt = showWatchedAt, releaseInfo = year)) }
    }
    return (movies + episodes).sortedByDescending(WatchedItem::watchedAt)
}
