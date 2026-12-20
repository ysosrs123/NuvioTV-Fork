package com.nuvio.tv.core.calendar

import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import com.nuvio.tv.domain.model.VisualQualityMode
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CalendarSettingsTest {

    @Test fun defaults() {
        assertEquals(
            CalendarSettings(
                menuVisible = true,
                includePersonalLists = false,
                windowDays = 30,
                zoneOverride = null,
                cornerMessage = true,
                comingUpRow = false,
                hiddenTitleKeys = emptySet(),
                bellOn = emptySet()
            ),
            emptyPreferences().toCalendarSettings()
        )
    }

    @Test fun aBlankZoneMeansTheDevicesZone() {
        assertNull(mutablePreferencesOf(CalendarSettingsKeys.zoneOverride to "").toCalendarSettings().zoneOverride)
    }

    @Test fun storedValuesAreReadAndOddOnesFallBack() {
        val preferences = mutablePreferencesOf(
            CalendarSettingsKeys.menuVisible to false,
            CalendarSettingsKeys.windowDays to 45,
            CalendarSettingsKeys.zoneOverride to "Mars/Olympus",
            CalendarSettingsKeys.bellOn to setOf("series:imdb:tt1")
        )
        val settings = preferences.toCalendarSettings()
        assertEquals(false, settings.menuVisible)
        assertEquals(30, settings.windowDays)
        assertNull(settings.zoneOverride)
        assertEquals(setOf("series:imdb:tt1"), settings.bellOn)
        assertEquals(14, normalizeCalendarWindowDays(14))
        assertEquals(60, normalizeCalendarWindowDays(60))
        assertEquals("Australia/Sydney", normalizeCalendarZoneOverride(" Australia/Sydney "))
    }

    @Test fun turningABellOffRemovesItUnderAnyOfTheTitlesIds() {
        val bells = setOf("series:tmdb:5", "series:imdb:tt9", "movie:tmdb:5")
        assertEquals(setOf("series:imdb:tt9", "movie:tmdb:5"), bells.withTitleKey("series:tmdb:5", present = false))
        assertEquals(bells + "series:imdb:tt2", bells.withTitleKey("series:imdb:tt2", present = true))
    }

    @Test fun hiddenTitlesKeepTheirNamesOnlyWhileHidden() {
        val names = mapOf("series:imdb:tt1" to "The Harbour", "movie:tmdb:7" to "Kestrel")
        assertEquals(names, decodeCalendarHiddenNames(encodeCalendarHiddenNames(names)))
        val preferences = mutablePreferencesOf(
            CalendarSettingsKeys.hiddenTitleKeys to setOf("series:imdb:tt1"),
            CalendarSettingsKeys.hiddenTitleNames to encodeCalendarHiddenNames(names) + "broken"
        )
        assertEquals(mapOf("series:imdb:tt1" to "The Harbour"), preferences.toCalendarSettings().hiddenTitleNames)
    }

    @Test fun zoneFollowsTheBoxUnlessOverridden() {
        val box = ZoneId.of("Australia/Sydney")
        assertEquals(box, resolveCalendarZone(null, box))
        assertEquals(box, resolveCalendarZone("nowhere", box))
        assertEquals(ZoneId.of("Europe/Berlin"), resolveCalendarZone("Europe/Berlin", box))
    }

    @Test fun weakBoxesRefreshTwoAtATime() {
        assertEquals(2, calendarRefreshConcurrency(lowRamTier = true, mode = VisualQualityMode.MAXIMUM, automaticTier = "MAXIMUM"))
        assertEquals(2, calendarRefreshConcurrency(false, VisualQualityMode.PERFORMANCE, "ENHANCED"))
        assertEquals(2, calendarRefreshConcurrency(false, VisualQualityMode.AUTOMATIC, "PERFORMANCE"))
        assertEquals(4, calendarRefreshConcurrency(false, VisualQualityMode.AUTOMATIC, "ENHANCED"))
        assertEquals(4, calendarRefreshConcurrency(false, VisualQualityMode.ENHANCED, null))
    }

    @Test fun removedComingUpCardsAreKeptWithTheirDayAndClearAfterSixtyDays() {
        val day = java.time.LocalDate.parse("2026-12-19")
        val one = emptySet<String>().withComingUpRemoved("series:imdb:tt1|4|28", day)
        assertEquals(setOf("series:imdb:tt1|4|28"), decodeComingUpRemoved(one))
        val again = one.withComingUpRemoved("series:imdb:tt1|4|28", day.plusDays(1))
        assertEquals(1, again.size)
        val later = again.withComingUpRemoved("movie:imdb:tt2|0|0", day.plusDays(COMING_UP_REMOVED_KEEP_DAYS + 2))
        assertEquals(setOf("movie:imdb:tt2|0|0"), decodeComingUpRemoved(later))
        assertEquals(emptySet<String>(), decodeComingUpRemoved(null))
    }
}
