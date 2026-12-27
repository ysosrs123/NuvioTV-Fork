package com.nuvio.tv.data.repository

import com.nuvio.tv.core.util.parseEpisodeReleaseLocalDate
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.Video
import java.time.temporal.ChronoUnit
import kotlin.math.abs

private const val SAME_EPISODE_DAYS = 2L
private val SHOW_IDS = listOf("tt", "tmdb:", "tvdb:")

/** How much of a show an answer holds. A media server's add-on lists only what its library has. */
internal enum class ShowPart { WHOLE, HAS_GAPS, STARTS_LATE }

private val Video.number: Pair<Int, Int>?
    get() = season?.let { s -> episode?.let { s to it } }

private fun List<Video>.regular(): List<Video> = filter { it.number != null && it.season!! > 0 }

/**
 * [ShowPart.STARTS_LATE] when a first season or first episodes are missing, [ShowPart.HAS_GAPS] when only numbers in
 * between are. Ids of anime catalogs name one season of a show, so those count as whole.
 */
internal fun Meta.showPart(): ShowPart {
    if (!expectsEpisodes() || SHOW_IDS.none { id.startsWith(it, ignoreCase = true) }) return ShowPart.WHOLE
    val seasons = videos.regular().groupBy({ it.season!! }, { it.episode!! }).toSortedMap()
    if (seasons.isEmpty()) return ShowPart.WHOLE
    var part = ShowPart.WHOLE
    var expected = 1
    var lastEpisode = 0
    for ((season, numbers) in seasons) {
        val first = numbers.min()
        val last = numbers.max()
        // Some shows count on through the seasons.
        if (season != expected || (first > 1 && first != lastEpisode + 1)) return ShowPart.STARTS_LATE
        if (numbers.toSet().size < last - first + 1) part = ShowPart.HAS_GAPS
        expected = season + 1
        lastEpisode = last
    }
    return part
}

/** No logo and few facts: what a media server's add-on tells about a title. */
internal fun Meta.isThin(): Boolean =
    logo.isNullOrBlank() && listOf(ageRating, status, country, runtime).count { it.isNullOrBlank() } >= 2

/** Fills what this answer leaves empty from [other]; nothing it says is replaced. Episodes stay as they are. */
internal fun Meta.filledFrom(other: Meta): Meta = copy(
    name = name.ifBlank { other.name },
    poster = poster.or(other.poster),
    background = background.or(other.background),
    logo = logo.or(other.logo),
    description = description.or(other.description),
    releaseInfo = releaseInfo.or(other.releaseInfo),
    released = released.or(other.released),
    status = status.or(other.status),
    imdbRating = imdbRating ?: other.imdbRating,
    scoreSource = if (imdbRating != null) scoreSource else other.scoreSource,
    genres = genres.ifEmpty { other.genres },
    runtime = runtime.or(other.runtime),
    director = director.ifEmpty { other.director },
    writer = writer.ifEmpty { other.writer },
    cast = cast.ifEmpty { other.cast },
    castMembers = castMembers.ifEmpty { other.castMembers },
    productionCompanies = productionCompanies.ifEmpty { other.productionCompanies },
    networks = networks.ifEmpty { other.networks },
    ageRating = ageRating.or(other.ageRating),
    country = country.or(other.country),
    awards = awards.or(other.awards),
    language = language.or(other.language),
    links = links.ifEmpty { other.links },
    imdbId = imdbId.or(other.imdbId),
    landscapePoster = landscapePoster.or(other.landscapePoster),
    trailers = trailers.ifEmpty { other.trailers },
    trailerYtIds = trailerYtIds.ifEmpty { other.trailerYtIds },
    seasonPosters = other.seasonPosters + seasonPosters
)

/**
 * This answer with the seasons and episodes [other] knows on top. An episode in both keeps this answer's id and data.
 * When the numbering doesn't fit, the longer list stands on its own.
 */
internal fun Meta.joinedWith(other: Meta): Meta {
    val filled = filledFrom(other)
    val mine = videos.regular()
    val theirs = other.videos.regular()
    if (theirs.isEmpty()) return filled
    val known = theirs.associateBy { it.number!! }
    if (!numberingFits(mine, known)) {
        return if (theirs.size > mine.size) filled.withVideos(other.videos) else filled
    }
    val own = mine.associateBy { it.number!! }
    val specials = joinSpecials(videos.filter { it.number == null || it.season == 0 }, other.videos.filter { it.number == null || it.season == 0 })
    val episodes = theirs.map { episode -> own[episode.number!!]?.filledFrom(episode) ?: episode } +
        mine.filter { it.number!! !in known }
    return filled.withVideos(specials + episodes.sortedWith(compareBy({ it.season }, { it.episode })))
}

/** Whether seasons or episodes are still missing after the other add-ons answered, so TMDB's list is worth asking for. */
internal fun Meta.stillLacksEpisodes(others: Meta?): Boolean =
    (others?.let(::joinedWith) ?: this).showPart() != ShowPart.WHOLE

/** What an open page shows once [parts] came in after it, or null when they add nothing. */
internal fun Meta.withLateParts(vararg parts: Meta?): Meta? =
    parts.filterNotNull().fold(this, Meta::joinedWith).takeIf { it != this }

/** The season an open page keeps when seasons come in beside it; null when it is gone and the page chooses anew. */
internal fun seasonKept(onScreen: Int, seasons: List<Int>): Int? = onScreen.takeIf { it in seasons }

private fun Meta.withVideos(all: List<Video>): Meta = copy(videos = all, hasVideos = all.isNotEmpty())

private fun numberingFits(mine: List<Video>, known: Map<Pair<Int, Int>, Video>): Boolean {
    val last = known.keys.maxWith(compareBy({ it.first }, { it.second }))
    val order = compareBy<Pair<Int, Int>>({ it.first }, { it.second })
    if (mine.any { it.number!! !in known && order.compare(it.number!!, last) < 0 }) return false
    val dated = mine.mapNotNull { episode -> known[episode.number!!]?.let { daysApart(episode, it) } }
    return dated.isEmpty() || dated.count { it <= SAME_EPISODE_DAYS } * 2 > dated.size
}

/** Specials are numbered differently everywhere, so one counts as the same only with its date or its title. */
private fun joinSpecials(mine: List<Video>, theirs: List<Video>): List<Video> {
    if (theirs.isEmpty()) return mine
    val own = mine.filter { it.number != null }.associateBy { it.number }
    return theirs.map { special ->
        val same = special.number?.let(own::get)?.takeIf { candidate ->
            daysApart(candidate, special)?.let { it <= SAME_EPISODE_DAYS } ?: candidate.title.equals(special.title, ignoreCase = true)
        }
        same?.filledFrom(special) ?: special
    }
}

private fun daysApart(a: Video, b: Video): Long? {
    val first = parseEpisodeReleaseLocalDate(a.released) ?: return null
    val second = parseEpisodeReleaseLocalDate(b.released) ?: return null
    return abs(ChronoUnit.DAYS.between(first, second))
}

private fun Video.filledFrom(other: Video): Video = copy(
    title = title.ifBlank { other.title },
    released = released.or(other.released),
    thumbnail = thumbnail.or(other.thumbnail),
    overview = overview.or(other.overview),
    runtime = runtime ?: other.runtime,
    rating = rating ?: other.rating,
    seasonPoster = seasonPoster.or(other.seasonPoster),
    imdbId = imdbId ?: other.imdbId,
    imdbSeason = imdbSeason ?: other.imdbSeason,
    imdbEpisode = imdbEpisode ?: other.imdbEpisode
)

private fun String?.or(other: String?): String? = takeIf { !it.isNullOrBlank() } ?: other
