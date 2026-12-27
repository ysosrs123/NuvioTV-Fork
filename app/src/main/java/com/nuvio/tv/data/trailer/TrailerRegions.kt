package com.nuvio.tv.data.trailer

import com.nuvio.tv.data.remote.api.TmdbVideoResult

/**
 * TMDB answers with the trailers of one region only. For languages dubbed in more than one, the others are asked for in
 * the same request, so a title without a trailer for the viewer's region still gets one in their language.
 * Hong Kong is left out: its trailers are often in Cantonese.
 */
internal object TrailerRegions {
    /** The region TMDB takes for the bare language comes first. */
    private val regions = mapOf(
        "es" to listOf("ES", "MX"),
        "pt" to listOf("PT", "BR"),
        "fr" to listOf("FR", "CA"),
        "zh" to listOf("CN", "TW")
    )

    private fun languageOf(tag: String) = tag.substringBefore('-').lowercase()

    private fun regionOf(tag: String): String? =
        tag.substringAfter('-', "").uppercase().ifEmpty { regions[languageOf(tag)]?.first() }

    /** What to ask TMDB for beside [language], the viewer's region first; null for a language with one region. */
    fun asked(language: String): String? {
        val code = languageOf(language)
        val known = regions[code] ?: return null
        return (listOfNotNull(regionOf(language)) + known).distinct().joinToString(",") { "$code-$it" }
    }

    /** 0 for the viewer's language and region, 1 for their language from elsewhere, 2 for another language. */
    private fun rank(video: TmdbVideoResult, language: String): Int {
        val region = video.iso31661?.trim()?.takeIf { it.isNotEmpty() }
        return when {
            !video.iso6391.equals(languageOf(language), ignoreCase = true) -> 2
            region == null || region.equals(regionOf(language), ignoreCase = true) -> 0
            else -> 1
        }
    }

    /** The viewer's region first, then their language from elsewhere; otherwise the order stays. */
    fun ownFirst(videos: List<TmdbVideoResult>, language: String): List<TmdbVideoResult> =
        if (asked(language) == null) videos else videos.sortedBy { rank(it, language) }

    /** The other regions stay out of a list that has a trailer or teaser of the viewer's own. */
    fun forList(videos: List<TmdbVideoResult>, language: String): List<TmdbVideoResult> {
        if (asked(language) == null) return videos
        val own = videos.filter { rank(it, language) == 0 }
        val enough = own.any { it.type.equals("Trailer", ignoreCase = true) || it.type.equals("Teaser", ignoreCase = true) }
        return if (enough) own else videos
    }
}
