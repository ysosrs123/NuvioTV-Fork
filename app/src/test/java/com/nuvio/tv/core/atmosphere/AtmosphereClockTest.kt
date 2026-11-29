package com.nuvio.tv.core.atmosphere

import com.nuvio.tv.domain.model.AtmosphereMode
import com.nuvio.tv.domain.model.AtmosphereSettings
import com.nuvio.tv.domain.model.AtmosphereTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class AtmosphereClockTest {
    private val real = LocalDateTime.of(2026, 11, 28, 10, 7, 33)
    private val around = AtmosphereSurroundings(
        v2Interface = true,
        budget = AtmosphereBudget.ENHANCED,
        reducedMotion = false,
        calmDisplay = false,
        introAnimation = true,
        introSound = true,
        southern = true
    )
    private val special = AtmosphereSettings(mode = AtmosphereMode.SPECIAL_DAYS)

    private fun pretended(moment: LocalDateTime, later: Long = 0): ActiveAtmosphere? {
        AtmosphereClock.pretend(moment, real)
        return AtmosphereResolver.resolve(special, AtmosphereClock.now(real.plusMinutes(later)), around)
    }

    @After
    fun backToTheRealDate() = AtmosphereClock.pretend(null)

    @Test
    fun `without a pretended date the clock is the real one`() {
        assertEquals(0L, AtmosphereClock.shiftMinutes.value)
        assertEquals(real, AtmosphereClock.now(real))
        assertNull(AtmosphereResolver.resolve(special, AtmosphereClock.now(real), around))
    }

    @Test
    fun `a pretended date moves the clock by whole minutes and keeps it running`() {
        AtmosphereClock.pretend(LocalDateTime.of(2026, 12, 24, 19, 30), real)
        assertEquals(LocalDateTime.of(2026, 12, 24, 19, 30, 33), AtmosphereClock.now(real))
        assertEquals(LocalDateTime.of(2026, 12, 24, 20, 30, 33), AtmosphereClock.now(real.plusHours(1)))
        AtmosphereClock.pretend(null, real)
        assertEquals(real, AtmosphereClock.now(real))
    }

    @Test
    fun `christmas eve brings the strong day and the greeting`() {
        val eve = pretended(LocalDateTime.of(2026, 12, 24, 19, 30))!!
        assertEquals(AtmosphereTheme.CHRISTMAS, eve.theme)
        assertTrue(eve.strong)
        assertTrue(eve.greeting)
        val earlier = pretended(LocalDateTime.of(2026, 12, 10, 12, 0))!!
        assertEquals(AtmosphereTheme.CHRISTMAS, earlier.theme)
        assertFalse(earlier.strong)
    }

    @Test
    fun `new year walks through the eve, the countdown, the show at midnight and the day`() {
        val afternoon = pretended(LocalDateTime.of(2026, 12, 31, 15, 0))!!
        assertEquals(AtmospherePhase.NEW_YEAR_EVE, afternoon.phase)
        assertFalse(afternoon.strong)
        val late = pretended(LocalDateTime.of(2026, 12, 31, 23, 58))!!
        assertEquals(AtmosphereTheme.NEW_YEAR, late.theme)
        assertEquals(AtmospherePhase.NEW_YEAR_COUNTDOWN, late.phase)
        assertFalse(late.strong)
        val midnight = pretended(LocalDateTime.of(2026, 12, 31, 23, 58), later = 2)!!
        assertEquals(AtmospherePhase.NEW_YEAR_MIDNIGHT, midnight.phase)
        assertTrue(midnight.strong)
        assertTrue(midnight.greeting)
        val after = pretended(LocalDateTime.of(2026, 12, 31, 23, 58), later = 20)!!
        assertEquals(AtmospherePhase.NEW_YEAR_DAY, after.phase)
        assertFalse(after.strong)
    }

    @Test
    fun `halloween night is strong and an ordinary day shows nothing`() {
        assertTrue(pretended(LocalDateTime.of(2027, 10, 31, 20, 0))!!.strong)
        assertFalse(pretended(LocalDateTime.of(2027, 10, 26, 12, 0))!!.strong)
        assertNull(pretended(LocalDateTime.of(2027, 3, 15, 12, 0)))
    }

    @Test
    fun `the date from the system switch is read as a local date and time`() {
        assertEquals(LocalDateTime.of(2026, 12, 31, 23, 58), AtmosphereClock.parse(" 2026-12-31T23:58 "))
        assertNull(AtmosphereClock.parse(""))
        assertNull(AtmosphereClock.parse(null))
        assertNull(AtmosphereClock.parse("christmas"))
    }

    @Test
    fun `every special day has a sample moment inside its dates`() {
        listOf(LocalDate.of(2026, 11, 28), LocalDate.of(2027, 6, 1), LocalDate.of(2027, 12, 31)).forEach { today ->
            AtmosphereTheme.specialDays.forEach { theme ->
                val moment = AtmosphereSamples.moment(theme, today)
                assertNotNull("$theme from $today", moment)
                assertFalse("$theme from $today", moment!!.toLocalDate().isBefore(today))
                val shown = AtmosphereResolver.resolve(
                    AtmosphereSettings(mode = AtmosphereMode.ALWAYS, alwaysTheme = theme), moment, around
                )!!
                assertEquals(theme, shown.theme)
                assertTrue("$theme from $today", shown.greeting)
            }
            AtmosphereTheme.anyTime.forEach { assertNull(AtmosphereSamples.moment(it, today)) }
        }
    }

    @Test
    fun `the moments offered for a pretended date each show their own theme`() {
        listOf(LocalDate.of(2026, 11, 28), LocalDate.of(2027, 6, 1)).forEach { today ->
            val moments = AtmosphereSamples.moments(today)
            assertEquals(moments.sortedBy { it.second }, moments)
            moments.forEach { (theme, at) ->
                assertEquals("$at", theme, AtmosphereResolver.resolve(special, at, around)?.theme)
            }
            assertTrue(moments.any { (_, at) -> AtmosphereResolver.resolve(special, at, around)?.phase == AtmospherePhase.NEW_YEAR_COUNTDOWN })
            assertEquals(
                setOf(AtmosphereTheme.CHRISTMAS, AtmosphereTheme.SPOOKY, AtmosphereTheme.LUNAR_NEW_YEAR),
                moments.filter { (_, at) -> AtmosphereResolver.resolve(special, at, around)?.strong == true }.mapNotNull { it.first }.toSet()
            )
            assertEquals(AtmosphereTheme.specialDays.toSet(), moments.mapNotNull { it.first }.toSet())
        }
    }
}
