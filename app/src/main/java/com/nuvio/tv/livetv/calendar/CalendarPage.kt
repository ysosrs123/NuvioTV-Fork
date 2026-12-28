package com.nuvio.tv.livetv.calendar

import com.nuvio.tv.livetv.sports.Sport
import com.squareup.moshi.JsonClass
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.WeekFields
import java.util.Locale

// Schedule kinds and the week view are adapted from homelessbrian/NuvioPlusIPTV, f85adc128.
@JsonClass(generateAdapter = false)
internal enum class CalendarKind { EPISODE, CINEMA, DIGITAL, DISC, SPORT, GUIDE }

@JsonClass(generateAdapter = true)
internal data class CalendarItem(
    val key: String,
    val source: String,
    val title: String,
    val day: Long,
    val kind: CalendarKind,
    val detail: String = "",
    val time: Long? = null,
    val contentId: String? = null,
    val channelKey: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val airedDate: String? = null,
    val airedTvdbId: Long? = null,
    val seriesAliases: Set<String> = emptySet(),
    val followedTeam: String? = null,
    val artwork: String? = null,
    val episodeStill: String? = null,
    @com.squareup.moshi.Json(ignore = true) val displayStill: String? = null,
    @com.squareup.moshi.Json(ignore = true) val blurStill: Boolean = false,
    @com.squareup.moshi.Json(ignore = true) val fixture: com.nuvio.tv.livetv.sports.SportsEvent? = null,
    @com.squareup.moshi.Json(ignore = true) val leagueName: String? = null,
    @com.squareup.moshi.Json(ignore = true) val followedSides: List<String> = emptyList(),
    @com.squareup.moshi.Json(ignore = true) val sport: Sport? = null,
    @com.squareup.moshi.Json(ignore = true) val channelCount: Int = 0,
    @com.squareup.moshi.Json(ignore = true) val matchDay: Long? = null,
    @com.squareup.moshi.Json(ignore = true) val guideSides: List<com.nuvio.tv.livetv.sports.Side> = emptyList()
)

internal val CalendarItem.isPremiere: Boolean
    get() = kind == CalendarKind.EPISODE && (season ?: 0) > 0 && episode == 1

internal fun CalendarItem.hiddenFromCalendar(hidden: Set<String>): Boolean =
    kind == CalendarKind.EPISODE && (contentId in hidden || seriesAliases.any(hidden::contains))

internal data class CalendarTitle(
    val id: String, val title: String, val movie: Boolean, val imdb: String?, val tmdb: Int?,
    val lastActivity: Long, val trakt: Int? = null
) {
    val key get() = (if (movie) "movie/" else "series/") + id
}

@JsonClass(generateAdapter = true)
internal data class CalendarPage(
    val version: Int = 4,
    val region: String,
    val zone: String,
    val weekStart: Long = 0,
    val days: Int = 7,
    val inputSignature: String? = null,
    val checkedAt: Long = 0,
    val checked: Map<String, Long> = emptyMap(),
    val items: List<CalendarItem> = emptyList(),
    val retryAt: Long = 0,
    @com.squareup.moshi.Json(ignore = true) val generation: Long = 0
)

internal data class CalendarWindow(val first: Long, val last: Long) {
    val days get() = (last - first + 1).toInt()
    operator fun contains(day: Long): Boolean = day in first..last
    companion object {
        fun week(day: LocalDate, locale: Locale): CalendarWindow {
            val start = day.with(WeekFields.of(locale).dayOfWeek(), 1).toEpochDay()
            return CalendarWindow(start, start + 6)
        }
        fun month(day: LocalDate) = CalendarWindow(day.withDayOfMonth(1).toEpochDay(), day.withDayOfMonth(day.lengthOfMonth()).toEpochDay())
        fun around(today: LocalDate, locale: Locale = Locale.getDefault()): CalendarWindow {
            val first = today.with(WeekFields.of(locale).dayOfWeek(), 1).toEpochDay()
            return CalendarWindow(first - 7, first + 34)
        }
    }
}

internal object CalendarPolicy {
    const val FRESH_MS = 6 * 60 * 60_000L
    const val RETRY_MS = 15 * 60_000L
    const val BATCH = 12
    const val MAX_ITEMS = 1200
    const val MAX_CHECKS = 3000
    fun fresh(at: Long, now: Long) = at > 0 && now - at in 0 until FRESH_MS
    fun due(page: CalendarPage, now: Long) =
        !fresh(page.checkedAt, now) || page.retryAt > 0 && now >= page.retryAt

    private val displayOrder = compareBy<CalendarItem> { it.day }.thenBy { it.time ?: Long.MAX_VALUE }
        .thenByDescending { it.followedTeam != null }.thenBy { it.title }.thenBy { it.key }

    fun displayed(items: Collection<CalendarItem>, window: CalendarWindow, today: Long, sport: Sport? = null): List<CalendarItem> {
        val visible = items.asSequence().filter { it.day in window && (sport == null || it.sport == sport) }
            .distinctBy { it.key }.toMutableList()
        if (visible.size <= MAX_ITEMS) {
            visible.sortWith(displayOrder)
            return visible
        }
        visible.sortWith(compareBy<CalendarItem> { kotlin.math.abs(it.day - today) }
            .thenBy { it.day }.thenBy { it.time ?: Long.MAX_VALUE }.thenByDescending { it.followedTeam != null }.thenBy { it.key })
        val nearest = visible.take(MAX_ITEMS)
        val slots = nearest.count { it.kind == CalendarKind.EPISODE }
        if (slots < 2 || visible.drop(MAX_ITEMS).none { it.kind == CalendarKind.EPISODE }) return nearest.sortedWith(displayOrder)
        val episodes = visible.filter { it.kind == CalendarKind.EPISODE }
        val (past, upcoming) = episodes.partition { it.day < today }
        // Keep the same sports and film rows. Spare episode places roll across either side of today.
        val pastCount = minOf(past.size, maxOf(slots / 2, slots - upcoming.size))
        return (nearest.filterNot { it.kind == CalendarKind.EPISODE } + past.take(pastCount) +
            upcoming.take(slots - pastCount)).sortedWith(displayOrder)
    }
}

internal fun Long.calendarDay(zone: ZoneId): Long = Instant.ofEpochMilli(this).atZone(zone).toLocalDate().toEpochDay()
