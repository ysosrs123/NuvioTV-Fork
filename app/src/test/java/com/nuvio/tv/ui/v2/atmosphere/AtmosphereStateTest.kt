package com.nuvio.tv.ui.v2.atmosphere

import com.nuvio.tv.R
import com.nuvio.tv.core.atmosphere.AtmosphereBudget
import com.nuvio.tv.core.atmosphere.AtmosphereCalendar
import com.nuvio.tv.core.atmosphere.AtmospherePhase
import com.nuvio.tv.core.image.HomeLoadLevel
import com.nuvio.tv.domain.model.AtmosphereTheme
import com.nuvio.tv.ui.v2.quality.VisualQualityTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime

class AtmosphereStateTest {
    @Test
    fun `a small box moves nothing whatever its quality level`() {
        VisualQualityTier.entries.forEach {
            assertEquals(AtmosphereBudget.STATIC, atmosphereBudget(it, HomeLoadLevel.Small))
        }
    }

    @Test
    fun `other boxes draw to their quality level and never above it`() {
        assertEquals(AtmosphereBudget.PERFORMANCE, atmosphereBudget(VisualQualityTier.PERFORMANCE, HomeLoadLevel.Full))
        assertEquals(AtmosphereBudget.ENHANCED, atmosphereBudget(VisualQualityTier.ENHANCED, HomeLoadLevel.Full))
        assertEquals(AtmosphereBudget.MAXIMUM, atmosphereBudget(VisualQualityTier.MAXIMUM, HomeLoadLevel.Full))
    }

    @Test
    fun `every special day has a greeting and no any-time theme has one`() {
        AtmosphereTheme.specialDays.forEach { assertNotNull(it.name, atmosphereGreetingRes(it, AtmospherePhase.NORMAL)) }
        AtmosphereTheme.anyTime.forEach { assertNull(it.name, atmosphereGreetingRes(it, AtmospherePhase.NORMAL)) }
    }

    @Test
    fun `new year greets the eve and the day differently`() {
        assertEquals(R.string.atmosphere_greeting_new_year_eve, atmosphereGreetingRes(AtmosphereTheme.NEW_YEAR, AtmospherePhase.NEW_YEAR_EVE))
        assertEquals(R.string.atmosphere_greeting_new_year_eve, atmosphereGreetingRes(AtmosphereTheme.NEW_YEAR, AtmospherePhase.NEW_YEAR_COUNTDOWN))
        assertEquals(R.string.atmosphere_greeting_new_year, atmosphereGreetingRes(AtmosphereTheme.NEW_YEAR, AtmospherePhase.NEW_YEAR_DAY))
        assertEquals(R.string.atmosphere_greeting_new_year, atmosphereGreetingRes(AtmosphereTheme.NEW_YEAR, AtmospherePhase.NEW_YEAR_MIDNIGHT))
    }

    @Test
    fun `the clock keeps the hour, and the minute through the first hour of the year`() {
        assertEquals(LocalDateTime.of(2026, 12, 31, 23, 0), atmosphereClock(LocalDateTime.of(2026, 12, 31, 23, 59, 30)))
        assertEquals(LocalDateTime.of(2027, 1, 1, 0, 7), atmosphereClock(LocalDateTime.of(2027, 1, 1, 0, 7, 42)))
        assertEquals(LocalDateTime.of(2027, 1, 1, 0, 15), atmosphereClock(LocalDateTime.of(2027, 1, 1, 0, 15, 1)))
        assertEquals(LocalDateTime.of(2027, 1, 1, 0, 16), atmosphereClock(LocalDateTime.of(2027, 1, 1, 0, 16)))
        assertEquals(LocalDateTime.of(2027, 1, 1, 1, 0), atmosphereClock(LocalDateTime.of(2027, 1, 1, 1, 20)))
    }

    @Test
    fun `the new year show runs once, from midnight for its fifteen minutes`() {
        var at = LocalDateTime.of(2026, 12, 31, 23, 50, 20)
        val end = LocalDateTime.of(2027, 1, 1, 1, 10)
        val phases = ArrayList<AtmospherePhase>()
        while (at <= end) {
            val phase = AtmosphereCalendar.specialDays(atmosphereClock(at)).single().phase
            if (phases.lastOrNull() != phase) phases += phase
            val expected = when {
                at.dayOfMonth == 31 -> AtmospherePhase.NEW_YEAR_COUNTDOWN
                at.hour == 0 && at.minute < 15 -> AtmospherePhase.NEW_YEAR_MIDNIGHT
                else -> AtmospherePhase.NEW_YEAR_DAY
            }
            assertEquals("$at", expected, phase)
            at = at.plusMinutes(1)
        }
        assertEquals(listOf(AtmospherePhase.NEW_YEAR_COUNTDOWN, AtmospherePhase.NEW_YEAR_MIDNIGHT, AtmospherePhase.NEW_YEAR_DAY), phases)
    }
}
