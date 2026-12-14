package com.nuvio.tv.core.scout.ask

import com.nuvio.tv.domain.model.TmdbCollectionFilters
import com.nuvio.tv.domain.model.TmdbCollectionMediaType
import com.nuvio.tv.domain.model.TmdbCollectionSource
import com.nuvio.tv.domain.model.TmdbCollectionSourceType
import kotlinx.serialization.Serializable
import java.time.LocalDate

/** A saved row this short after the recipe's search keeps the AI's own list instead. */
internal const val ASK_RECIPE_FEWEST = 8
private const val MAX_KEYWORDS = 3
private const val MAX_ALL_GENRES = 2
private const val MAX_COUNTRIES = 5
private const val MAX_LAST_YEARS = 50

/** TMDB genre ids by name, films first, then series; a series has no horror, thriller, romance or history tag. */
private val GENRES: Map<String, Pair<Int?, Int?>> = mapOf(
    "action" to (28 to 10759),
    "adventure" to (12 to 10759),
    "animation" to (16 to 16),
    "comedy" to (35 to 35),
    "crime" to (80 to 80),
    "documentary" to (99 to 99),
    "drama" to (18 to 18),
    "family" to (10751 to 10751),
    "fantasy" to (14 to 10765),
    "history" to (36 to null),
    "horror" to (27 to null),
    "kids" to (10751 to 10762),
    "music" to (10402 to null),
    "mystery" to (9648 to 9648),
    "romance" to (10749 to null),
    "science fiction" to (878 to 10765),
    "thriller" to (53 to null),
    "war" to (10752 to 10768),
    "western" to (37 to 37),
    "reality" to (null to 10764)
)

enum class AskRecipeSort(val code: String) { POPULAR("popular"), BEST("best"), HIDDEN("hidden"), NEWEST("newest") }

/** What the AI wrote, before Arc checks it: genre and keyword names, not ids. */
data class AskRecipeDraft(
    val fits: Boolean,
    val series: Boolean,
    val sort: AskRecipeSort,
    val allGenres: List<String> = emptyList(),
    val anyGenres: List<String> = emptyList(),
    val leaveOutGenres: List<String> = emptyList(),
    val fromYear: Int? = null,
    val toYear: Int? = null,
    val lastYears: Int? = null,
    val countries: List<String> = emptyList(),
    val language: String? = null,
    val keywords: List<String> = emptyList()
)

/** A saved row's search, in TMDB's own ids, so the row can refill itself without the AI. */
@Serializable
data class AskRecipe(
    val series: Boolean,
    val sort: String,
    val withGenres: String? = null,
    val withoutGenres: String? = null,
    val fromYear: Int? = null,
    val toYear: Int? = null,
    val lastYears: Int? = null,
    val countries: String? = null,
    val language: String? = null,
    val keywords: String? = null
)

internal fun buildRecipePrompt(question: String, leaveOutGenres: List<String>, today: LocalDate): AskPrompt {
    val system = """
        You turn a viewer's request for films or series into a search on a film database. Answer with JSON only, in this shape:
        {"rowName":"fits=yes; type=movie; sort=popular; all=; any=; out=; from=0; to=0; last=0; countries=; language=; keywords=","includeSeen":false,"titles":[]}
        Fill rowName with these fields, separated by "; ":
        - fits: no if the request is about one person, one franchise, one studio or streaming service, asks for something the viewer has already seen such as a rewatch, or is too specific for genres and keywords to find. Otherwise yes.
        - type: movie or series.
        - sort: popular, best, hidden or newest. "Best", "greatest" or "top" means best. "Hidden gems", "underrated" or "lesser-known" means hidden. "New", "latest" or "recent" means newest. Otherwise popular.
        - all: up to 2 genres every title must have. any: genres where one is enough; leave any empty when all is used. out: genres to leave out. Use only these names: ${GENRES.keys.joinToString(", ")}.
        - A mood is not a keyword: turn it into genres. Feel-good means any=comedy,family,romance,animation. Dark means any=crime,drama,thriller,mystery. Funny means all=comedy. Scary means all=horror.
        - from, to: years, 0 when not asked. last: for "the last N years" put N in last, not years in from. Today is $today.
        - countries: two-letter country codes, only when the request names where it was made. language: a two-letter language code, only when the request names the language it is spoken in.
        - keywords: up to 3 short English keywords for themes or settings, such as heist, time travel, small town. Never a title, a person or a mood. "Films like X" means keywords for X's themes and its genres, never X itself.
    """.trimIndent()
    val user = buildString {
        append("Request: ").append(question.trim().take(ASK_MAX_QUESTION))
        leaveOutGenres.takeIf { it.isNotEmpty() }?.let { append("\nGenres the viewer leaves out: ").append(it.joinToString(", ")) }
    }
    return AskPrompt(system, user)
}

internal fun parseRecipeDraft(text: String): AskRecipeDraft? {
    val line = parseSummary(text) ?: return null
    val fields = line.split(';').mapNotNull { part ->
        val key = part.substringBefore('=', "").trim().lowercase()
        if (key.isEmpty()) null else key to part.substringAfter('=').trim()
    }.toMap()
    fun list(key: String) = fields[key].orEmpty().split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
    fun year(key: String) = fields[key]?.toIntOrNull()?.takeIf { it > 0 }
    val type = fields["type"]?.lowercase() ?: return null
    if (type != "movie" && type != "series") return null
    return AskRecipeDraft(
        fits = fields["fits"]?.lowercase() == "yes",
        series = type == "series",
        sort = AskRecipeSort.entries.firstOrNull { it.code == fields["sort"]?.lowercase() } ?: AskRecipeSort.POPULAR,
        allGenres = list("all"),
        anyGenres = list("any"),
        leaveOutGenres = list("out"),
        fromYear = year("from"),
        toYear = year("to"),
        lastYears = year("last"),
        countries = list("countries"),
        language = fields["language"]?.trim()?.lowercase()?.ifEmpty { null },
        keywords = list("keywords")
    )
}

/**
 * Everything the AI wrote is checked here: unknown genres, codes and keywords are dropped. Null when the search would be
 * wrong (a genre series cannot be asked for) or too broad to be the request (nothing left but "popular films").
 */
sealed interface AskRecipeResult {
    data class Made(val recipe: AskRecipe) : AskRecipeResult
    /** The AI answered: this request is not a search, so the row keeps being asked weekly. */
    data object None : AskRecipeResult
    /** No answer this time (no key, no network, clock not set): try again later. */
    data object TryLater : AskRecipeResult
}

internal fun AskRecipeDraft.toRecipe(keywordIds: Map<String, Int>, thisYear: Int): AskRecipe? {
    if (!fits) return null
    fun id(name: String): Int? = GENRES[name]?.let { if (series) it.second else it.first }
    if (allGenres.any { id(it) == null }) return null
    val all = allGenres.mapNotNull(::id).distinct().take(MAX_ALL_GENRES)
    val any = anyGenres.mapNotNull(::id).distinct().filterNot { it in all }
    val out = leaveOutGenres.mapNotNull(::id).distinct().filterNot { it in all || it in any }
    val with = if (all.isNotEmpty()) all.joinToString(",") else any.joinToString("|")
    val words = keywords.mapNotNull { keywordIds[it] }.distinct().take(MAX_KEYWORDS)
    val codes = countries.map(String::uppercase).filter { it.length == 2 && it.all(Char::isLetter) }.distinct().take(MAX_COUNTRIES)
    val lang = language?.takeIf { it.length == 2 && it.all(Char::isLetter) }
    if (with.isEmpty() && words.isEmpty() && codes.isEmpty() && lang == null) return null
    if (anyGenres.isNotEmpty() && any.isEmpty() && all.isEmpty() && words.isEmpty()) return null
    val years = 1900..thisYear + 1
    return AskRecipe(
        series = series,
        sort = sort.code,
        withGenres = with.ifEmpty { null },
        withoutGenres = out.joinToString(",").ifEmpty { null },
        fromYear = fromYear?.takeIf { it in years && lastYears == null },
        toYear = toYear?.takeIf { it in years && lastYears == null },
        lastYears = lastYears?.coerceAtMost(MAX_LAST_YEARS),
        countries = codes.joinToString("|").ifEmpty { null },
        language = lang,
        keywords = words.joinToString("|").ifEmpty { null }
    )
}

/** "The last ten years" moves on with the calendar; vote floors keep best and hidden gems to titles people rated. */
internal fun AskRecipe.source(title: String, today: LocalDate): TmdbCollectionSource {
    val from = lastYears?.let { today.year - it } ?: fromYear
    val to = toYear?.coerceAtMost(today.year)
    val floor = when (sort) {
        AskRecipeSort.BEST.code -> if (series) 300 else 1000
        AskRecipeSort.NEWEST.code -> 20
        else -> if (series) 50 else 100
    }
    val newest = sort == AskRecipeSort.NEWEST.code
    return TmdbCollectionSource(
        sourceType = TmdbCollectionSourceType.DISCOVER,
        title = title,
        mediaType = if (series) TmdbCollectionMediaType.TV else TmdbCollectionMediaType.MOVIE,
        sortBy = when (sort) {
            AskRecipeSort.BEST.code, AskRecipeSort.HIDDEN.code -> "vote_average.desc"
            AskRecipeSort.NEWEST.code -> if (series) "first_air_date.desc" else "primary_release_date.desc"
            else -> "popularity.desc"
        },
        filters = TmdbCollectionFilters(
            withGenres = withGenres,
            withoutGenres = withoutGenres,
            releaseDateGte = from?.let { "$it-01-01" },
            releaseDateLte = if (newest) today.toString() else to?.let { "$it-12-31" },
            voteCountGte = floor,
            voteCountLte = if (sort == AskRecipeSort.HIDDEN.code) (if (series) 500 else 1500) else null,
            withOriginCountry = countries,
            withOriginalLanguage = language,
            withKeywords = keywords
        )
    )
}
