package com.nuvio.tv.core.calendar

import android.util.Log
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneOffset
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** When a film came or comes to cinemas, and when it can be watched at home. */
data class FilmReleaseDates(val cinema: LocalDate? = null, val home: LocalDate? = null) {
    val isEmpty: Boolean get() = cinema == null && home == null
}

enum class FilmHomeRelease { OUT, COMING, NOT_KNOWN }

/** How long after the cinema date a missing home date still means that it is to come. */
private const val HOME_DATE_AWAITED_DAYS = 180L

fun filmReleaseDates(entries: List<CalendarEntry>): FilmReleaseDates {
    fun dateOf(kind: CalendarEntryKind) = entries.firstOrNull { it.kind == kind }?.localDate(ZoneOffset.UTC)
    return FilmReleaseDates(dateOf(CalendarEntryKind.MOVIE_THEATRICAL), dateOf(CalendarEntryKind.MOVIE_DIGITAL))
}

/** Null when nothing can be said: no dates, or an older film nobody gave a home date. */
fun FilmReleaseDates.homeRelease(today: LocalDate): FilmHomeRelease? = when {
    home != null -> if (home.isAfter(today)) FilmHomeRelease.COMING else FilmHomeRelease.OUT
    cinema != null && cinema.plusDays(HOME_DATE_AWAITED_DAYS).isAfter(today) -> FilmHomeRelease.NOT_KNOWN
    else -> null
}

/** Whether a film is recent enough for its release dates to matter; null while its year is not known. */
fun filmDatesMatter(released: String?, releaseInfo: String?, today: LocalDate): Boolean? {
    fun yearOf(text: String?) = text?.trim()?.take(4)?.toIntOrNull()
    val year = yearOf(released) ?: yearOf(releaseInfo) ?: return null
    return year >= today.year - 1
}

/** Release dates for a title's page, and the Calendar's bell for it. */
@Singleton
class TitleReleases @Inject constructor(
    private val remote: CalendarRemoteSources,
    private val inputs: CalendarRefreshInputs,
    private val settings: CalendarSettingsDataStore,
    private val refresher: CalendarRefresher,
    @CalendarClock private val clock: Clock
) {
    private class Known(val dates: FilmReleaseDates, val atMs: Long)

    private val known = object : LinkedHashMap<CalendarIds, Known>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CalendarIds, Known>) = size > KEPT_FILMS
    }

    /** The dates read earlier in this session, for a page that opens again. */
    fun knownDates(ids: CalendarIds): FilmReleaseDates? = synchronized(known) { known[ids] }?.dates

    /** Null when they could not be read. */
    suspend fun filmDates(ids: CalendarIds): FilmReleaseDates? {
        val now = clock.millis()
        synchronized(known) { known[ids] }?.takeIf { now - it.atMs < FRESH.toMillis() }?.let { return it.dates }
        return try {
            val tmdbId = ids.tmdb ?: ids.imdb?.let { remote.tmdbFind(it, CalendarTitleType.MOVIE) }
            val dates = tmdbId?.let { filmReleaseDates(remote.tmdbFilm(it, inputs.region()).entries) } ?: FilmReleaseDates()
            synchronized(known) { known[ids] = Known(dates, now) }
            dates
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "release dates: ${error.javaClass.simpleName}")
            null
        }
    }

    fun bellOn(type: CalendarTitleType, ids: CalendarIds): Flow<Boolean> = settings.settings
        .map { current -> current?.bellOn.orEmpty().any { calendarKeyMatches(it, type, ids) } }
        .distinctUntilChanged()

    /** Turning it on also brings back a title that was hidden from the Calendar, or its reminder would never come. */
    suspend fun setBell(title: CalendarTitleCandidate, on: Boolean) {
        val key = calendarTitleKey(title.type, title.ids) ?: return
        settings.setBell(key, on)
        if (on) settings.setTitleHidden(key, hidden = false)
        refresher.bellChanged(title, on)
    }

    private companion object {
        const val TAG = "TitleReleases"
        const val KEPT_FILMS = 60
        val FRESH: Duration = Duration.ofHours(6)
    }
}
