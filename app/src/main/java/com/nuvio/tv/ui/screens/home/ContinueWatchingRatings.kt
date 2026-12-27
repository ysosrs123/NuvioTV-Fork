package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.data.local.CachedInProgressItem
import com.nuvio.tv.domain.model.ScoreSource

/** The score of a film's card: IMDb's when there is one, then what its details say, then TMDB's. */
internal fun filmScore(imdb: Double?, own: Float?, ownSource: ScoreSource, tmdb: Double?): Pair<Float, ScoreSource>? = when {
    imdb != null -> imdb.toFloat() to ScoreSource.IMDB
    own != null -> own to ownSource
    tmdb != null && tmdb > 0.0 -> tmdb.toFloat() to ScoreSource.TMDB
    else -> null
}

/** Episodes were always stored with IMDb's rating. A film stored without its source is asked for again, not guessed. */
private fun CachedInProgressItem.storedScoreSource(): ScoreSource? =
    ScoreSource.fromStored(scoreSource) ?: ScoreSource.IMDB.takeIf { isSeriesTypeCW(contentType) }

internal fun CachedInProgressItem.knownScore(): Float? = episodeImdbRating.takeIf { storedScoreSource() != null }

internal fun CachedInProgressItem?.knownScoreSource(): ScoreSource = this?.storedScoreSource() ?: ScoreSource.IMDB
