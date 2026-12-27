package com.nuvio.tv.core.calendar

import com.nuvio.tv.data.remote.dto.TvMazeEpisodeDto
import com.nuvio.tv.data.remote.dto.TvMazeScheduledEpisodeDto
import com.nuvio.tv.data.remote.dto.TvMazeShowDto
import com.squareup.moshi.JsonReader
import com.squareup.moshi.Moshi
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okio.BufferedSource

/** A show found in TVmaze's full schedule, with its dated episodes and what the date rules need to know about it. */
data class CalendarScheduledShow(val id: Int, val dates: CalendarShowDates)

/** The ids a show can be found by at TVmaze. */
fun calendarTvMazeAliases(ids: CalendarIds): List<String> =
    listOfNotNull(ids.imdb?.let { "imdb:$it" }, ids.tvdb?.let { "tvdb:$it" })

private const val HEAD_START_MIN_SHOWS = 20
private const val EPISODES_PER_CHECK = 50
private val HEAD_START_EVERY: Duration = Duration.ofHours(24)
private val HEAD_START_RETRY: Duration = Duration.ofHours(1)

/**
 * The aliases to look for in TVmaze's full schedule, or none when it is not worth its size: fewer than
 * [HEAD_START_MIN_SHOWS] shows without any date, or read within the last day.
 */
fun calendarHeadStartWanted(
    records: List<CalendarTitleRecord>,
    lastAtMs: Long,
    now: Instant,
    lastFailedAtMs: Long = 0L
): Set<String> {
    val nowMs = now.toEpochMilli()
    if (lastAtMs in 1..nowMs && nowMs - lastAtMs < HEAD_START_EVERY.toMillis()) return emptySet()
    if (lastFailedAtMs in 1..nowMs && nowMs - lastFailedAtMs < HEAD_START_RETRY.toMillis()) return emptySet()
    val waiting = records.filter { it.neverRead() && calendarTvMazeAliases(it.ids).isNotEmpty() }
    if (waiting.size < HEAD_START_MIN_SHOWS) return emptySet()
    return waiting.flatMapTo(HashSet()) { calendarTvMazeAliases(it.ids) }
}

private fun CalendarTitleRecord.neverRead(): Boolean =
    type == CalendarTitleType.SERIES && fetchedAtMs == 0L && sources.values.all { it.isEmpty() }

/**
 * Gives shows never read before their dates from the schedule. They stay due: the normal read follows with the air times
 * and everything else, and replaces these dates. A show the schedule does not list is left as it is.
 */
fun List<CalendarTitleRecord>.withHeadStart(shows: List<CalendarScheduledShow>, now: Instant): List<CalendarTitleRecord> {
    if (shows.isEmpty()) return this
    val byAlias = HashMap<String, CalendarScheduledShow>()
    shows.forEach { show -> calendarTvMazeAliases(show.dates.ids).forEach { byAlias.putIfAbsent(it, show) } }
    return map { record ->
        if (!record.neverRead()) return@map record
        val found = calendarTvMazeAliases(record.ids).firstNotNullOfOrNull(byAlias::get) ?: return@map record
        val dates = found.dates
        record.copy(
            tvmazeId = found.id,
            ids = record.ids.merged(dates.ids),
            name = record.name ?: dates.name,
            poster = record.poster ?: dates.poster,
            network = dates.network ?: record.network,
            networkZone = dates.networkZone ?: record.networkZone,
            status = dates.status,
            tvmazeStreaming = dates.streaming,
            tvmazeAnime = dates.anime
        ).withSource(CalendarSource.TVMAZE, dates.entries, now)
            // Not a read of the show itself, so the daily TVmaze read of a show Trakt covers still takes place.
            .copy(sourceFetchedAtMs = record.sourceFetchedAtMs)
    }
}

/** The titles that are due: shows with a bell first, then those with only a head start, then by how long they waited. */
fun List<CalendarTitleRecord>.inRefreshOrder(now: Instant): List<CalendarTitleRecord> =
    filter { it.isDue(now) }.sortedWith(
        compareByDescending<CalendarTitleRecord> { CalendarOrigin.BELL in it.origins }
            .thenByDescending { it.fetchedAtMs == 0L && !it.sources[CalendarSource.TVMAZE].isNullOrEmpty() }
            .thenBy { it.nextRefreshAtMs }
    )

private val scheduledEpisodes by lazy { Moshi.Builder().build().adapter(TvMazeScheduledEpisodeDto::class.java) }

/**
 * Reads the schedule one episode at a time and keeps only shows with an alias in [wanted], so the file is never held as
 * a whole. Throws when [keepReading] turns false.
 */
suspend fun readTvMazeSchedule(
    source: BufferedSource,
    wanted: Set<String>,
    keepReading: () -> Boolean = { true }
): List<CalendarScheduledShow> {
    val shows = LinkedHashMap<Int, Pair<TvMazeShowDto, MutableList<TvMazeEpisodeDto>>>()
    val reader = JsonReader.of(source)
    var read = 0
    reader.beginArray()
    while (reader.hasNext()) {
        if (read++ % EPISODES_PER_CHECK == 0) {
            currentCoroutineContext().ensureActive()
            if (!keepReading()) throw CalendarFetchException("TVmaze schedule stopped for playback")
        }
        val scheduled = scheduledEpisodes.fromJson(reader) ?: continue
        val show = scheduled.embedded?.show ?: continue
        val known = shows[show.id]
        if (known == null && show.aliases().none { it in wanted }) continue
        (known ?: (show to mutableListOf<TvMazeEpisodeDto>()).also { shows[show.id] = it }).second += scheduled.episode()
    }
    reader.endArray()
    return shows.values.map { (show, episodes) -> CalendarScheduledShow(show.id, tvMazeShowDates(show, episodes)) }
}

private fun TvMazeShowDto.aliases(): List<String> =
    calendarTvMazeAliases(CalendarIds(imdb = externals?.imdb, tvdb = externals?.thetvdb))
