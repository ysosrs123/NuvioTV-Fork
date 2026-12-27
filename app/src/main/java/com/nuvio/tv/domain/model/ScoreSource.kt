package com.nuvio.tv.domain.model

import kotlin.math.roundToInt

/** Whose score a title carries. It decides the mark in front of the number. */
enum class ScoreSource {
    IMDB,
    TMDB,
    TRAKT,

    /** A media server's own score, or one saved without its source. */
    OTHER;

    companion object {
        fun fromStored(name: String?): ScoreSource? = entries.firstOrNull { it.name == name }
    }
}

/** Written the way its source writes it: 7.4 for IMDb, 74 for TMDB and Trakt. [score] is out of ten. */
fun scoreText(score: Float, source: ScoreSource): String = when (source) {
    ScoreSource.TMDB, ScoreSource.TRAKT -> (score * 10).roundToInt().toString()
    ScoreSource.IMDB, ScoreSource.OTHER -> String.format("%.1f", score)
}
