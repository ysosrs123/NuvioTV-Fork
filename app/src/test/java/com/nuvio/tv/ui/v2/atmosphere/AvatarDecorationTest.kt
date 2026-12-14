package com.nuvio.tv.ui.v2.atmosphere

import com.nuvio.tv.domain.model.AtmosphereMode
import com.nuvio.tv.domain.model.AtmosphereSettings
import com.nuvio.tv.domain.model.AtmosphereTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class AvatarDecorationTest {
    private val withHats = setOf(AtmosphereTheme.CHRISTMAS, AtmosphereTheme.NEW_YEAR, AtmosphereTheme.SPOOKY, AtmosphereTheme.EASTER)

    @Test
    fun `only Christmas, New Year, Spooky and Easter decorate the avatars`() {
        assertEquals(withHats, AvatarDecorations.themes)
        AtmosphereTheme.entries.forEach {
            if (it in withHats) assertNotNull(it.name, AvatarDecorations.forTheme(it))
            else assertNull(it.name, AvatarDecorations.forTheme(it))
        }
    }

    @Test
    fun `every decoration has usable numbers`() {
        withHats.forEach { theme ->
            val spec = AvatarDecorations.forTheme(theme)!!
            assertTrue(theme.name, spec.drawable != 0)
            assertTrue(theme.name, spec.viewBoxWidth > 0f && spec.viewBoxHeight > 0f)
            assertTrue(theme.name, spec.widthOfAvatar in 0.3f..1.2f)
            assertTrue(theme.name, spec.leftFactor in 0f..1f && spec.topFactor in 0f..1f)
            assertTrue(theme.name, spec.pivotX in 0f..1f && spec.pivotY in 0f..1f)
            assertTrue(theme.name, spec.rotateDeg in -30f..30f)
        }
    }

    @Test
    fun `the Santa hat sits where its placement file puts it`() {
        val p = AvatarDecorations.place(AvatarDecorations.forTheme(AtmosphereTheme.CHRISTMAS)!!, 100f, rtl = false)
        assertEquals(84f, p.width, 1e-3f)
        assertEquals(84f * 170f / 200f, p.height, 1e-3f)
        assertEquals(50f - 0.72f * 84f, p.left, 1e-3f)
        assertEquals(-0.47f * 84f, p.top, 1e-3f)
        assertEquals(-17f, p.rotateDeg, 0f)
    }

    @Test
    fun `sizes and positions scale with the avatar`() {
        withHats.forEach { theme ->
            val spec = AvatarDecorations.forTheme(theme)!!
            val small = AvatarDecorations.place(spec, 56f, rtl = false)
            val large = AvatarDecorations.place(spec, 144f, rtl = false)
            val k = 144f / 56f
            assertEquals(theme.name, small.width * k, large.width, 1e-3f)
            assertEquals(theme.name, small.height * k, large.height, 1e-3f)
            assertEquals(theme.name, small.left * k, large.left, 1e-3f)
            assertEquals(theme.name, small.top * k, large.top, 1e-3f)
            assertEquals(theme.name, small.rotateDeg, large.rotateDeg, 0f)
        }
    }

    @Test
    fun `right to left mirrors across the avatar's centre line`() {
        withHats.forEach { theme ->
            val spec = AvatarDecorations.forTheme(theme)!!
            val size = 110f
            val ltr = AvatarDecorations.place(spec, size, rtl = false)
            val rtl = AvatarDecorations.place(spec, size, rtl = true)
            assertEquals(theme.name, size - (ltr.left + ltr.width), rtl.left, 1e-3f)
            assertEquals(theme.name, ltr.top, rtl.top, 0f)
            assertEquals(theme.name, ltr.width, rtl.width, 0f)
            assertEquals(theme.name, -ltr.rotateDeg, rtl.rotateDeg, 0f)
            assertEquals(theme.name, 1f - ltr.pivotX, rtl.pivotX, 1e-6f)
            assertEquals(theme.name, ltr.pivotY, rtl.pivotY, 0f)
            assertTrue(theme.name, rtl.mirrored && !ltr.mirrored)
            val ltrPivot = ltr.left + ltr.pivotX * ltr.width
            val rtlPivot = rtl.left + rtl.pivotX * rtl.width
            assertEquals(theme.name, size / 2f - ltrPivot, rtlPivot - size / 2f, 1e-3f)
        }
    }

    @Test
    fun `the bunny ears stand centred and upright`() {
        val p = AvatarDecorations.place(AvatarDecorations.forTheme(AtmosphereTheme.EASTER)!!, 100f, rtl = false)
        assertEquals(50f, p.left + p.width / 2f, 1e-3f)
        assertEquals(0f, p.rotateDeg, 0f)
    }

    private val december10 = LocalDateTime.of(2026, 12, 10, 20, 0)
    private val march3 = LocalDateTime.of(2027, 3, 3, 20, 0)

    @Test
    fun `an avatar gets a hat only from its own profile's theme and switch`() {
        val always = AtmosphereSettings(mode = AtmosphereMode.ALWAYS, alwaysTheme = AtmosphereTheme.CHRISTMAS)
        assertEquals(AtmosphereTheme.CHRISTMAS, AvatarDecorations.hatTheme(always, march3))
        assertNull(AvatarDecorations.hatTheme(always.copy(avatarDecorations = false), march3))
        assertNull(AvatarDecorations.hatTheme(AtmosphereSettings(mode = AtmosphereMode.OFF), december10))
        assertNull(AvatarDecorations.hatTheme(always.copy(alwaysTheme = AtmosphereTheme.STORM), march3))
    }

    @Test
    fun `special days give a hat only on a day that has one and is not skipped`() {
        val special = AtmosphereSettings(mode = AtmosphereMode.SPECIAL_DAYS)
        assertEquals(AtmosphereTheme.CHRISTMAS, AvatarDecorations.hatTheme(special, december10))
        assertNull(AvatarDecorations.hatTheme(special, march3.withMonth(8)))
        assertNull(AvatarDecorations.hatTheme(special.copy(skippedSpecialDays = setOf(AtmosphereTheme.CHRISTMAS)), december10))
    }

    @Test
    fun `the picker map holds only the avatars that get a hat`() {
        val map = AvatarDecorations.hatThemes(mapOf(
            1 to AtmosphereSettings(mode = AtmosphereMode.SPECIAL_DAYS),
            2 to AtmosphereSettings(mode = AtmosphereMode.OFF),
            3 to AtmosphereSettings(mode = AtmosphereMode.ALWAYS, alwaysTheme = AtmosphereTheme.SPOOKY, avatarDecorations = false),
            4 to AtmosphereSettings(mode = AtmosphereMode.ALWAYS, alwaysTheme = AtmosphereTheme.EASTER)
        ), december10)
        assertEquals(mapOf(1 to AtmosphereTheme.CHRISTMAS, 4 to AtmosphereTheme.EASTER), map)
    }

    @Test
    fun `a redraw at the same size reuses the placement`() {
        val spec = AvatarDecorations.forTheme(AtmosphereTheme.CHRISTMAS)!!
        val cache = AvatarDecorationCache(spec, rtl = true)
        val first = cache.placementFor(110f)
        assertSame(first, cache.placementFor(110f))
        val bigger = cache.placementFor(144f)
        assertNotSame(first, bigger)
        assertEquals(AvatarDecorations.place(spec, 144f, rtl = true), bigger)
        assertSame(bigger, cache.placementFor(144f))
    }
}
