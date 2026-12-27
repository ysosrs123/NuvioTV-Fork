package com.nuvio.tv.ui.screens.home

import androidx.compose.runtime.Immutable
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.model.ScoreSource

/** What a list knows about the title it opens. The title's page starts with it. */
@Immutable
data class OpeningFacts(
    val name: String,
    val genres: List<String> = emptyList(),
    val releaseInfo: String? = null,
    val released: String? = null,
    val runtime: String? = null,
    val status: String? = null,
    val imdbRating: Float? = null,
    val ageRating: String? = null,
    val country: String? = null,
    val language: String? = null,
    val imdbId: String? = null,
    val scoreSource: ScoreSource = ScoreSource.IMDB
)

internal fun OpeningFacts.toMeta(id: String, type: String, description: String?, logo: String?): Meta = Meta(
    id = id,
    type = ContentType.fromString(type),
    rawType = type,
    name = name,
    poster = null,
    posterShape = PosterShape.POSTER,
    background = null,
    logo = logo,
    description = description,
    releaseInfo = releaseInfo,
    status = status,
    imdbRating = imdbRating,
    scoreSource = scoreSource,
    genres = genres,
    runtime = runtime,
    director = emptyList(),
    cast = emptyList(),
    videos = emptyList(),
    ageRating = ageRating,
    country = country,
    awards = null,
    language = language,
    links = emptyList(),
    imdbId = imdbId,
    released = released
)

private fun String?.orElse(other: String?): String? = this?.takeIf(String::isNotBlank) ?: other?.takeIf(String::isNotBlank)

/** The facts of a poster, [enriched] ones first. */
internal fun MetaPreview.openingFacts(enriched: MetaPreview? = null): OpeningFacts = OpeningFacts(
    name = enriched?.name.orElse(name).orEmpty(),
    genres = enriched?.genres.orEmpty().ifEmpty { genres },
    releaseInfo = enriched?.releaseInfo.orElse(releaseInfo),
    released = enriched?.released.orElse(released),
    runtime = enriched?.runtime.orElse(runtime),
    status = enriched?.status.orElse(status),
    imdbRating = enriched?.imdbRating ?: imdbRating,
    ageRating = enriched?.ageRating.orElse(ageRating),
    country = enriched?.country.orElse(country),
    language = enriched?.language.orElse(language),
    imdbId = enriched?.imdbId.orElse(imdbId),
    scoreSource = if (enriched?.imdbRating != null) enriched.scoreSource else scoreSource
)

internal fun Meta.openingFacts(): OpeningFacts = OpeningFacts(
    name = name, genres = genres, releaseInfo = releaseInfo, released = released, runtime = runtime, status = status,
    imdbRating = imdbRating, ageRating = ageRating, country = country, language = language, imdbId = imdbId,
    scoreSource = scoreSource
)

internal fun CwMetaSummary.openingFacts(): OpeningFacts = OpeningFacts(
    name = name, genres = genres, releaseInfo = releaseInfo, released = released, runtime = runtime, status = status,
    imdbRating = imdbRating, ageRating = ageRating, country = country, language = language, scoreSource = scoreSource
)

/** A card's title as Home has it in memory: the facts and the description of the show or film, never the episode's. */
internal fun HomeViewModel.openingOf(item: ContinueWatchingItem): Pair<OpeningFacts, String?>? {
    val id = item.contentId()
    val types = listOf(item.contentType(), "series", "tv").distinct().filterIndexed { index, _ -> index == 0 || item.contentType() != "movie" }
    types.firstNotNullOfOrNull { metaRepository.getCachedMeta(it, id) }?.let { return it.openingFacts() to it.description }
    return synchronized(cwMetaCache) { types.firstNotNullOfOrNull { cwMetaCache["$it:$id"] } }?.let { it.openingFacts() to it.description }
}
