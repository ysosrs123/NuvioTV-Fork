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

val CALENDAR_TRAKT_REFRESH: Duration = Duration.ofHours(6)
