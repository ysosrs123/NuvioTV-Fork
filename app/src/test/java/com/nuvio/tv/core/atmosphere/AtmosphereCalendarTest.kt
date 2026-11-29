package com.nuvio.tv.core.atmosphere

import com.nuvio.tv.domain.model.AtmosphereTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class AtmosphereCalendarTest {
    private fun at(year: Int, month: Int, day: Int, hour: Int = 12, minute: Int = 0) =
        AtmosphereCalendar.specialDays(LocalDateTime.of(year, month, day, hour, minute))

    private fun themes(year: Int, month: Int, day: Int, hour: Int = 12) = at(year, month, day, hour).map { it.theme }

    @Test
    fun `christmas runs from the first to boxing day and is stronger on the eve and the day`() {
        assertEquals(emptyList<AtmosphereTheme>(), themes(2026, 11, 30))
        assertEquals(listOf(AtmosphereTheme.CHRISTMAS), themes(2026, 12, 1))
        assertFalse(at(2026, 12, 23).single().strong)
        assertTrue(at(2026, 12, 24).single().strong)
        assertTrue(at(2026, 12, 25).single().strong)
        assertFalse(at(2026, 12, 26).single().strong)
        assertEquals(emptyList<AtmosphereTheme>(), themes(2026, 12, 27))
        assertEquals(emptyList<AtmosphereTheme>(), themes(2026, 12, 30))
    }

    @Test
    fun `new year has an eve, a countdown from six, a show at midnight and a day`() {
        assertEquals(AtmosphereDay(AtmosphereTheme.NEW_YEAR, false, AtmospherePhase.NEW_YEAR_EVE), at(2026, 12, 31, 17, 59).single())
        assertEquals(AtmosphereDay(AtmosphereTheme.NEW_YEAR, false, AtmospherePhase.NEW_YEAR_COUNTDOWN), at(2026, 12, 31, 18).single())
        assertEquals(AtmosphereDay(AtmosphereTheme.NEW_YEAR, false, AtmospherePhase.NEW_YEAR_COUNTDOWN), at(2026, 12, 31, 23, 59).single())
        assertEquals(AtmosphereDay(AtmosphereTheme.NEW_YEAR, true, AtmospherePhase.NEW_YEAR_MIDNIGHT), at(2027, 1, 1, 0).single())
        assertEquals(AtmosphereDay(AtmosphereTheme.NEW_YEAR, true, AtmospherePhase.NEW_YEAR_MIDNIGHT), at(2027, 1, 1, 0, 14).single())
        assertEquals(AtmosphereDay(AtmosphereTheme.NEW_YEAR, false, AtmospherePhase.NEW_YEAR_DAY), at(2027, 1, 1, 0, 15).single())
        assertEquals(emptyList<AtmosphereTheme>(), themes(2027, 1, 2))
    }

    @Test
    fun `spooky covers the last week of october and is stronger on the night`() {
        assertEquals(emptyList<AtmosphereTheme>(), themes(2027, 10, 23))
        assertEquals(listOf(AtmosphereTheme.SPOOKY), themes(2027, 10, 24))
        assertFalse(at(2027, 10, 30, 22).single().strong)
        assertFalse(at(2027, 10, 31, 17).single().strong)
        assertTrue(at(2027, 10, 31, 18).single().strong)
        assertEquals(emptyList<AtmosphereTheme>(), themes(2027, 11, 1))
    }

    @Test
    fun `valentines is two days`() {
        assertEquals(emptyList<AtmosphereTheme>(), themes(2028, 2, 12))
        assertEquals(listOf(AtmosphereTheme.VALENTINES), themes(2028, 2, 13))
        assertEquals(listOf(AtmosphereTheme.VALENTINES), themes(2028, 2, 14))
        assertEquals(emptyList<AtmosphereTheme>(), themes(2028, 2, 15))
    }

    @Test
    fun `easter sundays 2025 to 2035`() {
        val sundays = mapOf(
            2025 to LocalDate.of(2025, 4, 20), 2026 to LocalDate.of(2026, 4, 5), 2027 to LocalDate.of(2027, 3, 28),
            2028 to LocalDate.of(2028, 4, 16), 2029 to LocalDate.of(2029, 4, 1), 2030 to LocalDate.of(2030, 4, 21),
            2031 to LocalDate.of(2031, 4, 13), 2032 to LocalDate.of(2032, 3, 28), 2033 to LocalDate.of(2033, 4, 17),
            2034 to LocalDate.of(2034, 4, 9), 2035 to LocalDate.of(2035, 3, 25)
        )
        sundays.forEach { (year, sunday) -> assertEquals(sunday, AtmosphereCalendar.easter(year)) }
    }

    @Test
    fun `easter covers good friday to easter monday`() {
        assertEquals(emptyList<AtmosphereTheme>(), themes(2027, 3, 25))
        assertEquals(listOf(AtmosphereTheme.EASTER), themes(2027, 3, 26))
        assertEquals(listOf(AtmosphereTheme.EASTER), themes(2027, 3, 28))
        assertEquals(listOf(AtmosphereTheme.EASTER), themes(2027, 3, 29))
        assertEquals(emptyList<AtmosphereTheme>(), themes(2027, 3, 30))
    }

    @Test
    fun `lunar new year dates 2025 to 2035`() {
        val firstDays = listOf(
            "2025-01-29", "2026-02-17", "2027-02-06", "2028-01-26", "2029-02-13", "2030-02-03",
            "2031-01-23", "2032-02-11", "2033-01-31", "2034-02-19", "2035-02-08"
        ).map(LocalDate::parse)
        firstDays.forEach { assertEquals(it, AtmosphereCalendar.lunarNewYear(it.year)) }
        assertNull(AtmosphereCalendar.lunarNewYear(2036))
    }

    @Test
    fun `lunar new year runs from the eve to the lantern festival`() {
        assertEquals(emptyList<AtmosphereTheme>(), themes(2028, 1, 24))
        assertEquals(AtmosphereDay(AtmosphereTheme.LUNAR_NEW_YEAR, strong = true), at(2028, 1, 25).single())
        assertEquals(AtmosphereDay(AtmosphereTheme.LUNAR_NEW_YEAR, strong = true), at(2028, 1, 26).single())
        assertEquals(AtmosphereDay(AtmosphereTheme.LUNAR_NEW_YEAR), at(2028, 1, 27).single())
        assertEquals(listOf(AtmosphereTheme.LUNAR_NEW_YEAR), themes(2028, 2, 9))
        assertEquals(emptyList<AtmosphereTheme>(), themes(2028, 2, 10))
        assertEquals(emptyList<AtmosphereTheme>(), themes(2036, 2, 1))
    }

    @Test
    fun `valentines comes before lunar new year when both cover a day`() {
        assertEquals(listOf(AtmosphereTheme.VALENTINES, AtmosphereTheme.LUNAR_NEW_YEAR), themes(2027, 2, 14))
        assertEquals(listOf(AtmosphereTheme.VALENTINES, AtmosphereTheme.LUNAR_NEW_YEAR), themes(2029, 2, 13))
        assertEquals(listOf(AtmosphereTheme.LUNAR_NEW_YEAR), themes(2027, 2, 15))
    }

    @Test
    fun `no day of any year has two special days apart from valentines inside lunar new year`() {
        var day = LocalDate.of(2025, 1, 1)
        while (day.year <= 2035) {
            val found = AtmosphereCalendar.specialDays(day.atTime(20, 0)).map { it.theme }
            assertTrue("$day $found", found.size <= 1 || found == listOf(AtmosphereTheme.VALENTINES, AtmosphereTheme.LUNAR_NEW_YEAR))
            day = day.plusDays(1)
        }
    }

    @Test
    fun `the time zone decides the hemisphere whatever the locale says`() {
        assertTrue(AtmosphereCalendar.southern(ZoneId.of("Australia/Brisbane"), "US"))
        assertTrue(AtmosphereCalendar.southern(ZoneId.of("Pacific/Auckland"), "US"))
        assertTrue(AtmosphereCalendar.southern(ZoneId.of("America/Argentina/Buenos_Aires"), "ES"))
        assertFalse(AtmosphereCalendar.southern(ZoneId.of("Europe/Berlin"), "AU"))
        assertFalse(AtmosphereCalendar.southern(ZoneId.of("America/New_York"), "US"))
        assertFalse(AtmosphereCalendar.southern(ZoneId.of("Asia/Tokyo"), "NZ"))
    }

    @Test
    fun `a box with no real time zone falls back to its country`() {
        assertTrue(AtmosphereCalendar.southern(ZoneId.of("UTC"), "au"))
        assertTrue(AtmosphereCalendar.southern(ZoneId.of("Etc/GMT-10"), "NZ"))
        assertFalse(AtmosphereCalendar.southern(ZoneId.of("UTC"), "US"))
        assertFalse(AtmosphereCalendar.southern(ZoneId.of("GMT"), ""))
    }
}
