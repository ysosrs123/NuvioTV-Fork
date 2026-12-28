package com.nuvio.tv.domain.model

import androidx.compose.runtime.Immutable
import com.nuvio.tv.core.util.isEpisodeFlaggedUnavailable
import com.nuvio.tv.core.util.isEpisodeReleaseAired
import com.nuvio.tv.core.util.isServerEpisodeMissing
import com.nuvio.tv.core.util.parseEpisodeReleaseInstant
import com.nuvio.tv.core.util.unavailableFlagGivesWayAt
import java.time.Clock
import java.time.Instant

@Immutable
data class Meta(
    val id: String,
    val type: ContentType,
    val rawType: String = type.toApiString(),
    val name: String,
    val poster: String?,
    val posterShape: PosterShape,
    val background: String?,
    val logo: String?,
    val description: String?,
    val releaseInfo: String?,
    val status: String? = null,
    val imdbRating: Float?,
    val genres: List<String>,
    val runtime: String?,
    val director: List<String>,
    val writer: List<String> = emptyList(),
    val cast: List<String>,
    val castMembers: List<MetaCastMember> = emptyList(),
    val videos: List<Video>,
    val productionCompanies: List<MetaCompany> = emptyList(),
    val networks: List<MetaCompany> = emptyList(),
    val ageRating: String? = null,
    val country: String?,
    val awards: String?,
    val language: String?,
    val links: List<MetaLink>,
    val trailerYtIds: List<String> = emptyList(),
    val trailerUrls: List<String> = emptyList(),
    val imdbId: String? = null,
    val slug: String? = null,
    val released: String? = null,
    val landscapePoster: String? = null,
    val rawPosterUrl: String? = null,
    val behaviorHints: MetaBehaviorHints? = null,
    val trailers: List<MetaTrailer> = emptyList(),
    val releaseDates: List<MetaReleaseDateCountry> = emptyList(),
    val hasPoster: Boolean? = null,
    val hasBackground: Boolean? = null,
    val hasLandscapePoster: Boolean? = null,
    val hasLogo: Boolean? = null,
    val hasLinks: Boolean? = null,
    val hasVideos: Boolean? = null,
    val seasonPosters: Map<Int, String> = emptyMap(),
    /** TVDB order applied to this catalogue's episodes when one was selected. */
    val episodeOrder: EpisodeOrderStatus? = null
) {
    val apiType: String
        get() = type.toApiString(rawType)

    val backdropUrl: String?
        get() = background ?: landscapePoster ?: poster

    @Volatile
    private var watchableEpisodesMemo: WatchableEpisodesMemo? = null

    /**
     * Returns the list of watchable episodes — non-special (season > 0),
     * excluding entire seasons where the first episode is not yet available
     * (either via the `available` flag or because its release date is in the future).
     */
    fun watchableEpisodes(): List<Video> = watchableEpisodes(Clock.systemDefaultZone())

    internal fun watchableEpisodes(clock: Clock): List<Video> {
        val now = clock.instant()
        watchableEpisodesMemo?.takeIf { now.isBefore(it.validUntil) }?.let { return it.episodes }
        val episodes = videos.watchableEpisodes(clock)
        val validUntil = videos.watchableEpisodesChangeAfter(now, clock)
        watchableEpisodesMemo = WatchableEpisodesMemo(episodes, validUntil)
        return episodes
    }
}

/** The next moment the watchable list can change: a release, or an add-on's unavailable flag giving way. */
private fun List<Video>.watchableEpisodesChangeAfter(now: Instant, clock: Clock): Instant {
    var next = Instant.MAX
    for (video in this) {
        parseEpisodeReleaseInstant(video.released, clock.zone)
            ?.takeIf { it.isAfter(now) && it.isBefore(next) }
            ?.let { next = it }
        if (video.available == false && !isServerEpisodeMissing(video.id, video.available)) {
            unavailableFlagGivesWayAt(video.released, clock.zone)
                ?.takeIf { it.isAfter(now) && it.isBefore(next) }
                ?.let { next = it }
        }
    }
    return next
}

private class WatchableEpisodesMemo(val episodes: List<Video>, val validUntil: Instant)

/**
 * Whether this title is marked watched as a whole, like a movie, instead of per episode: movies
 * always are, and so is any other type that is not a show (an add-on's "youtube", say) when it
 * has no episode list.
 */
fun Meta.isWatchedAsOneItem(): Boolean =
    apiType.equals("movie", ignoreCase = true) || (canMarkSingleVideoType(apiType) && videos.isEmpty())

/** Bulk history writes need one unambiguous catalogue episode per coordinate. */
internal fun Meta.supportsSeriesWatchAction(episodes: List<Video>): Boolean {
    if (apiType !in setOf("series", "tv") || episodes.isEmpty() || episodeOrder != null) return false
    val coordinates = mutableSetOf<Pair<Int, Int>>()
    return episodes.all { video ->
        val season = video.season
        val number = video.episode
        video.episodeIdentity == null && video.id.isNotBlank() && season != null && number != null &&
            coordinates.add(season to number)
    }
}

fun Meta.isSeriesWithWatchableEpisodes(): Boolean =
    isSeriesLikeType(apiType) &&
        watchableEpisodes().isNotEmpty()

/** [releaseAired] is null when the release is unknown, false while it is still ahead. */
fun List<Video>.watchableEpisodes(
    clock: Clock = Clock.systemDefaultZone(),
    releaseAired: (String?) -> Boolean? = { isEpisodeReleaseAired(it, clock) }
): List<Video> {
    val candidates = filter {
        it.season != null && it.episode != null && (it.season ?: 0) > 0
    }
    val heldBack = candidates.map {
        releaseAired(it.released) == false || isEpisodeFlaggedUnavailable(it.id, it.available, it.released, clock)
    }
    val unavailableSeasons = candidates.indices.groupBy { candidates[it].season }
        .filter { (_, indices) ->
            val first = indices.minByOrNull { candidates[it].episode ?: Int.MAX_VALUE }
                ?: return@filter false
            heldBack[first]
        }.keys
    return candidates.filterIndexed { index, video -> video.season !in unavailableSeasons && !heldBack[index] }
}

/** The episode's unavailable flag, ignored once an add-on episode has aired. */
fun Video.isFlaggedUnavailable(): Boolean = isEpisodeFlaggedUnavailable(id, available, released)

/**
 * Resolves the original content language as an ISO 639-1 code.
 * Falls back to [country]-based inference when [Meta.language] is absent.
 */
fun Meta.resolveContentLanguage(): String? {
    normalizeLanguageCode(language)?.let { return it }
    countryToLanguageCode(country)?.let { return it }
    return null
}

/** Normalize a language string (full name, ISO 639-2/3, etc.) to ISO 639-1 when possible. */
internal fun normalizeLanguageCode(language: String?): String? {
    val normalized = language?.trim()?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
    if (normalized.length == 2) return normalized
    return LANGUAGE_NORMALIZATION_MAP[normalized] ?: normalized
}

/** Best-effort mapping from country name/code to ISO 639-1 primary language. */
internal fun countryToLanguageCode(country: String?): String? {
    val normalized = country?.trim()?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
    // Direct lookup first (single country)
    COUNTRY_TO_LANGUAGE_MAP[normalized]?.let { return it }
    // Multi-country: split on comma and try the first one
    if (',' in normalized) {
        val first = normalized.substringBefore(',').trim()
        COUNTRY_TO_LANGUAGE_MAP[first]?.let { return it }
    }
    return null
}

private val LANGUAGE_NORMALIZATION_MAP = mapOf(
    // ISO 639-2 / 639-3
    "jpn" to "ja", "kor" to "ko", "zho" to "zh", "chi" to "zh",
    "fra" to "fr", "fre" to "fr", "deu" to "de", "ger" to "de",
    "ita" to "it", "spa" to "es", "por" to "pt", "rus" to "ru",
    "hin" to "hi", "tur" to "tr", "pol" to "pl", "nld" to "nl",
    "dut" to "nl", "swe" to "sv", "nor" to "no", "dan" to "da",
    "fin" to "fi", "tha" to "th", "ara" to "ar", "heb" to "he", "hbo" to "he", "iw" to "he",
    "ces" to "cs", "cze" to "cs", "ron" to "ro", "rum" to "ro",
    "hun" to "hu", "ukr" to "uk", "ell" to "el", "gre" to "el",
    "eng" to "en", "vie" to "vi", "ind" to "id", "msa" to "ms",
    "may" to "ms", "tam" to "ta", "tel" to "te", "ben" to "bn",
    // Full names
    "japanese" to "ja", "korean" to "ko", "chinese" to "zh",
    "mandarin" to "zh", "cantonese" to "zh", "french" to "fr",
    "german" to "de", "italian" to "it", "spanish" to "es",
    "portuguese" to "pt", "russian" to "ru", "hindi" to "hi",
    "turkish" to "tr", "polish" to "pl", "dutch" to "nl",
    "swedish" to "sv", "norwegian" to "no", "danish" to "da",
    "finnish" to "fi", "thai" to "th", "arabic" to "ar",
    "hebrew" to "he", "czech" to "cs", "romanian" to "ro",
    "hungarian" to "hu", "ukrainian" to "uk", "greek" to "el",
    "english" to "en", "vietnamese" to "vi", "indonesian" to "id",
    "malay" to "ms", "tamil" to "ta", "telugu" to "te",
    "bengali" to "bn"
)

private val COUNTRY_TO_LANGUAGE_MAP = mapOf(
    // ISO 3166-1 alpha-2
    "jp" to "ja", "kr" to "ko", "cn" to "zh", "tw" to "zh",
    "fr" to "fr", "de" to "de", "it" to "it", "es" to "es",
    "pt" to "pt", "br" to "pt", "ru" to "ru", "in" to "hi",
    "tr" to "tr", "pl" to "pl", "nl" to "nl", "se" to "sv",
    "no" to "no", "dk" to "da", "fi" to "fi", "th" to "th",
    "il" to "he", "cz" to "cs", "ro" to "ro", "hu" to "hu",
    "ua" to "uk", "gr" to "el",
    // ISO 3166-1 alpha-3
    "jpn" to "ja", "kor" to "ko", "chn" to "zh", "twn" to "zh",
    "fra" to "fr", "deu" to "de", "ita" to "it", "esp" to "es",
    "prt" to "pt", "bra" to "pt", "rus" to "ru", "ind" to "hi",
    "tur" to "tr", "pol" to "pl", "nld" to "nl", "swe" to "sv",
    "nor" to "no", "dnk" to "da", "fin" to "fi", "tha" to "th",
    "isr" to "he", "cze" to "cs", "rou" to "ro", "hun" to "hu",
    "ukr" to "uk", "grc" to "el",
    // Common full names
    "japan" to "ja", "south korea" to "ko", "korea" to "ko",
    "china" to "zh", "taiwan" to "zh", "france" to "fr",
    "germany" to "de", "italy" to "it", "spain" to "es",
    "portugal" to "pt", "brazil" to "pt", "russia" to "ru",
    "india" to "hi", "turkey" to "tr", "poland" to "pl",
    "netherlands" to "nl", "sweden" to "sv", "norway" to "no",
    "denmark" to "da", "finland" to "fi", "thailand" to "th",
    "israel" to "he", "romania" to "ro", "hungary" to "hu",
    "ukraine" to "uk", "greece" to "el",
    "united kingdom" to "en", "united states" to "en",
    "united states of america" to "en", "australia" to "en",
    "canada" to "en", "new zealand" to "en", "ireland" to "en",
    "us" to "en", "gb" to "en", "uk" to "en", "usa" to "en",
    "gbr" to "en", "aus" to "en", "can" to "en", "nzl" to "en",
    "irl" to "en"
)

@Immutable
data class MetaCastMember(
    val name: String,
    val character: String? = null,
    val photo: String? = null,
    val tmdbId: Int? = null
)

@Immutable
data class MetaCompany(
    val name: String,
    val logo: String? = null,
    val tmdbId: Int? = null
)

@Immutable
data class Video(
    val id: String,
    val title: String,
    val released: String?,
    val thumbnail: String?,
    val streams: List<Stream> = emptyList(),
    val season: Int?,
    val episode: Int?,
    val overview: String?,
    val runtime: Int? = null, // episode runtime in minutes
    /** Per-episode rating supplied by the addon, when it provides one. */
    val rating: Double? = null,
    val available: Boolean? = null,
    val seasonPoster: String? = null,
    /**
     * The episode on IMDb, when the addon numbers it its own way (anime catalogs restart each
     * season or count on past a thousand): its IMDb id, season and episode.
     */
    val imdbId: String? = null,
    val imdbSeason: Int? = null,
    val imdbEpisode: Int? = null,
    /** TVDB identity for this episode once resolved against the selected order. */
    val episodeIdentity: EpisodeIdentity? = null,
    /** The provider's own TVDB episode id, before selected-order translation. */
    val providerTvdbEpisodeId: Long? = null
)

@Immutable
data class MetaLink(
    val name: String,
    val category: String,
    val url: String
)

@Immutable
data class MetaBehaviorHints(
    val defaultVideoId: String? = null,
    val hasScheduledVideos: Boolean? = null
)

@Immutable
data class MetaTrailer(
    val source: String? = null,
    val type: String? = null,
    val name: String? = null,
    val ytId: String? = null,
    val lang: String? = null,
    val url: String? = null,
    val thumbnail: String? = null
) {
    val playbackKey: String?
        get() = ytId?.trim()?.takeIf(String::isNotBlank) ?: url?.trim()?.takeIf(String::isNotBlank)
}

@Immutable
data class MetaReleaseDateCountry(
    val countryCode: String,
    val releaseDates: List<MetaReleaseDate> = emptyList()
)

@Immutable
data class MetaReleaseDate(
    val certification: String? = null,
    val descriptors: List<String> = emptyList(),
    val languageCode: String? = null,
    val note: String? = null,
    val releaseDate: String? = null,
    val type: Int? = null
)