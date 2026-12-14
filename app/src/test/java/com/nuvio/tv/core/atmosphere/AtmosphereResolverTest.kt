package com.nuvio.tv.core.atmosphere

import com.nuvio.tv.domain.model.AtmosphereAmount
import com.nuvio.tv.domain.model.AtmosphereMode
import com.nuvio.tv.domain.model.AtmosphereSettings
import com.nuvio.tv.domain.model.AtmosphereTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class AtmosphereResolverTest {
    private val christmasEve = LocalDateTime.of(2026, 12, 24, 20, 0)
    private val plainDay = LocalDateTime.of(2026, 7, 9, 20, 0)
    private val around = AtmosphereSurroundings(
        v2Interface = true,
        budget = AtmosphereBudget.PERFORMANCE,
        reducedMotion = false,
        calmDisplay = false,
        introAnimation = true,
        introSound = true,
        southern = true
    )
    private val special = AtmosphereSettings(mode = AtmosphereMode.SPECIAL_DAYS)
    private val always = AtmosphereSettings(mode = AtmosphereMode.ALWAYS, alwaysTheme = AtmosphereTheme.COSY)

    private fun resolve(settings: AtmosphereSettings, now: LocalDateTime = christmasEve, surroundings: AtmosphereSurroundings = around) =
        AtmosphereResolver.resolve(settings, now, surroundings)

    @Test
    fun `a new profile follows the special days, and off shows nothing`() {
        assertEquals(AtmosphereMode.SPECIAL_DAYS, AtmosphereSettings().mode)
        assertNull(resolve(AtmosphereSettings(mode = AtmosphereMode.OFF)))
        assertNull(resolve(AtmosphereSettings(mode = AtmosphereMode.OFF, alwaysTheme = AtmosphereTheme.NEON)))
    }

    @Test
    fun `the original interface never gets one`() {
        assertNull(resolve(special, surroundings = around.copy(v2Interface = false)))
        assertNull(resolve(always, surroundings = around.copy(v2Interface = false)))
    }

    @Test
    fun `special days follow the calendar`() {
        val eve = resolve(special)!!
        assertEquals(AtmosphereTheme.CHRISTMAS, eve.theme)
        assertTrue(eve.strong)
        assertNull(resolve(special, plainDay))
    }

    @Test
    fun `a skipped special day falls through to the next one or to nothing`() {
        val valentinesInLunar = LocalDateTime.of(2027, 2, 14, 12, 0)
        assertEquals(AtmosphereTheme.VALENTINES, resolve(special, valentinesInLunar)!!.theme)
        val noValentines = special.copy(skippedSpecialDays = setOf(AtmosphereTheme.VALENTINES))
        assertEquals(AtmosphereTheme.LUNAR_NEW_YEAR, resolve(noValentines, valentinesInLunar)!!.theme)
        assertNull(resolve(special.copy(skippedSpecialDays = setOf(AtmosphereTheme.CHRISTMAS))))
    }

    @Test
    fun `always shows the chosen theme on any day and ignores the calendar`() {
        assertEquals(AtmosphereTheme.COSY, resolve(always, plainDay)!!.theme)
        val onChristmas = resolve(always)!!
        assertEquals(AtmosphereTheme.COSY, onChristmas.theme)
        assertFalse(onChristmas.strong)
        assertFalse(onChristmas.greeting)
    }

    @Test
    fun `a special day theme can be kept all year without its dated parts`() {
        val fireworks = AtmosphereSettings(mode = AtmosphereMode.ALWAYS, alwaysTheme = AtmosphereTheme.NEW_YEAR)
        val july = resolve(fireworks, plainDay)!!
        assertEquals(AtmosphereTheme.NEW_YEAR, july.theme)
        assertEquals(AtmospherePhase.NORMAL, july.phase)
        assertFalse(july.strong)
        assertFalse(july.greeting)
        assertTrue(july.moving)
        assertTrue(july.avatarDecorations)

        val snow = AtmosphereSettings(mode = AtmosphereMode.ALWAYS, alwaysTheme = AtmosphereTheme.CHRISTMAS)
        assertFalse(resolve(snow, plainDay)!!.greeting)
        val onTheEve = resolve(snow)!!
        assertTrue(onTheEve.strong)
        assertTrue(onTheEve.greeting)
        assertFalse(resolve(snow.copy(greeting = false))!!.greeting)

        val countdown = resolve(fireworks, LocalDateTime.of(2026, 12, 31, 21, 0))!!
        assertEquals(AtmospherePhase.NEW_YEAR_COUNTDOWN, countdown.phase)
        assertTrue(countdown.greeting)
    }

    @Test
    fun `always ignores the skipped list, which belongs to special days`() {
        val snow = AtmosphereSettings(
            mode = AtmosphereMode.ALWAYS, alwaysTheme = AtmosphereTheme.CHRISTMAS,
            skippedSpecialDays = setOf(AtmosphereTheme.CHRISTMAS)
        )
        assertEquals(AtmosphereTheme.CHRISTMAS, resolve(snow, plainDay)!!.theme)
    }

    @Test
    fun `the greeting belongs to special days and has its own switch`() {
        assertTrue(resolve(special)!!.greeting)
        assertFalse(resolve(special.copy(greeting = false))!!.greeting)
    }

    @Test
    fun `the amount is a share of what the box may draw`() {
        val less = resolve(special.copy(amount = AtmosphereAmount.LESS))!!.density
        val normal = resolve(special)!!.density
        val more = resolve(special.copy(amount = AtmosphereAmount.MORE))!!.density
        assertTrue(less > 0f && less < normal && normal < more)
        assertEquals(AtmosphereResolver.PERFORMANCE_ROOM, more, 0f)
        assertEquals(1f, AtmosphereResolver.room(AtmosphereBudget.ENHANCED), 0f)
        assertEquals(1f, AtmosphereResolver.room(AtmosphereBudget.MAXIMUM), 0f)
        assertEquals(AtmosphereBudget.PERFORMANCE, resolve(special.copy(amount = AtmosphereAmount.MORE))!!.budget)
    }

    @Test
    fun `the pace of rare moments follows the amount alone, not the box`() {
        val less = resolve(special.copy(amount = AtmosphereAmount.LESS))!!.pace
        val normal = resolve(special)!!.pace
        val more = resolve(special.copy(amount = AtmosphereAmount.MORE))!!.pace
        assertEquals(1f, normal, 0f)
        assertTrue(less < normal && normal < more)
        val big = resolve(special.copy(amount = AtmosphereAmount.MORE), surroundings = around.copy(budget = AtmosphereBudget.MAXIMUM))!!
        assertEquals(more, big.pace, 0f)
    }

    @Test
    fun `a small box keeps the still parts only`() {
        val small = resolve(special, surroundings = around.copy(budget = AtmosphereBudget.STATIC))!!
        assertFalse(small.moving)
        assertTrue(small.greeting)
        assertTrue(small.avatarDecorations)
        assertFalse(small.opening)
        assertFalse(small.openingSound)
        assertFalse(small.momentSounds)
        assertFalse(small.backgroundSound)
    }

    @Test
    fun `remove animations stops movement and sound`() {
        val still = resolve(special.copy(backgroundSound = true), surroundings = around.copy(reducedMotion = true))!!
        assertFalse(still.moving)
        assertFalse(still.opening)
        assertFalse(still.openingSound)
        assertFalse(still.momentSounds)
        assertFalse(still.backgroundSound)
        assertTrue(still.greeting)
    }

    @Test
    fun `the intro switches still rule the opening`() {
        val noAnimation = resolve(special, surroundings = around.copy(introAnimation = false))!!
        assertFalse(noAnimation.opening)
        assertFalse(noAnimation.openingSound)
        assertTrue(noAnimation.moving)
        val noSound = resolve(special, surroundings = around.copy(introSound = false))!!
        assertTrue(noSound.opening)
        assertFalse(noSound.openingSound)
        assertFalse(noSound.momentSounds)
    }

    @Test
    fun `sounds have their own switches and the background one starts off`() {
        val defaults = resolve(special)!!
        assertTrue(defaults.openingSound)
        assertTrue(defaults.momentSounds)
        assertFalse(defaults.backgroundSound)
        assertFalse(resolve(special.copy(openingSound = false))!!.openingSound)
        assertFalse(resolve(special.copy(momentSounds = false))!!.momentSounds)
        assertTrue(resolve(special.copy(backgroundSound = true))!!.backgroundSound)
    }

    @Test
    fun `less flashing is off until asked for or the display is set calm`() {
        assertFalse(resolve(special)!!.lessFlashing)
        assertTrue(resolve(special.copy(lessFlashing = true))!!.lessFlashing)
        assertTrue(resolve(special, surroundings = around.copy(calmDisplay = true))!!.lessFlashing)
    }

    @Test
    fun `resolving changes nothing and off gives back exactly nothing`() {
        val before = special.copy(skippedSpecialDays = setOf(AtmosphereTheme.SPOOKY), amount = AtmosphereAmount.MORE)
        val kept = before.copy()
        resolve(before)
        assertEquals(kept, before)
        assertNull(resolve(before.copy(mode = AtmosphereMode.OFF)))
        assertEquals(resolve(before), resolve(before.copy(mode = AtmosphereMode.OFF).copy(mode = AtmosphereMode.SPECIAL_DAYS)))
    }
}
