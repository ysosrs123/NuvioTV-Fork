package com.nuvio.tv.core.util

import com.nuvio.tv.data.mediaserver.ServerItemRef
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

private val ISO_DATE_PATTERN = Regex("(?<!\\d)\\d{4}-\\d{2}-\\d{2}(?!\\d)")
private const val PLAIN_DATE_LENGTH = 10
// Every java.time ISO parser used below needs this start; anything else would only throw.
private val ISO_DATE_START = Regex("^[+-]?\\d{4,}-\\d{2}-\\d{2}")

/**
 * Converts timestamped episode releases into the viewer's local calendar date. Plain dates have
 * no timezone information and are preserved as supplied by the provider.
 */
internal fun parseEpisodeReleaseLocalDate(
    raw: String?,
    zoneId: ZoneId? = null
): LocalDate? {
    val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (!ISO_DATE_START.containsMatchIn(value)) return parseEmbeddedReleaseDate(value)

    return runCatching { LocalDate.parse(value) }.getOrNull()
        ?: parseExplicitReleaseInstant(value)?.atZone(zoneId ?: ZoneId.systemDefault())?.toLocalDate()
        ?: runCatching { LocalDateTime.parse(value).toLocalDate() }.getOrNull()
        ?: parseEmbeddedReleaseDate(value)
}

/**
 * Returns whether a known release has been reached. Zoned timestamps use their exact instant,
 * while date-only values use UTC midnight. A local timestamp without a zone is interpreted in
 * the viewer's timezone.
 */
internal fun isEpisodeReleaseAired(
    raw: String?,
    clock: Clock = Clock.systemDefaultZone()
): Boolean? {
    val releaseInstant = parseEpisodeReleaseInstant(raw, clock.zone) ?: return null
    return !releaseInstant.isAfter(clock.instant())
}

/**
 * Whether an episode's `available: false` still holds. Add-ons often leave the flag on after an
 * episode airs, so it is ignored once the release has passed; with no readable release it stands.
 * A date-only release has no air time, so the flag only gives way from 00:00 UTC the day after.
 * A media server's flag means the file is missing, so it always stands.
 */
internal fun isEpisodeFlaggedUnavailable(
    id: String?,
    available: Boolean?,
    released: String?,
    clock: Clock = Clock.systemDefaultZone()
): Boolean {
    if (available != false) return false
    if (isServerEpisodeMissing(id, available)) return true
    val givesWayAt = unavailableFlagGivesWayAt(released, clock.zone) ?: return true
    return givesWayAt.isAfter(clock.instant())
}

/** When an add-on's `available: false` stops counting: the release time, or for a date-only release 00:00 UTC the day after. */
internal fun unavailableFlagGivesWayAt(released: String?, zoneId: ZoneId? = null): Instant? {
    val release = parseEpisodeReleaseInstant(released, zoneId) ?: return null
    return if (hasReleaseTime(released!!.trim())) release else release.plus(1, ChronoUnit.DAYS)
}

/** The episode is on the user's own media server, which has no file for it. */
internal fun isServerEpisodeMissing(id: String?, available: Boolean?): Boolean =
    available == false && ServerItemRef.isServerId(id)

private fun hasReleaseTime(value: String): Boolean =
    value.length != PLAIN_DATE_LENGTH && ISO_DATE_START.containsMatchIn(value) &&
        (parseExplicitReleaseInstant(value) != null || runCatching { LocalDateTime.parse(value) }.isSuccess)

internal fun parseEpisodeReleaseInstant(
    raw: String?,
    zoneId: ZoneId? = null
): Instant? {
    val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val zone = zoneId ?: ZoneId.systemDefault()
    val key = ReleaseInstantKey(value, zone)
    synchronized(releaseInstantCache) {
        releaseInstantCache[key]?.let { return it.instant }
    }
    val instant = parseReleaseInstantUncached(value, zone)
    synchronized(releaseInstantCache) {
        releaseInstantCache[key] = ParsedReleaseInstant(instant)
    }
    return instant
}

private fun parseReleaseInstantUncached(value: String, zoneId: ZoneId): Instant? {
    if (!ISO_DATE_START.containsMatchIn(value)) {
        return parseEmbeddedReleaseDate(value)?.atStartOfDay(ZoneOffset.UTC)?.toInstant()
    }
    if (value.length == PLAIN_DATE_LENGTH) {
        runCatching { LocalDate.parse(value) }.getOrNull()?.let { return it.atStartOfDay(ZoneOffset.UTC).toInstant() }
    }

    return parseExplicitReleaseInstant(value)
        ?: runCatching { LocalDateTime.parse(value).atZone(zoneId).toInstant() }.getOrNull()
        ?: runCatching { LocalDate.parse(value).atStartOfDay(ZoneOffset.UTC).toInstant() }.getOrNull()
        ?: parseEmbeddedReleaseDate(value)?.atStartOfDay(ZoneOffset.UTC)?.toInstant()
}

private const val RELEASE_INSTANT_CACHE_SIZE = 2048

private data class ReleaseInstantKey(val value: String, val zoneId: ZoneId)

private class ParsedReleaseInstant(val instant: Instant?)

private val releaseInstantCache = object : LinkedHashMap<ReleaseInstantKey, ParsedReleaseInstant>(256, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ReleaseInstantKey, ParsedReleaseInstant>?): Boolean =
        size > RELEASE_INSTANT_CACHE_SIZE
}

/**
 * Uses the add-on release timestamp unless the user explicitly opts into TMDB's date-only
 * broadcaster calendar dates.
 */
internal fun selectEpisodeReleaseValue(
    addonReleased: String?,
    tmdbAirDate: String?,
    useTmdbReleaseDates: Boolean
): String? {
    val addonValue = addonReleased?.trim()?.takeIf { it.isNotEmpty() }
    if (!useTmdbReleaseDates) return addonValue
    return tmdbAirDate?.trim()?.takeIf { it.isNotEmpty() } ?: addonValue
}

private fun parseExplicitReleaseInstant(value: String): Instant? =
    runCatching { Instant.parse(value) }.getOrNull()
        ?: runCatching { OffsetDateTime.parse(value).toInstant() }.getOrNull()
        ?: runCatching { ZonedDateTime.parse(value).toInstant() }.getOrNull()

private fun parseEmbeddedReleaseDate(value: String): LocalDate? =
    ISO_DATE_PATTERN.find(value)?.value?.let { datePortion ->
        runCatching { LocalDate.parse(datePortion) }.getOrNull()
    }
