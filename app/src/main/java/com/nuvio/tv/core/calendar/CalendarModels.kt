package com.nuvio.tv.core.calendar

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class CalendarTitleType { SERIES, MOVIE }

@Serializable
data class CalendarIds(
    val imdb: String? = null,
    val tmdb: Long? = null,
    val tvdb: Long? = null,
    val trakt: Long? = null,
    val simkl: Long? = null
) {
    val isEmpty: Boolean
        get() = imdb == null && tmdb == null && tvdb == null && trakt == null && simkl == null

    fun merged(other: CalendarIds): CalendarIds = CalendarIds(
        imdb = imdb ?: other.imdb,
        tmdb = tmdb ?: other.tmdb,
        tvdb = tvdb ?: other.tvdb,
        trakt = trakt ?: other.trakt,
        simkl = simkl ?: other.simkl
    )

    fun aliases(): Set<String> = buildSet {
        imdb?.let { add("imdb:$it") }
        tmdb?.let { add("tmdb:$it") }
        tvdb?.let { add("tvdb:$it") }
        trakt?.let { add("trakt:$it") }
        simkl?.let { add("simkl:$it") }
    }

    fun sharesIdWith(other: CalendarIds): Boolean =
        (imdb != null && imdb == other.imdb) || (tmdb != null && tmdb == other.tmdb) ||
            (tvdb != null && tvdb == other.tvdb) || (trakt != null && trakt == other.trakt) ||
            (simkl != null && simkl == other.simkl)

    fun primaryAlias(): String? = imdb?.let { "imdb:$it" } ?: tmdb?.let { "tmdb:$it" }
        ?: tvdb?.let { "tvdb:$it" } ?: trakt?.let { "trakt:$it" } ?: simkl?.let { "simkl:$it" }

    companion object {
        fun fromContentId(raw: String?): CalendarIds {
            val value = raw?.trim()?.takeIf(String::isNotEmpty) ?: return CalendarIds()
            if (value.startsWith("tt", ignoreCase = true)) return CalendarIds(imdb = value.substringBefore(':'))
            val id = value.substringAfter(':', "").substringBefore(':').trim()
            return when (value.substringBefore(':').lowercase()) {
                "imdb" -> CalendarIds(imdb = id.takeIf { it.startsWith("tt") })
                "tmdb" -> CalendarIds(tmdb = id.toLongOrNull())
                "tvdb" -> CalendarIds(tvdb = id.toLongOrNull())
                "trakt" -> CalendarIds(trakt = id.toLongOrNull())
                "simkl" -> CalendarIds(simkl = id.toLongOrNull())
                else -> CalendarIds()
            }
        }
    }
}

fun calendarTitleKey(type: CalendarTitleType, ids: CalendarIds): String? =
    ids.primaryAlias()?.let { "${type.name.lowercase()}:$it" }

fun parseCalendarTitleKey(key: String): Pair<CalendarTitleType, CalendarIds>? {
    val type = CalendarTitleType.entries.firstOrNull { key.startsWith("${it.name.lowercase()}:") } ?: return null
    val ids = CalendarIds.fromContentId(key.substringAfter(':'))
    return if (ids.isEmpty) null else type to ids
}

/** True when [key] names this title, also after the title has learned more ids than it had when the key was made. */
fun calendarKeyMatches(key: String, type: CalendarTitleType, ids: CalendarIds): Boolean {
    val (keyType, keyIds) = parseCalendarTitleKey(key) ?: return false
    return keyType == type && keyIds.sharesIdWith(ids)
}

@Serializable
enum class CalendarOrigin(val started: Boolean = false, val personalList: Boolean = false, val savesFilms: Boolean = false) {
    LIBRARY(savesFilms = true),
    PROGRESS(started = true),
    WATCHED(started = true),
    TRAKT_WATCHED(started = true),
    TRAKT_WATCHLIST(savesFilms = true),
    TRAKT_LIST(personalList = true, savesFilms = true),
    TRAKT_CALENDAR,
    SIMKL_WATCHING(started = true),
    SIMKL_COMPLETED(started = true),
    SIMKL_ON_HOLD(started = true),
    SIMKL_PLAN_TO_WATCH(savesFilms = true),
    MDBLIST_WATCHED(started = true),
    MDBLIST_PLAYBACK(started = true),
    MDBLIST_WATCHLIST(savesFilms = true),
    MDBLIST_LIST(personalList = true, savesFilms = true),
    WETRAKR_WATCHING(started = true),
    WETRAKR_WATCHED(started = true),
    WETRAKR_PLAYBACK(started = true),
    WETRAKR_PLANNING(savesFilms = true),
    DROPPED,
    BELL(savesFilms = true)
}

@Serializable
enum class CalendarEntryKind { EPISODE, MOVIE_THEATRICAL, MOVIE_DIGITAL }

@Serializable
enum class CalendarEpisodeLabel {
    NONE,
    NEW_SHOW,
    SEASON_PREMIERE,
    MID_SEASON_PREMIERE,
    MID_SEASON_FINALE,
    SEASON_FINALE,
    SERIES_FINALE
}

@Serializable
enum class CalendarSource(val priority: Int) {
    TRAKT(0),
    TRAKT_NEXT(1),
    TVMAZE(2),
    TVDB(3),
    TMDB(4),
    ADDON(5);

    val isTrakt: Boolean get() = this == TRAKT || this == TRAKT_NEXT
}

@Serializable
enum class CalendarShowStatus {
    RUNNING,
    IN_PRODUCTION,
    ENDED,
    CANCELLED,
    UNKNOWN;

    val isOver: Boolean get() = this == ENDED || this == CANCELLED
    val mayReturn: Boolean get() = this == RUNNING || this == IN_PRODUCTION
}

/**
 * One dated release: an episode, or a film's cinema or digital date. [airInstantMs] is set only when the source gave an
 * exact time; otherwise [airDate] holds the plain date as given and the time is "not announced".
 */
@Serializable
data class CalendarEntry(
    @SerialName("k") val kind: CalendarEntryKind = CalendarEntryKind.EPISODE,
    @SerialName("s") val season: Int? = null,
    @SerialName("e") val episode: Int? = null,
    @SerialName("t") val title: String? = null,
    @SerialName("at") val airInstantMs: Long? = null,
    @SerialName("d") val airDate: String? = null,
    @SerialName("l") val label: CalendarEpisodeLabel = CalendarEpisodeLabel.NONE,
    @SerialName("src") val source: CalendarSource = CalendarSource.TVMAZE,
    @SerialName("pa") val placeAtMs: Long? = null
) {
    val timeKnown: Boolean get() = airInstantMs != null

    val slot: String
        get() = if (kind == CalendarEntryKind.EPISODE) "S${season ?: 0}E${episode ?: 0}" else kind.name

    fun localDate(zone: ZoneId): LocalDate? =
        (airInstantMs ?: placeAtMs)?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
            ?: airDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    /** An exact time is out when it airs; a plain date once that date has begun everywhere (next day 00:00 UTC). */
    fun isOut(now: Instant): Boolean {
        airInstantMs?.let { return it <= now.toEpochMilli() }
        val date = airDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return false
        return !date.plusDays(1).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().isAfter(now)
    }

    /**
     * An add-on's plain date read as an evening release in the show's own time zone, so a US Sunday night episode falls
     * on Monday in Sydney. Without the show's zone the date stays as given.
     */
    fun placedFor(showZone: ZoneId?): CalendarEntry {
        if (source != CalendarSource.ADDON || airInstantMs != null || placeAtMs != null || showZone == null) return this
        val date = airDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return this
        return copy(placeAtMs = date.atTime(ADDON_EVENING).atZone(showZone).toInstant().toEpochMilli())
    }

    /** The episode name, without placeholders such as "TBA". */
    val shownTitle: String?
        get() = title?.trim()?.takeIf { it.isNotEmpty() && it.uppercase() !in PLACEHOLDER_TITLES }

    /** A plain date counts from midnight on the box's clock, so it sorts with the day it is shown under. */
    fun sortInstant(zone: ZoneId = ZoneId.systemDefault()): Instant? = (airInstantMs ?: placeAtMs)?.let(Instant::ofEpochMilli)
        ?: airDate?.let { runCatching { LocalDate.parse(it).atStartOfDay(zone).toInstant() }.getOrNull() }
}

private val ADDON_EVENING: LocalTime = LocalTime.of(20, 0)

private val PLACEHOLDER_TITLES = setOf("TBA", "TBD", "TBC", "TBA.", "TBD.", "TO BE ANNOUNCED", "TO BE DETERMINED")

@Serializable
data class CalendarTitleRecord(
    val key: String,
    val type: CalendarTitleType,
    val ids: CalendarIds,
    val name: String? = null,
    val contentId: String? = null,
    val poster: String? = null,
    val origins: Set<CalendarOrigin> = emptySet(),
    val lastActivityMs: Long? = null,
    val tvmazeId: Int? = null,
    val status: CalendarShowStatus = CalendarShowStatus.UNKNOWN,
    val network: String? = null,
    val networkZone: String? = null,
    @SerialName("tvs") val tvmazeStreaming: Boolean = false,
    @SerialName("tva") val tvmazeAnime: Boolean = false,
    /** When Trakt was last asked for streaming times, also when it had none. */
    @SerialName("tta") val traktTimesAskedAtMs: Long? = null,
    val sources: Map<CalendarSource, List<CalendarEntry>> = emptyMap(),
    val sourceFetchedAtMs: Map<CalendarSource, Long> = emptyMap(),
    val fetchedAtMs: Long = 0L,
    val nextRefreshAtMs: Long = 0L,
    val failures: Int = 0,
    /** When the show was first seen as not yet begun; cleared once it has begun. */
    @SerialName("ips") val inProductionSinceMs: Long? = null,
    val posterCheckedAtMs: Long = 0L,
    val backdrop: String? = null,
    val logo: String? = null,
    val backdropCheckedAtMs: Long = 0L,
    val rating: Double? = null,
    val genre: String? = null,
    /** The name in the viewer's language; null when there is none or [name] is already right. */
    @SerialName("ln") val localName: String? = null,
    /** The language [localName] was last asked for. */
    @SerialName("lnl") val localNameLanguage: String? = null,
    @SerialName("lnc") val localNameCheckedAtMs: Long = 0L
) {
    val shownName: String? get() = localName?.takeIf(String::isNotBlank) ?: name

    val entries: List<CalendarEntry> by lazy {
        val showZone = networkZone?.let { runCatching { ZoneId.of(it) }.getOrNull() }
        mergeCalendarEntries(calendarEntriesToMerge(this).map { it.placedFor(showZone) }, sourceFetchedAtMs)
    }

    fun episodeKey(entry: CalendarEntry): String = "$key|${entry.slot}"

    fun matchesKey(key: String): Boolean = key == this.key || calendarKeyMatches(key, type, ids)
}

@Serializable
data class CalendarTvMazeId(val id: Int? = null, val checkedAtMs: Long = 0L)

/** The ids found for a content id the Calendar cannot read (such as kitsu:); empty when its details had none. */
@Serializable
data class CalendarResolvedIds(val ids: CalendarIds = CalendarIds(), val checkedAtMs: Long = 0L)

@Serializable
data class CalendarSnapshot(
    val version: Int = CURRENT_VERSION,
    val titles: List<CalendarTitleRecord> = emptyList(),
    val tvmazeIds: Map<String, CalendarTvMazeId> = emptyMap(),
    val resolvedIds: Map<String, CalendarResolvedIds> = emptyMap(),
    val traktCalendarFetchedAtMs: Long = 0L,
    val seenReminders: Map<String, Long> = emptyMap(),
    @SerialName("eo") val endedShows: Map<String, Long> = emptyMap(),
    /** When TVmaze's list of changed shows was last read. */
    @SerialName("tmu") val tvMazeUpdatesFetchedAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
    /** When TVmaze's full schedule last gave new shows a head start. */
    @SerialName("hs") val headStartAtMs: Long = 0L
) {
    companion object {
        const val CURRENT_VERSION = 1
    }
}
