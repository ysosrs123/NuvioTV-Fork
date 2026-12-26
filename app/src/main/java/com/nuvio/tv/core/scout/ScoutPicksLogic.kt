package com.nuvio.tv.core.scout

import com.nuvio.tv.domain.model.SCOUT_IMPORTED_SEEDS
import com.nuvio.tv.domain.model.SCOUT_MAX_NEGATIVE_SEEDS
import com.nuvio.tv.domain.model.SCOUT_MIN_SEEDS
import com.nuvio.tv.domain.model.importWeight
import com.nuvio.tv.domain.model.limitImported
import com.nuvio.tv.domain.model.ScoutExclusions
import com.nuvio.tv.domain.model.ScoutPick
import com.nuvio.tv.domain.model.ScoutRating
import com.nuvio.tv.domain.model.ScoutRatingEntry
import com.nuvio.tv.domain.model.ScoutSeed
import com.nuvio.tv.domain.model.ScoutTasteRow
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.model.SCOUT_MIN_RATING
import com.nuvio.tv.domain.model.meetsScoutMinimum
import com.nuvio.tv.domain.model.WatchedItem
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

private const val LOVE = 6.0
private const val LIKE = 3.0
private const val REWATCHED = 4.0
private const val FINISHED = 1.0
private const val STOPPED = -1.0
private const val WATCHING = 0.5
private const val NOT_FOR_ME = -3.0
private const val DECAY = 0.97
private const val STOPPED_AFTER_MS = 14L * 24 * 60 * 60 * 1000
private const val STOPPED_FILM_SHARE = 0.2f
private const val STOPPED_EPISODES = 2
private const val RANK_DEPTH = 40.0
private const val MIN_VOTES = 50
const val SCOUT_PICKS_SEEDS = 20
private const val KEYWORD_SCALE = 200.0
private const val MAX_DOT_PENALTY = -0.2
private const val AWARD_BONUS = 0.25

private const val WEIGHT_RANK = 1.0
private const val WEIGHT_RATING = 0.15
private const val WEIGHT_KEYWORDS = 3.0
private const val WEIGHT_PEOPLE = 0.5
private const val WEIGHT_LANGUAGE = 0.15
private const val WEIGHT_COUNTRY = 0.075
private const val WEIGHT_LANGUAGE_LOCAL = 1.0
private const val WEIGHT_COUNTRY_LOCAL = 0.4
private const val FEW_KEYWORDS = 5
private const val SPARSE_SHARE = 0.5
private const val WEIGHT_APPETITE = 0.12
private const val WEIGHT_AGE = 0.6
private const val AGE_MIN_TITLES = 5
private const val AGE_SHARE_BELOW = 0.2
private const val AGE_HIGHEST_FLOOR = 2
private const val CEILING_MIN_TITLES = 3
private const val CEILING_HIGHEST = 1
private const val CEILING_ABOVE_SHARE = 0.05
private const val CEILING_COVER = 0.95
private val KIDS_GENRES = setOf(10751, 10762)
private val NOT_FOR_KIDS_GENRES = setOf(27, 53, 80, 10752, 10768)

private const val MAX_SAME_SERIES = 1
private const val MAX_SAME_PERSON = 3
private const val SAME_KEYWORDS = 0.45
private const val SAME_CHECK_LAST = 30

const val SCOUT_STRETCH_EVERY = 5
private const val STRETCH_START = 20
private const val STRETCH_WINDOW = 120
private const val STRETCH_RATING = 7f
private const val STRETCH_VOTES = 100
private const val AVOID_LANGUAGE_MIN_TITLES = 2

const val SCOUT_ROWS_MAX = 3
private const val FRESH_MIN_VOTES = 20
private const val FRESH_MATCH_WORDS = 2
private const val FRESH_MIN_MATCHES = 8
private const val FRESH_ROW_ITEMS = 30
private const val ROW_MIN_TITLES = 3
const val SCOUT_TASTE_ROW_MIN_PICKS = 8
private const val JOIN_SCORE = 1.2
private const val SHARED_GENRE = 1.5
private const val SHARED_LANGUAGE = 1.0

internal val SKIP_KEYWORDS = setOf(
    "based on novel or book", "woman director", "aftercreditsstinger", "duringcreditsstinger", "sequel", "duplicate"
)

/** Every title the profile has a signal for, newest first. Love > rewatched > Like > finished; stopped early is a mild minus. */
fun scoutSignals(
    watched: List<WatchedItem>,
    started: List<WatchProgress>,
    ratings: Collection<ScoutRatingEntry>,
    now: Long
): List<ScoutSeed> {
    val byId = ratings.associateBy { it.title.id }
    val startedById = started.filter { it.contentId.isNotBlank() }.groupBy { it.contentId }
    val latest = watched.filter { it.contentId.isNotBlank() }.groupBy { it.contentId }.map { (_, items) ->
        val newest = items.maxBy { it.watchedAt }
        val episodes = items.filter { it.episode != null }.distinctBy { it.season to it.episode }.size
        Triple(newest, episodes, newest.watchedAt)
    }.sortedByDescending { it.third }
    val fromHistory = latest.mapIndexed { index, (item, episodes, at) ->
        val tv = item.contentType.isTv()
        val rated = byId[item.contentId]?.rating
        val again = !tv && startedById[item.contentId].orEmpty().any { it.lastWatched > at }
        val weight = when {
            rated != null -> rated.weight()
            again -> REWATCHED
            tv && episodes in 1..STOPPED_EPISODES && now - at > STOPPED_AFTER_MS -> STOPPED
            else -> FINISHED
        }
        ScoutSeed(item.contentId, tv, item.title, weight * DECAY.pow(index), index)
    }
    val known = fromHistory.map { it.contentId }.toSet()
    val ratedOnly = ratings.limitImported(SCOUT_IMPORTED_SEEDS).filter { it.title.id !in known }.sortedByDescending { it.ratedAt }
        .map { ScoutSeed(it.title.id, it.title.type.isTv(), it.title.name, it.rating.weight() * it.importWeight(), null) }
    val rated = known + ratedOnly.map { it.contentId }
    val stoppedFilms = startedById.filterKeys { it !in rated }.mapNotNull { (id, rows) ->
        val row = rows.maxBy { it.lastWatched }
        val share = when {
            row.duration > 0 -> row.position.toFloat() / row.duration
            row.progressPercent != null -> row.progressPercent / 100f
            else -> return@mapNotNull null
        }
        val tv = row.contentType.isTv()
        val quit = now - row.lastWatched > STOPPED_AFTER_MS &&
            (if (tv) rows.distinctBy { it.season to it.episode }.size <= STOPPED_EPISODES else share < STOPPED_FILM_SHARE)
        if (quit) ScoutSeed(id, tv, row.name, STOPPED, null) else null
    }
    return fromHistory + ratedOnly + stoppedFilms
}

/** Titles being watched that have no other signal yet, newest first, each lighter than a finished one. */
fun scoutWatchingSeeds(started: List<WatchProgress>, signals: List<ScoutSeed>): List<ScoutSeed> {
    val known = signals.map { it.contentId }.toSet()
    return started.filter { it.contentId.isNotBlank() && it.contentId !in known }
        .groupBy { it.contentId }
        .map { (_, rows) -> rows.maxBy { it.lastWatched } }
        .sortedByDescending { it.lastWatched }
        .mapIndexed { index, row -> ScoutSeed(row.contentId, row.contentType.isTv(), row.name, WATCHING * DECAY.pow(index), null) }
}

/** With too few finished or rated titles, what the profile is watching fills in. */
fun scoutSignalSeeds(signals: List<ScoutSeed>, watching: List<ScoutSeed> = emptyList()): List<ScoutSeed> {
    val positive = signals.filter { it.weight > 0 }.sortedByDescending { it.weight }.take(SCOUT_PICKS_SEEDS)
    val lighter = if (positive.size < SCOUT_MIN_SEEDS) watching.filter { it.weight > 0 }.take(SCOUT_PICKS_SEEDS - positive.size) else emptyList()
    val negative = signals.filter { it.weight < 0 }.sortedBy { it.weight }.take(SCOUT_MAX_NEGATIVE_SEEDS)
    return positive + lighter + negative
}

private fun ScoutRating.weight() = when (this) {
    ScoutRating.LOVE -> LOVE
    ScoutRating.LIKE -> LIKE
    ScoutRating.NOT_FOR_ME -> NOT_FOR_ME
}

private fun String.isTv() = trim().lowercase() in setOf("series", "tv", "show", "tvshow", "anime")

/** What the profile's titles have in common, weighted by how much each one counts. */
class ScoutTasteVector(
    val keywords: Map<String, Double>,
    val keywordIds: Map<String, Int>,
    val people: Map<Int, Double>,
    val personNames: Map<Int, String>,
    val lovedPeople: Set<Int>,
    val languages: Map<String, Double>,
    val countries: Map<String, Double>,
    val total: Double,
    val logVotesMean: Double,
    val logVotesSd: Double,
    val ageFloor: Int? = null,
    val avoidedLanguages: Set<String> = emptySet(),
    val genres: Map<Int, Double> = emptyMap()
) {
    /** How much of the profile's weight is in titles not made in English, 0 to 1. */
    val localShare: Double = (languages.filterKeys { it != "en" }.values.filter { it > 0 }.sum() / total).coerceIn(0.0, 1.0)

    /** How close a title's genres come to the profile's favourite one, 0 to 1. */
    fun genreFit(titleGenres: List<Int>): Double {
        val top = genres.values.maxOrNull()?.takeIf { it > 0 } ?: return 0.0
        return titleGenres.maxOfOrNull { (genres[it] ?: 0.0) / top }?.coerceIn(0.0, 1.0) ?: 0.0
    }

    fun topKeywords(frequency: Map<String, Int>, count: Int): List<String> = keywords.entries.filter { it.value > 0 }
        .sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value * rarity(it.key, frequency) }.thenBy { it.key })
        .take(count).map { it.key }

    fun topPeople(count: Int): List<Int> = people.entries.filter { it.value > 0 }
        .sortedWith(compareByDescending<Map.Entry<Int, Double>> { it.value }.thenBy { it.key }).take(count).map { it.key }
}

private fun rarity(keyword: String, frequency: Map<String, Int>) = ln(1 + KEYWORD_SCALE / (1 + (frequency[keyword] ?: 0)))

fun ScoutTasteTitle.usefulKeywords(): List<ScoutKeyword> = keywords.filter { it.name !in SKIP_KEYWORDS }

fun ScoutTasteTitle.allCrew(): List<ScoutTastePerson> = people.filter { it.crew } + writers

/** 0 is for everyone, 1 PG, 2 teens (M in Australia), 3 adults. Anything else counts as unknown. */
fun scoutAgeLevel(certification: String?, tv: Boolean): Int? = if (tv) when (certification) {
    "TV-Y", "TV-Y7", "TV-G" -> 0
    "TV-PG" -> 1
    "TV-14" -> 2
    "TV-MA" -> 3
    else -> null
} else when (certification) {
    "G" -> 0
    "PG" -> 1
    "PG-13" -> 2
    "R", "NC-17" -> 3
    else -> null
}

/**
 * Each country's own ratings on the same four levels, for the countries whose TMDB ratings were checked to fit them.
 * Ratings with an age of 15 or more count as adult, as the US R does.
 */
private val LOCAL_AGE_LEVELS: Map<String, Map<String, Int>> = mapOf(
    "AU" to mapOf("P" to 0, "C" to 0, "G" to 0, "PG" to 1, "M" to 2, "MA15+" to 3, "AV15+" to 3, "R18+" to 3, "X18+" to 3),
    "NZ" to mapOf("G" to 0, "PG" to 1, "M" to 2, "R13" to 2, "RP13" to 2, "R15" to 3, "R16" to 3, "RP16" to 3, "R18" to 3, "RP18" to 3),
    "GB" to mapOf("U" to 0, "PG" to 1, "12A" to 2, "12" to 2, "15" to 3, "18" to 3, "R18" to 3),
    "IE" to mapOf("G" to 0, "PG" to 1, "12A" to 2, "12" to 2, "15A" to 3, "15" to 3, "16" to 3, "18" to 3),
    "CA" to mapOf("G" to 0, "PG" to 1, "14A" to 2, "14+" to 2, "18A" to 3, "18+" to 3, "R" to 3, "C" to 0, "C8" to 1),
    "DE" to mapOf("0" to 0, "6" to 1, "12" to 2, "16" to 3, "18" to 3),
    "AT" to mapOf("0" to 0, "6" to 1, "10" to 1, "12" to 2, "14" to 2, "16" to 3, "18" to 3),
    "NL" to mapOf("AL" to 0, "6" to 1, "9" to 1, "12" to 2, "14" to 2, "16" to 3, "18" to 3),
    "FR" to mapOf("U" to 0, "TP" to 0, "10" to 1, "12" to 2, "16" to 3, "18" to 3),
    "ES" to mapOf("A" to 0, "APTA" to 0, "TP" to 0, "7" to 1, "10" to 1, "12" to 2, "13" to 2, "16" to 3, "18" to 3),
    "IT" to mapOf("T" to 0, "6+" to 1, "14+" to 2, "VM14" to 2, "18+" to 3, "VM18" to 3),
    "BR" to mapOf("L" to 0, "10" to 1, "12" to 2, "14" to 2, "16" to 3, "18" to 3),
    "SE" to mapOf("Btl" to 0, "7" to 1, "11" to 2, "15" to 3),
    "DK" to mapOf("A" to 0, "7" to 1, "11" to 2, "15" to 3),
    "NO" to mapOf("A" to 0, "6" to 1, "9" to 1, "12" to 2, "15" to 3, "18" to 3),
    "FI" to mapOf("S" to 0, "K-7" to 1, "K-12" to 2, "K-16" to 3, "K-18" to 3),
    "KR" to mapOf("ALL" to 0, "All" to 0, "12" to 2, "15" to 3, "18" to 3, "19" to 3),
    "JP" to mapOf("G" to 0, "PG12" to 1, "R15+" to 3, "R18+" to 3),
    "IN" to mapOf("U" to 0, "UA" to 1, "UA 7+" to 1, "UA 13+" to 2, "UA 16+" to 3, "A" to 3),
    "MX" to mapOf("AA" to 0, "A" to 0, "B" to 2, "B-15" to 3, "C" to 3, "D" to 3)
)

/** A rating of the viewer's own country on Scout's levels, or null where that country or rating is not known. */
fun scoutLocalAgeLevel(country: String, certification: String?): Int? =
    certification?.trim()?.takeIf { it.isNotEmpty() }?.let { LOCAL_AGE_LEVELS[country.uppercase()]?.get(it) }

/** The viewer's own country's rating where it is known, otherwise the US one. */
fun scoutAgeLevelIn(country: String, tv: Boolean, ratingIn: (String) -> List<String>): Int? {
    val code = country.uppercase()
    if (code != "US") ratingIn(code).firstNotNullOfOrNull { scoutLocalAgeLevel(code, it) }?.let { return it }
    return ratingIn("US").firstNotNullOfOrNull { scoutAgeLevel(it, tv) }
}

/** The lowest level this profile really watches. Below it a pick is pushed down, never removed. */
fun scoutAgeFloor(ages: List<Pair<Int, Double>>): Int? {
    if (ages.size < AGE_MIN_TITLES) return null
    val total = ages.sumOf { it.second }
    var seen = 0.0
    for (level in 0 until AGE_HIGHEST_FLOOR) {
        seen += ages.filter { it.first == level }.sumOf { it.second }
        if (seen > AGE_SHARE_BELOW * total) return level
    }
    return AGE_HIGHEST_FLOOR
}

/**
 * The highest level a profile that watches only young titles really watches, or null when teen or adult
 * titles carry more than a trace of its weight. Above it a pick is removed.
 */
fun scoutAgeCeiling(ages: List<Pair<Int, Double>>): Int? {
    val counted = ages.filter { it.second > 0 }
    if (counted.size < CEILING_MIN_TITLES) return null
    val total = counted.sumOf { it.second }
    if (counted.filter { it.first > CEILING_HIGHEST }.sumOf { it.second } > CEILING_ABOVE_SHARE * total) return null
    var seen = 0.0
    for (level in 0 until CEILING_HIGHEST) {
        seen += counted.filter { it.first == level }.sumOf { it.second }
        if (seen >= CEILING_COVER * total) return level
    }
    return CEILING_HIGHEST
}

/** Under a ceiling a title of unknown level stays only when it is a family or kids title. */
fun scoutWithinCeiling(pick: ScoutPick, level: Int?, ceiling: Int?): Boolean = when {
    ceiling == null -> true
    level != null -> level <= ceiling
    else -> pick.genres.any { it in KIDS_GENRES } && pick.genres.none { it in NOT_FOR_KIDS_GENRES }
}

fun scoutTasteVector(items: List<Pair<ScoutTasteTitle, Double>>, ratedLove: Set<String> = emptySet()): ScoutTasteVector {
    val keywords = HashMap<String, Double>()
    val ids = HashMap<String, Int>()
    val people = HashMap<Int, Double>()
    val names = HashMap<Int, String>()
    val loved = HashSet<Int>()
    val languages = HashMap<String, Double>()
    val countries = HashMap<String, Double>()
    val genres = HashMap<Int, Double>()
    val notForMe = HashMap<String, Double>()
    val notForMeCount = HashMap<String, Int>()
    val logs = ArrayList<Double>()
    var total = 0.0
    items.forEach { (title, weight) ->
        if (weight > 0) {
            total += weight
            title.usefulKeywords().forEach { keywords.merge(it.name, weight, Double::plus); if (it.id > 0) ids[it.name] = it.id }
            title.allCrew().distinctBy { it.id }.forEach {
                people.merge(it.id, weight, Double::plus)
                names[it.id] = it.name
                if (title.contentId in ratedLove) loved += it.id
            }
            title.language?.let { languages.merge(it, weight, Double::plus) }
            title.countries.forEach { countries.merge(it, weight, Double::plus) }
            title.genres.distinct().forEach { genres.merge(it, weight, Double::plus) }
            title.votes?.let { logs += log10(it + 10.0) }
        } else if (weight < 0) {
            title.usefulKeywords().forEach { keywords.merge(it.name, weight * 0.5, Double::plus) }
            title.language?.let {
                notForMe.merge(it, -weight, Double::plus)
                notForMeCount.merge(it, 1, Int::plus)
            }
        }
    }
    val mean = if (logs.isEmpty()) 3.0 else logs.average()
    val sd = if (logs.size > 1) max(0.4, sqrt(logs.sumOf { (it - mean) * (it - mean) } / logs.size)) else 0.8
    val ages = items.filter { it.second > 0 }.mapNotNull { (title, weight) -> title.ageLevel?.let { it to weight } }
    val avoided = notForMeCount.filter { (language, count) ->
        count >= AVOID_LANGUAGE_MIN_TITLES && (languages[language] ?: 0.0) < notForMe.getValue(language)
    }.keys
    return ScoutTasteVector(keywords, ids, people, names, loved, languages, countries, total.coerceAtLeast(1.0), mean, sd, scoutAgeFloor(ages), avoided, genres)
}

/** A title Trakt suggested, once its TMDB facts are known. No poster, no pick. */
fun ScoutTasteTitle.toScoutPick(tmdbId: Int, tv: Boolean): ScoutPick? = ScoutPick(
    tmdbId = tmdbId,
    tv = tv,
    name = name ?: return null,
    poster = poster ?: return null,
    backdrop = backdrop,
    overview = overview,
    released = released,
    rating = rating,
    votes = votes,
    genres = genres,
    language = language
)

/** Adds a pick's share to its score for each seed that suggested it; extra sources are seeds with no name. */
fun scoutTally(results: List<Pair<ScoutSeed, List<ScoutPick>>>, exclusions: ScoutExclusions): Map<String, Pair<ScoutPick, Double>> {
    val scores = LinkedHashMap<String, Double>()
    val picks = HashMap<String, ScoutPick>()
    val best = HashMap<String, Double>()
    results.forEach { (seed, list) ->
        list.forEachIndexed { rank, pick ->
            val share = seed.weight * max(0.05, 1.0 - rank / RANK_DEPTH)
            scores.merge(pick.key, share, Double::plus)
            picks.putIfAbsent(pick.key, pick)
            if (seed.weight > 0 && seed.name.isNotBlank() && share > (best[pick.key] ?: 0.0)) {
                best[pick.key] = share
                picks[pick.key] = pick.copy(seedName = seed.name)
            }
        }
    }
    return scores.filterValues { it > 0 }.mapNotNull { (key, score) ->
        val pick = picks.getValue(key)
        if (exclusions.blocks(pick) || (pick.votes ?: 0) < MIN_VOTES) null else key to (pick to score)
    }.toMap()
}

/** TMDB's "people also liked" list for one title, in its own order, without what rates under the minimum. */
fun scoutBecauseRow(titles: List<ScoutPick>, limit: Int, minRating: Float = SCOUT_MIN_RATING, suitable: (ScoutPick) -> Boolean): List<ScoutPick> =
    titles.filter { pick -> pick.withTrustedRating().let { it.meetsScoutMinimum(minRating) && suitable(it) } }.take(limit)

/** TMDB's own lists hold titles with a handful of votes; such a rating says nothing yet, high or low. */
private fun ScoutPick.withTrustedRating(): ScoutPick = if ((votes ?: 0) < MIN_VOTES) copy(rating = null) else this

fun scoutScore(pick: ScoutPick, rank: Double, facts: ScoutTasteTitle?, taste: ScoutTasteVector, frequency: Map<String, Int>, keywordNorm: Double, appetite: Boolean = true): Double {
    var score = WEIGHT_RANK * sqrt(rank) + WEIGHT_RATING * (pick.rating ?: 0f) / 10.0
    if (facts != null) {
        val own = facts.usefulKeywords().map { it.name }
        val matched = if (own.isEmpty()) 0.0 else {
            val dot = own.filter { it in taste.keywords }.sumOf { taste.keywords.getValue(it) * rarity(it, frequency).pow(2) }
            val size = sqrt(own.sumOf { rarity(it, frequency).pow(2) }).coerceAtLeast(1.0)
            max(MAX_DOT_PENALTY, dot / (keywordNorm * size))
        }
        score += WEIGHT_KEYWORDS * (if (matched < 0.0) matched else max(matched, scoutSparseKeywordFit(facts, own.size, taste)))
        val crew = facts.allCrew().distinctBy { it.id }
        if (crew.isNotEmpty() && taste.people.isNotEmpty()) {
            val top = taste.people.values.max().coerceAtLeast(1e-6)
            score += WEIGHT_PEOPLE * min(1.0, crew.sumOf { max(0.0, taste.people[it.id] ?: 0.0) } / top)
        }
        val local = taste.localShare
        facts.language?.let { score += (WEIGHT_LANGUAGE + WEIGHT_LANGUAGE_LOCAL * local) * (taste.languages[it] ?: 0.0) / taste.total }
        score += (WEIGHT_COUNTRY + WEIGHT_COUNTRY_LOCAL * local) *
            (facts.countries.maxOfOrNull { taste.countries[it] ?: 0.0 } ?: 0.0) / taste.total
        val level = facts.ageLevel
        val floor = taste.ageFloor
        if (level != null && floor != null && level < floor) score -= WEIGHT_AGE * (floor - level)
    }
    if (!appetite) return score
    val votes = facts?.votes ?: pick.votes ?: 0
    val z = (log10(votes + 10.0) - taste.logVotesMean) / taste.logVotesSd
    return score - WEIGHT_APPETITE * z * z
}

/**
 * TMDB keywords are tagged mostly for English-language titles. A title in another language with only a few of them is
 * judged on genre and on how much of the profile is in its language instead, so it is not pushed down for missing tags.
 */
/** TMDB's language code as a Locale: TMDB uses "cn" for Cantonese, which is not an ISO code. */
fun scoutLanguageLocale(code: String): java.util.Locale = java.util.Locale(if (code == "cn") "yue" else code)

internal fun scoutSparseKeywordFit(facts: ScoutTasteTitle, keywordCount: Int, taste: ScoutTasteVector): Double {
    val language = facts.language ?: return 0.0
    if (language == "en" || keywordCount >= FEW_KEYWORDS) return 0.0
    val languageShare = ((taste.languages[language] ?: 0.0) / taste.total).coerceIn(0.0, 1.0)
    return SPARSE_SHARE * taste.genreFit(facts.genres) * languageShare
}

fun scoutKeywordNorm(taste: ScoutTasteVector, frequency: Map<String, Int>): Double =
    sqrt(taste.keywords.entries.filter { it.value > 0 }.sumOf { (it.value * rarity(it.key, frequency)).pow(2) }).coerceAtLeast(1.0)

fun scoutReRank(
    tally: Map<String, Pair<ScoutPick, Double>>,
    facts: Map<String, ScoutTasteTitle>,
    taste: ScoutTasteVector,
    lookups: Int,
    awarded: Set<String> = emptySet()
): List<ScoutPick> {
    val ranked = tally.values.sortedByDescending { it.second + 0.3 * (it.first.rating ?: 0f) / 10.0 }
    val head = ranked.take(lookups)
    val frequency = HashMap<String, Int>()
    facts.values.forEach { title -> title.usefulKeywords().forEach { frequency.merge(it.name, 1, Int::plus) } }
    val norm = scoutKeywordNorm(taste, frequency)
    val top = head.maxOfOrNull { it.second }?.coerceAtLeast(1e-6) ?: 1.0
    val scored = head.map { (pick, score) ->
        pick to scoutScore(pick, score / top, facts[pick.key], taste, frequency, norm) + (if (pick.key in awarded) AWARD_BONUS else 0.0)
    }.sortedByDescending { it.second }.map { it.first }
    return scored + ranked.drop(lookups).map { it.first }
}

/** New or trending titles in the order they came, re-sorted by taste. A row with too little in common with the profile stays hidden. */
fun scoutFreshRow(
    titles: List<ScoutPick>,
    facts: Map<String, ScoutTasteTitle>,
    taste: ScoutTasteVector,
    frequency: Map<String, Int>,
    exclusions: ScoutExclusions,
    skip: Set<String>
): List<ScoutPick> {
    val usable = titles.distinctBy { it.key }.filter { it.key !in skip && !exclusions.blocks(it) && (it.votes ?: 0) >= FRESH_MIN_VOTES }
    val matches = usable.count { pick ->
        val fact = facts[pick.key] ?: return@count false
        fact.usefulKeywords().count { (taste.keywords[it.name] ?: 0.0) > 0 } >= FRESH_MATCH_WORDS ||
            fact.allCrew().any { (taste.people[it.id] ?: 0.0) > 0 }
    }
    if (matches < FRESH_MIN_MATCHES) return emptyList()
    val norm = scoutKeywordNorm(taste, frequency)
    val sorted = usable.mapIndexed { index, pick ->
        pick to scoutScore(pick, 1.0 / (1 + index), facts[pick.key], taste, frequency, norm, appetite = false)
    }.sortedByDescending { it.second }.map { it.first }
    return scoutLimitDuplicates(sorted, facts).take(FRESH_ROW_ITEMS).map { scoutWithReason(it, facts[it.key], taste, frequency) }
}

/** At most one of a film series, three by one person, and nothing that shares nearly all its keywords with a pick above it. */
fun scoutLimitDuplicates(picks: List<ScoutPick>, facts: Map<String, ScoutTasteTitle>): List<ScoutPick> {
    val kept = ArrayList<ScoutPick>()
    val later = ArrayList<ScoutPick>()
    val series = HashMap<Int, Int>()
    val person = HashMap<Int, Int>()
    val keptWords = ArrayList<Set<String>>()
    picks.forEach { pick ->
        val fact = facts[pick.key]
        val words = fact?.usefulKeywords()?.map { it.name }?.toSet().orEmpty()
        val crew = fact?.allCrew()?.distinctBy { it.id }.orEmpty()
        val repeat = fact?.collection?.let { (series[it] ?: 0) >= MAX_SAME_SERIES } == true ||
            crew.any { (person[it.id] ?: 0) >= MAX_SAME_PERSON } ||
            (words.isNotEmpty() && keptWords.takeLast(SAME_CHECK_LAST).any { other ->
                val union = (words + other).size
                union > 0 && (words intersect other).size.toDouble() / union >= SAME_KEYWORDS
            })
        if (repeat) {
            later += pick
        } else {
            kept += pick
            keptWords += words
            fact?.collection?.let { series.merge(it, 1, Int::plus) }
            crew.forEach { person.merge(it.id, 1, Int::plus) }
        }
    }
    return kept + later
}

/**
 * Every fifth place goes to a well rated pick from outside the profile's main language or main genres,
 * never in a language the profile keeps marking Not for me.
 */
fun scoutAddStretch(picks: List<ScoutPick>, facts: Map<String, ScoutTasteTitle>, taste: ScoutTasteVector): List<ScoutPick> {
    val mainLanguage = taste.languages.maxByOrNull { it.value }?.key
    val common = picks.take(STRETCH_START + 10).flatMap { it.genres }.groupingBy { it }.eachCount()
        .entries.sortedByDescending { it.value }.take(2).map { it.key }.toSet()
    val stretches = picks.take(STRETCH_WINDOW).drop(STRETCH_START).filter { pick ->
        val language = facts[pick.key]?.language ?: pick.language
        (pick.rating ?: 0f) >= STRETCH_RATING && (pick.votes ?: 0) >= STRETCH_VOTES && language !in taste.avoidedLanguages &&
            (language != mainLanguage || pick.genres.none { it in common })
    }.iterator()
    val used = HashSet<String>()
    val out = ArrayList<ScoutPick>(picks.size)
    picks.forEach { pick ->
        if (pick.key in used) return@forEach
        if ((out.size + 1) % SCOUT_STRETCH_EVERY == 0 && stretches.hasNext()) {
            val extra = stretches.next()
            if (used.add(extra.key)) out += extra.copy(stretch = true)
        }
        if (used.add(pick.key)) out += pick
    }
    return out
}

/** The plainest true reason: a loved or often watched person, then a keyword the profile keeps coming back to. */
fun scoutWithReason(pick: ScoutPick, fact: ScoutTasteTitle?, taste: ScoutTasteVector, frequency: Map<String, Int>): ScoutPick {
    if (fact == null) return pick
    val person = fact.allCrew().distinctBy { it.id }.filter { (taste.people[it.id] ?: 0.0) > 0 }
        .maxByOrNull { taste.people.getValue(it.id) }
    val keyword = fact.usefulKeywords().map { it.name }.filter { (taste.keywords[it] ?: 0.0) > 0 && (frequency[it] ?: 0) >= 2 }
        .maxByOrNull { taste.keywords.getValue(it) * rarity(it, frequency) }
    return pick.copy(
        whyPerson = person?.name,
        whyLoved = person != null && person.id in taste.lovedPeople,
        whyKeyword = keyword
    )
}

/** A row named after a genre holds only that genre. Series ids count as their film equivalent. */
fun scoutInRowGenre(picks: List<ScoutPick>, genre: Int?): List<ScoutPick> =
    if (genre == null) picks else picks.filter { pick -> pick.genres.any { scoutCanonicalGenre(it) == genre } }

/** A short genre row is filled from the profile's other picks in that genre, best first. */
fun scoutTopUpRow(row: List<ScoutPick>, picks: List<ScoutPick>, genre: Int?, most: Int): List<ScoutPick> {
    if (row.size >= most) return row
    val have = row.mapTo(HashSet()) { it.key }
    return row + scoutInRowGenre(picks, genre).filter { have.add(it.key) }.take(most - row.size)
}

/** The first keyword most of the row's titles really carry, or none, so the row is just its genre. */
fun scoutRowKeyword(keywords: List<String>, picks: List<ScoutPick>, facts: Map<String, ScoutTasteTitle>): String? =
    keywords.firstOrNull { word ->
        picks.count { pick -> facts[pick.key]?.usefulKeywords()?.any { it.name == word } == true } * 2 > picks.size
    }

/** A taste keeps its Home position and on or off state as long as it stays the same genre and language. */
fun scoutWithRowIds(rows: List<ScoutTasteRow>): List<ScoutTasteRow> {
    val used = HashMap<String, Int>()
    return rows.map { row ->
        val base = "${row.genre ?: 0}_${row.language ?: "x"}"
        val count = used.merge(base, 1, Int::plus) ?: 1
        row.copy(id = if (count == 1) base else "${base}_$count")
    }
}

class ScoutTasteGroup(val titles: List<Pair<ScoutTasteTitle, Double>>) {
    val genre: Int? = titles.flatMap { (title, weight) -> title.genres.map { it to weight } }
        .groupBy({ it.first }, { it.second }).maxByOrNull { it.value.sum() }?.key
    val language: String? = titles.mapNotNull { (title, weight) -> title.language?.let { it to weight } }
        .groupBy({ it.first }, { it.second }).maxByOrNull { it.value.sum() }?.key
}

/** Starts from the strongest title; each next one joins the group it shares the most with, or starts a new one. */
fun scoutTasteGroups(items: List<Pair<ScoutTasteTitle, Double>>, count: Int = SCOUT_ROWS_MAX): List<ScoutTasteGroup> {
    class Group(first: ScoutTasteTitle, weight: Double) {
        val titles = arrayListOf(first to weight)
        val words = first.usefulKeywords().map { it.name }.toMutableSet()
        val genres = first.genres.toSet()
        val language = first.language
    }
    val positive = items.filter { it.second > 0 }
    val seen = HashMap<String, Int>()
    positive.forEach { (title, _) -> title.usefulKeywords().forEach { seen.merge(it.name, 1, Int::plus) } }
    val groups = ArrayList<Group>()
    positive.sortedByDescending { it.second }.forEach { (title, weight) ->
        val words = title.usefulKeywords().map { it.name }
        var best: Group? = null
        var bestScore = 0.0
        groups.forEach { group ->
            val score = words.filter { it in group.words }.sumOf { 1.0 / (seen[it] ?: 1) } +
                (if (title.genres.any { it in group.genres }) SHARED_GENRE else 0.0) +
                (if (title.language == group.language && title.language != "en") SHARED_LANGUAGE else 0.0)
            if (score > bestScore) {
                best = group
                bestScore = score
            }
        }
        val join = best?.takeIf { bestScore >= JOIN_SCORE || groups.size >= count } ?: groups.firstOrNull()?.takeIf { groups.size >= count }
        if (join != null) {
            join.titles += title to weight
            join.words += words
        } else {
            groups += Group(title, weight)
        }
    }
    return groups.filter { it.titles.size >= ROW_MIN_TITLES }.map { ScoutTasteGroup(it.titles) }
}

/** Shown on enough different days over at least two weeks and never opened: rests for three months. */
@com.squareup.moshi.JsonClass(generateAdapter = true)
data class ScoutShown(val days: Int = 1, val first: Long = 0L, val last: Long = 0L)

private const val SHOWN_DAYS = 5
private const val SHOWN_SPAN_MS = 14L * 24 * 60 * 60 * 1000
private const val RESTS_MS = 90L * 24 * 60 * 60 * 1000
private const val DAY_MS = 24L * 60 * 60 * 1000

fun scoutShownToday(old: ScoutShown?, now: Long): ScoutShown = when {
    old == null -> ScoutShown(1, now, now)
    now / DAY_MS == old.last / DAY_MS -> old
    else -> old.copy(days = old.days + 1, last = now)
}

fun scoutResting(shown: Map<String, ScoutShown>, opened: Set<String>, now: Long): Set<String> =
    shown.filter { (key, entry) ->
        key !in opened && entry.days >= SHOWN_DAYS && entry.last - entry.first >= SHOWN_SPAN_MS && now - entry.last < RESTS_MS
    }.keys

/**
 * TMDB keys ("movie:603", "tv:1399") for titles given by content id and type: TMDB ids as they are, IMDb ids through
 * [tmdbFor]. Episode ids such as "tt0944947:1:2" count as their show.
 */
fun scoutTmdbKeys(titles: List<Pair<String, String>>, tmdbFor: (imdbId: String, tv: Boolean) -> Int?): Set<String> =
    titles.flatMapTo(HashSet()) { (id, type) -> scoutIdKeys(listOf(id), type, tmdbFor).filterNot { it.startsWith("imdb:") } }

/**
 * Every id a title is known by: "imdb:tt0133093", and its TMDB key ("movie:603", "tv:1399") when it has a TMDB id or
 * [tmdbFor] knows one for its IMDb id. Episode ids such as "tt0944947:1:2" count as their show.
 */
fun scoutIdKeys(ids: List<String?>, type: String, tmdbFor: (imdbId: String, tv: Boolean) -> Int?): Set<String> {
    val tv = type.trim().lowercase() != "movie"
    val prefix = if (tv) "tv:" else "movie:"
    val keys = HashSet<String>()
    ids.forEach { raw ->
        val clean = raw?.trim()?.removePrefix("imdb:") ?: return@forEach
        when {
            clean.startsWith("tmdb:") ->
                clean.removePrefix("tmdb:").substringBefore(':').takeIf { it.isNotBlank() }?.let { keys += prefix + it }
            clean.startsWith("tt") -> {
                val imdb = clean.substringBefore(':')
                keys += "imdb:$imdb"
                tmdbFor(imdb, tv)?.let { keys += prefix + it }
            }
        }
    }
    return keys
}
