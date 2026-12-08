package com.nuvio.tv.core.tmdb

import com.nuvio.tv.domain.model.MetaPreview
import java.time.LocalDate

internal const val FILMOGRAPHY_PRIOR_VOTES = 100
internal const val FILMOGRAPHY_PRIOR_RATING = 6.0

/** Titles with fewer votes than this go after the others in a filmography. */
const val FILMOGRAPHY_KNOWN_MIN_VOTES = 20

/**
 * A title's rating counted as if it also had [FILMOGRAPHY_PRIOR_VOTES] votes of [FILMOGRAPHY_PRIOR_RATING], so it is
 * pulled towards that until it has enough votes of its own. Titles without votes rank last.
 */
internal fun weightedVoteScore(average: Double?, count: Int?): Double {
    val votes = count ?: 0
    if (average == null || votes <= 0) return 0.0
    return (votes * average + FILMOGRAPHY_PRIOR_VOTES * FILMOGRAPHY_PRIOR_RATING) / (votes + FILMOGRAPHY_PRIOR_VOTES)
}

/**
 * Newest first, with little-known titles (shorts, concerts, one-off TV specials) after all the others. Titles from
 * [currentYear] on have had no time to gather votes, so they stay with the well-known ones.
 */
fun List<MetaPreview>.newestFirstObscureLast(currentYear: Int = LocalDate.now().year): List<MetaPreview> =
    sortedWith(
        compareByDescending<MetaPreview> {
            (it.voteCount ?: 0) >= FILMOGRAPHY_KNOWN_MIN_VOTES || filmographyYear(it.releaseInfo) >= currentYear
        }.thenByDescending { filmographyYear(it.releaseInfo) }
    )

internal fun filmographyYear(releaseInfo: String?): Int =
    releaseInfo?.trim()?.take(4)?.toIntOrNull() ?: 0
