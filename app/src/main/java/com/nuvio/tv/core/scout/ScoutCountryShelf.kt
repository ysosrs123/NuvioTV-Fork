package com.nuvio.tv.core.scout

import android.content.Context
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.ratinglimit.ratingLimitGateOrNull
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.data.local.ScoutStore
import com.nuvio.tv.data.local.TmdbSettingsDataStore
import com.nuvio.tv.data.local.WatchedSeriesStateHolder
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbDiscoverResult
import com.nuvio.tv.domain.model.ScoutExclusions
import com.nuvio.tv.domain.model.ScoutPick
import com.nuvio.tv.domain.model.TmdbCollectionFilters
import com.nuvio.tv.domain.model.WatchedItem
import com.nuvio.tv.domain.model.WatchedTitlesMode
import com.nuvio.tv.domain.model.scoutExclusionName
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.time.LocalDate
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

enum class ScoutCountryRow(val code: String) { TOP("top"), CINEMA("cinema"), MADE("made") }

/** A row with fewer titles than this for the country is not shown. */
const val SCOUT_COUNTRY_FEWEST = 10
const val SCOUT_COUNTRY_TOP_SIZE = 10
const val SCOUT_COUNTRY_ROW_MOST = 20
internal const val SCOUT_COUNTRY_TOP_YEARS = 2L
internal const val SCOUT_COUNTRY_CINEMA_WEEKS = 6L
internal const val SCOUT_COUNTRY_KEPT_MS = 24L * 60 * 60 * 1000
internal const val SCOUT_COUNTRY_RETRY_MS = 15L * 60 * 1000
private const val KEPT_ENTRIES = 4
private const val FLATRATE = "flatrate"
private const val THEATRICAL = "2|3"
private val THEATRICAL_TYPES = setOf(2, 3)
private const val POPULAR = "popularity.desc"
private const val SERIES_PEOPLE_MEAN = "10763,10764,10766,10767"
private const val HORROR = "27"
private const val DATES_AT_ONCE = 3
private const val FINISHED_WAIT_MS = 1_500L

/** A title as TMDB gave it for a row, with what the row is ordered and labelled by. */
@JsonClass(generateAdapter = true)
data class ScoutCountryCandidate(val pick: ScoutPick, val popularity: Double = 0.0, val opened: String? = null)

/** A title as the row shows it. */
data class ScoutCountryTitle(val pick: ScoutPick, val rank: Int? = null, val watched: Boolean = false, val opened: String? = null)

/** What TMDB is asked for one row. Region and release type narrow cinema films to the country's own opening dates. */
internal data class ScoutCountryQuery(
    val movie: TmdbCollectionFilters?,
    val tv: TmdbCollectionFilters?,
    val monetization: String? = null,
    val region: String? = null,
    val releaseType: String? = null,
    val openedFrom: String? = null,
    val openedTo: String? = null
)

private fun TmdbCollectionFilters.family(movie: Boolean, country: String): TmdbCollectionFilters {
    val (ratingCountry, rating) = scoutFamilyRating(if (movie) ScoutSide.MOVIE else ScoutSide.SERIES, country)
    val leftOut = (withoutGenres.orEmpty().split(',') + HORROR).filter { it.isNotBlank() }.distinct().joinToString(",")
    return copy(certificationCountry = ratingCountry, certificationLte = rating, withoutGenres = leftOut)
}

internal fun scoutCountryQuery(row: ScoutCountryRow, country: String, today: LocalDate, family: Boolean): ScoutCountryQuery {
    val code = country.uppercase(Locale.ROOT)
    return when (row) {
        ScoutCountryRow.TOP -> {
            val from = today.minusYears(SCOUT_COUNTRY_TOP_YEARS).toString()
            val movie = TmdbCollectionFilters(watchRegion = code, releaseDateGte = from, releaseDateLte = today.toString())
            val tv = TmdbCollectionFilters(watchRegion = code, releaseDateGte = from, releaseDateLte = today.toString(), withoutGenres = SERIES_PEOPLE_MEAN)
            ScoutCountryQuery(
                movie = if (family) movie.family(true, code) else movie,
                tv = if (family) tv.family(false, code) else tv,
                monetization = FLATRATE
            )
        }
        ScoutCountryRow.CINEMA -> {
            val movie = TmdbCollectionFilters()
            ScoutCountryQuery(
                movie = if (family) movie.family(true, code) else movie,
                tv = null,
                region = code,
                releaseType = THEATRICAL,
                openedFrom = today.minusWeeks(SCOUT_COUNTRY_CINEMA_WEEKS).toString(),
                openedTo = today.toString()
            )
        }
        ScoutCountryRow.MADE -> {
            val slice = ScoutAnswers(family = family, tunes = setOf(ScoutTune.FROM_COUNTRY)).slice(today, code)
            ScoutCountryQuery(movie = slice.movie, tv = slice.tv)
        }
    }
}

/** Films and series in one list, most popular first; a title in both pages counts once. */
internal fun scoutCountryMerge(movies: List<ScoutCountryCandidate>, series: List<ScoutCountryCandidate>): List<ScoutCountryCandidate> =
    (movies + series).distinctBy { it.pick.key }.sortedByDescending { it.popularity }

/**
 * What a row may hold before the rating limit looks at it. The Top 10 is a chart: it keeps what the profile has seen
 * and leaves out only what it was told never to show (Not for me, left-out genres and languages). The other rows leave
 * out everything Scout does.
 */
internal fun scoutCountryCandidates(
    row: ScoutCountryRow,
    candidates: List<ScoutCountryCandidate>,
    neverShow: ScoutExclusions,
    scoutLeavesOut: ScoutExclusions
): List<ScoutCountryCandidate> {
    val out = if (row == ScoutCountryRow.TOP) neverShow else scoutLeavesOut
    return candidates.filterNot { out.blocks(it.pick) }
}

/** What Watched titles on Hide leaves out of the Top 10, as on Home: watched films and shows watched to the end. */
internal class ScoutFinished(private val films: ScoutExclusions, private val shows: ScoutExclusions) {
    fun has(pick: ScoutPick): Boolean = (if (pick.tv) shows else films).blocks(pick)
}

internal fun scoutFinished(
    history: List<WatchedItem>,
    movieIds: Set<String>,
    seriesIds: Set<String>,
    tmdbFor: (imdbId: String, tv: Boolean) -> Int?
): ScoutFinished {
    fun marks(ids: Set<String>, type: String) = ScoutExclusions(
        names = history.filter { it.contentId in ids && (it.contentType.trim().lowercase() == "movie") == (type == "movie") }
            .map { scoutExclusionName(it.title, it.releaseInfo) }.toSet(),
        tmdbKeys = scoutTmdbKeys(ids.map { it to type }, tmdbFor)
    )
    return ScoutFinished(films = marks(movieIds, "movie"), shows = marks(seriesIds, "series"))
}

/**
 * The row as shown: the Top 10 numbered and its watched titles marked, and nothing at all when too few are left.
 * What [finished] holds is taken out after the numbering, so the others keep their place in the chart.
 */
internal fun scoutCountryShown(
    row: ScoutCountryRow,
    fitting: List<ScoutCountryCandidate>,
    watched: ScoutExclusions,
    finished: ScoutFinished? = null
): List<ScoutCountryTitle> {
    val most = if (row == ScoutCountryRow.TOP) SCOUT_COUNTRY_TOP_SIZE else SCOUT_COUNTRY_ROW_MOST
    val kept = fitting.take(most)
    if (kept.size < SCOUT_COUNTRY_FEWEST) return emptyList()
    return kept.mapIndexed { index, candidate ->
        if (row == ScoutCountryRow.TOP) ScoutCountryTitle(candidate.pick, rank = index + 1, watched = watched.blocks(candidate.pick))
        else ScoutCountryTitle(candidate.pick, opened = candidate.opened)
    }.filterNot { finished?.has(it.pick) == true }
}

/** One row from what TMDB gave: Scout's leave-outs, then the profile's rating limit, then the row's own rules. */
internal suspend fun scoutCountryRowFor(
    row: ScoutCountryRow,
    candidates: List<ScoutCountryCandidate>,
    neverShow: ScoutExclusions,
    scoutLeavesOut: ScoutExclusions,
    watched: ScoutExclusions,
    limit: ScoutLimit?,
    finished: ScoutFinished? = null
): List<ScoutCountryTitle> {
    val allowed = scoutCountryCandidates(row, candidates, neverShow, scoutLeavesOut)
    val most = if (row == ScoutCountryRow.TOP) SCOUT_COUNTRY_TOP_SIZE else SCOUT_COUNTRY_ROW_MOST
    val fitting = scoutKeepFitting(limit, allowed, most) { "tmdb:${it.pick.tmdbId}" to if (it.pick.tv) "series" else "movie" }
    return scoutCountryShown(row, fitting, watched, finished)
}

/** The day a film opened in the country's cinemas: its earliest theatrical date there. */
internal fun scoutCountryOpened(dates: List<Pair<Int?, String?>>): String? =
    dates.filter { (type, date) -> type != null && type in THEATRICAL_TYPES && !date.isNullOrBlank() }
        .mapNotNull { it.second?.take(10) }
        .minOrNull()

internal fun scoutCountryKey(country: String, language: String, family: Boolean): String =
    "${country.uppercase(Locale.ROOT)}|$language|${if (family) "f" else "x"}"

internal fun scoutCountryKeptFresh(at: Long, now: Long): Boolean = now - at in 0 until SCOUT_COUNTRY_KEPT_MS

/** One row as TMDB last gave it, and when. */
@JsonClass(generateAdapter = true)
data class ScoutCountryKeptRow(val at: Long, val titles: List<ScoutCountryCandidate>)

@JsonClass(generateAdapter = true)
data class ScoutCountryKept(val rows: Map<String, ScoutCountryKeptRow> = emptyMap()) {
    val newest: Long get() = rows.values.maxOfOrNull { it.at } ?: 0L
}

@JsonClass(generateAdapter = true)
data class ScoutCountryKeptFile(val entries: Map<String, ScoutCountryKept> = emptyMap())

/** One row saved under its key; the newest few keys stay, old rows included, so an offline day still has something. */
internal fun Map<String, ScoutCountryKept>.withKeptRow(key: String, row: ScoutCountryRow, kept: ScoutCountryKeptRow): Map<String, ScoutCountryKept> {
    val entry = (this[key] ?: ScoutCountryKept()).let { it.copy(rows = it.rows + (row.code to kept)) }
    return (this + (key to entry)).entries.sortedByDescending { it.value.newest }.take(KEPT_ENTRIES).associate { it.key to it.value }
}

internal enum class ScoutCountryFetch { KEPT, ASK, WAIT }

/** A row kept today is used as it is; after a failed ask the row waits a while before TMDB is asked again. */
internal fun scoutCountryFetch(keptAt: Long?, failedAt: Long?, now: Long): ScoutCountryFetch = when {
    keptAt != null && scoutCountryKeptFresh(keptAt, now) -> ScoutCountryFetch.KEPT
    failedAt != null && now - failedAt in 0 until SCOUT_COUNTRY_RETRY_MS -> ScoutCountryFetch.WAIT
    else -> ScoutCountryFetch.ASK
}

/** What TMDB gave, or, when it could not be reached, the last copy kept whatever its age; true when it failed. */
internal fun scoutCountryAfterAsk(fresh: List<ScoutCountryCandidate>?, old: ScoutCountryKeptRow?): Pair<List<ScoutCountryCandidate>, Boolean> =
    if (fresh != null) fresh to false else old?.titles.orEmpty() to true

/** The rows and whether any of them could not be asked for, so a failure is not taken for an empty country. */
data class ScoutCountryShelfResult(val rows: Map<ScoutCountryRow, List<ScoutCountryTitle>>, val failed: Boolean)

/** A failure that leaves nothing keeps the rows already on screen for the same country, so an open page stays open. */
internal fun scoutCountryNextRows(
    shown: Map<ScoutCountryRow, List<ScoutCountryTitle>>,
    shownCountry: String,
    result: ScoutCountryShelfResult?,
    country: String
): Map<ScoutCountryRow, List<ScoutCountryTitle>> = when {
    result == null -> shown
    result.failed && result.rows.isEmpty() && shownCountry == country -> shown
    else -> result.rows
}

/**
 * The country's three rows from TMDB. Each row is asked for once a day per country, language and Family night, and
 * kept on disk; what the profile has seen and its rating limit are applied each time the rows are read.
 */
@Singleton
class ScoutCountryShelfSource @Inject constructor(
    @ApplicationContext private val context: Context,
    private val tmdbApi: TmdbApi,
    private val tmdbSettings: TmdbSettingsDataStore,
    private val finder: ScoutPicksFinder,
    private val engine: ScoutEngine,
    private val store: ScoutStore,
    private val layout: LayoutPreferenceDataStore,
    private val finishedShows: WatchedSeriesStateHolder
) {
    private val adapter = Moshi.Builder().build().adapter(ScoutCountryKeptFile::class.java)
    private val file get() = File(context.filesDir, "scout/country_rows.json")
    private val lock = Mutex()
    @Volatile private var kept: Map<String, ScoutCountryKept>? = null
    private val failedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    suspend fun shelf(country: String, family: Boolean, today: LocalDate = LocalDate.now()): ScoutCountryShelfResult {
        if (country.isBlank()) return ScoutCountryShelfResult(emptyMap(), failed = false)
        val language = tmdbSettings.settings.first().language
        val (raw, failed) = rows(country, language, family, today)
        if (raw.values.all { it.isEmpty() }) return ScoutCountryShelfResult(emptyMap(), failed)
        val scoutLeavesOut = finder.exclusions()
        val neverShow = ScoutExclusions().withNotForMe(store.current()).copy(minRating = 0f)
        val watched = engine.watchedMarks()
        val finished = finishedToHide()
        val limit = scoutRowLimit(ratingLimitGateOrNull(context), family)
        val shown = ScoutCountryRow.entries.associateWith { row ->
            withContext(Dispatchers.Default) { scoutCountryRowFor(row, raw[row].orEmpty(), neverShow, scoutLeavesOut, watched, limit, finished) }
        }.filterValues { it.isNotEmpty() }
        return ScoutCountryShelfResult(shown, failed)
    }

    /** Null while Watched titles is not on Hide, or when the lists take too long: then nothing is hidden on a guess. */
    private suspend fun finishedToHide(): ScoutFinished? {
        if (layout.watchedTitlesMode.first() != WatchedTitlesMode.HIDE) return null
        return withTimeoutOrNull(FINISHED_WAIT_MS) {
            finishedShows.loadFromDisk()
            engine.finished(finishedShows.fullyWatchedSeriesIds.first())
        }
    }

    /** Each row on its own: kept today, asked for, or, when TMDB cannot be reached, the last copy whatever its age. */
    private suspend fun rows(country: String, language: String, family: Boolean, today: LocalDate): Pair<Map<ScoutCountryRow, List<ScoutCountryCandidate>>, Boolean> {
        val key = scoutCountryKey(country, language, family)
        val entry = restore()[key]
        val results = coroutineScope {
            ScoutCountryRow.entries.map { row ->
                async {
                    val old = entry?.rows?.get(row.code)
                    val failKey = "$key|${row.code}"
                    when (scoutCountryFetch(old?.at, failedAt[failKey], System.currentTimeMillis())) {
                        ScoutCountryFetch.KEPT -> Triple(row, old?.titles.orEmpty(), false)
                        ScoutCountryFetch.WAIT -> Triple(row, old?.titles.orEmpty(), true)
                        ScoutCountryFetch.ASK -> {
                            val fresh = fetch(row, country, language, family, today)
                            if (fresh != null) {
                                failedAt.remove(failKey)
                                save(key, row, ScoutCountryKeptRow(System.currentTimeMillis(), fresh))
                            } else {
                                failedAt[failKey] = System.currentTimeMillis()
                            }
                            val (titles, failed) = scoutCountryAfterAsk(fresh, old)
                            Triple(row, titles, failed)
                        }
                    }
                }
            }.awaitAll()
        }
        return results.associate { it.first to it.second } to results.any { it.third }
    }

    private suspend fun restore(): Map<String, ScoutCountryKept> {
        kept?.let { return it }
        return lock.withLock {
            kept ?: withContext(Dispatchers.IO) {
                runCatching { adapter.fromJson(file.readText())?.entries }.getOrNull().orEmpty()
            }.also { kept = it }
        }
    }

    private suspend fun save(key: String, row: ScoutCountryRow, entry: ScoutCountryKeptRow) = lock.withLock {
        val next = (kept ?: emptyMap()).withKeptRow(key, row, entry)
        kept = next
        withContext(Dispatchers.IO) {
            runCatching {
                file.parentFile?.mkdirs()
                file.writeText(adapter.toJson(ScoutCountryKeptFile(next)))
            }
        }
    }

    /** One page of films and one of series, or null when TMDB could not be reached, so nothing half-made is kept. */
    private suspend fun fetch(row: ScoutCountryRow, country: String, language: String, family: Boolean, today: LocalDate): List<ScoutCountryCandidate>? {
        val query = scoutCountryQuery(row, country, today, family)
        val found = coroutineScope {
            val movies = query.movie?.let { f -> async { discover(f, false, query, language) } }
            val series = query.tv?.let { f -> async { discover(f, true, query, language) } }
            listOf(movies?.await(), series?.await())
        }
        if (query.movie != null && found[0] == null || query.tv != null && found[1] == null) return null
        val merged = scoutCountryMerge(found[0].orEmpty(), found[1].orEmpty())
        return if (row == ScoutCountryRow.CINEMA) withOpeningDates(merged, country) else merged
    }

    private suspend fun withOpeningDates(films: List<ScoutCountryCandidate>, country: String): List<ScoutCountryCandidate> {
        val code = country.uppercase(Locale.ROOT)
        val gate = Semaphore(DATES_AT_ONCE)
        val key = BuildConfig.TMDB_API_KEY
        return coroutineScope {
            films.take(SCOUT_COUNTRY_ROW_MOST).map { film ->
                async {
                    gate.withPermit {
                        val dates = runCatching { tmdbApi.getMovieReleaseDates(film.pick.tmdbId, key) }.getOrNull()?.body()?.results.orEmpty()
                            .firstOrNull { it.iso31661 == code }?.releaseDates.orEmpty()
                        film.copy(opened = scoutCountryOpened(dates.map { it.type to it.releaseDate }))
                    }
                }
            }.awaitAll()
        }
    }

    private suspend fun discover(f: TmdbCollectionFilters, tv: Boolean, query: ScoutCountryQuery, language: String): List<ScoutCountryCandidate>? {
        val key = BuildConfig.TMDB_API_KEY
        val response = runCatching {
            if (tv) tmdbApi.discoverTv(
                apiKey = key, language = language, sortBy = POPULAR,
                firstAirDateLte = f.releaseDateLte, firstAirDateGte = f.releaseDateGte,
                voteCountGte = f.voteCountGte, voteAverageGte = f.voteAverageGte,
                withGenres = f.withGenres, withoutGenres = f.withoutGenres,
                withOriginCountry = f.withOriginCountry, withOriginalLanguage = f.withOriginalLanguage,
                watchRegion = f.watchRegion, withWatchMonetizationTypes = query.monetization?.takeIf { f.watchRegion != null },
                certificationCountry = f.certificationCountry, certificationLte = f.certificationLte
            ) else tmdbApi.discoverCountryMovies(
                apiKey = key, language = language, sortBy = POPULAR,
                releaseDateLte = f.releaseDateLte, releaseDateGte = f.releaseDateGte,
                voteCountGte = f.voteCountGte, voteAverageGte = f.voteAverageGte,
                withGenres = f.withGenres, withoutGenres = f.withoutGenres,
                withOriginCountry = f.withOriginCountry, withOriginalLanguage = f.withOriginalLanguage,
                watchRegion = f.watchRegion, withWatchMonetizationTypes = query.monetization?.takeIf { f.watchRegion != null },
                certificationCountry = f.certificationCountry, certificationLte = f.certificationLte,
                region = query.region, withReleaseType = query.releaseType,
                regionalReleaseGte = query.openedFrom, regionalReleaseLte = query.openedTo
            )
        }.getOrNull()?.takeIf { it.isSuccessful } ?: return null
        return response.body()?.results.orEmpty().mapNotNull { it.toCandidate(tv) }
    }
}

internal fun TmdbDiscoverResult.toCandidate(tv: Boolean): ScoutCountryCandidate? =
    toPick(tv)?.let { ScoutCountryCandidate(it, popularity ?: 0.0) }
