package com.nuvio.tv.core.calendar

import java.time.Duration
import java.time.Instant

private val FAILURE_BACKOFF = listOf(Duration.ofHours(1), Duration.ofHours(6), Duration.ofHours(24))
private val IN_PRODUCTION_DAILY: Duration = Duration.ofDays(90)
private val CLOCK_FLOOR_MS = Instant.parse("2024-01-01T00:00:00Z").toEpochMilli()

/** A date written while the box's clock was not set yet, or one ahead of the clock now, is not trusted. */
private fun CalendarTitleRecord.inProductionSince(now: Instant): Long? =
    inProductionSinceMs?.takeIf { it >= CLOCK_FLOOR_MS && it <= now.toEpochMilli() }

/**
 * When a title is asked again: next release within 7 days every 6 hours, within 30 days daily, later or unknown and
 * still running weekly, ended or cancelled monthly. A show with no date for its next episode is asked daily while it
 * has not begun (for its first 90 days of that) or an episode came out in the last 15 days. After a failed fetch: 1 hour, then 6 hours, then daily.
 * A show waiting longer than a day is also asked as soon as TVmaze's daily list of changed shows names it.
 */
fun nextRefreshAt(record: CalendarTitleRecord, now: Instant): Instant {
    if (record.failures > 0) return now.plus(FAILURE_BACKOFF[(record.failures - 1).coerceAtMost(FAILURE_BACKOFF.lastIndex)])
    val next = record.entries.mapNotNull { it.sortInstant() }.filter { !it.isBefore(now) }.minOrNull()
    val wait = when {
        next != null && next.isBefore(now.plus(Duration.ofDays(7))) -> Duration.ofHours(6)
        next != null && next.isBefore(now.plus(Duration.ofDays(30))) -> Duration.ofHours(24)
        next == null && record.status.isOver -> Duration.ofDays(30)
        next == null && record.nextEpisodeMayBeNear(now) -> Duration.ofHours(24)
        else -> Duration.ofDays(7)
    }
    return now.plus(wait)
}

private fun CalendarTitleRecord.nextEpisodeMayBeNear(now: Instant): Boolean {
    if (type != CalendarTitleType.SERIES) return false
    if (status == CalendarShowStatus.IN_PRODUCTION) {
        val since = inProductionSince(now) ?: return true
        return now.toEpochMilli() - since < IN_PRODUCTION_DAILY.toMillis()
    }
    val from = now.minus(CALENDAR_KEEP_PAST)
    return entries.any { entry ->
        entry.kind == CalendarEntryKind.EPISODE && entry.sortInstant()?.let { !it.isBefore(from) && it.isBefore(now) } == true
    }
}

fun CalendarTitleRecord.withInProductionSince(now: Instant): CalendarTitleRecord = when {
    status != CalendarShowStatus.IN_PRODUCTION -> if (inProductionSinceMs == null) this else copy(inProductionSinceMs = null)
    inProductionSince(now) != null -> this
    now.toEpochMilli() < CLOCK_FLOOR_MS -> if (inProductionSinceMs == null) this else copy(inProductionSinceMs = null)
    else -> copy(inProductionSinceMs = now.toEpochMilli())
}

fun CalendarTitleRecord.isDue(now: Instant): Boolean = nextRefreshAtMs <= now.toEpochMilli()

enum class CalendarTvMazeUpdatesPeriod(val query: String) { DAY("day"), WEEK("week") }

private val TVMAZE_UPDATES_EVERY: Duration = Duration.ofHours(20)
private val TVMAZE_UPDATES_DAY: Duration = Duration.ofHours(23)
private val TVMAZE_UPDATES_RETRY: Duration = Duration.ofHours(6)

/**
 * TVmaze's list of changed shows is read about once a day, and only when a followed show has a TVmaze id and is not
 * already asked daily or sooner. The day's list covers a gap up to 23 hours; anything longer reads the week's.
 * After a failed read the next one waits at least 6 hours.
 */
fun calendarTvMazeUpdatesPeriod(
    records: List<CalendarTitleRecord>,
    lastFetchedAtMs: Long,
    now: Instant,
    lastFailedAtMs: Long = 0L
): CalendarTvMazeUpdatesPeriod? {
    val sinceMs = now.toEpochMilli() - lastFetchedAtMs
    if (lastFetchedAtMs in 1..now.toEpochMilli() && sinceMs < TVMAZE_UPDATES_EVERY.toMillis()) return null
    if (lastFailedAtMs in 1..now.toEpochMilli() && now.toEpochMilli() - lastFailedAtMs < TVMAZE_UPDATES_RETRY.toMillis()) return null
    val nextDay = now.plus(Duration.ofHours(24)).toEpochMilli()
    if (records.none { it.waitsOnTvMaze() && it.nextRefreshAtMs > nextDay }) return null
    val usedBefore = lastFetchedAtMs in 1..now.toEpochMilli()
    return if (usedBefore && sinceMs <= TVMAZE_UPDATES_DAY.toMillis()) CalendarTvMazeUpdatesPeriod.DAY else CalendarTvMazeUpdatesPeriod.WEEK
}

/** A show TVmaze has changed since it was last fetched is asked again now instead of waiting for its turn. */
fun List<CalendarTitleRecord>.dueFromTvMazeUpdates(updates: Map<Int, Long>, now: Instant): List<CalendarTitleRecord> {
    if (updates.isEmpty()) return this
    return map { record ->
        val changedAt = record.tvmazeId?.let(updates::get)
        if (changedAt != null && record.waitsOnTvMaze() && !record.isDue(now) && changedAt > record.fetchedAtMs) {
            record.copy(nextRefreshAtMs = 0L)
        } else {
            record
        }
    }
}

private fun CalendarTitleRecord.waitsOnTvMaze(): Boolean =
    type == CalendarTitleType.SERIES && tvmazeId != null && failures == 0

val CALENDAR_TRAKT_REFRESH: Duration = Duration.ofHours(6)
