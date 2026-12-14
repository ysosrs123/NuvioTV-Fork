package com.nuvio.tv.ui.v2.appearance

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import com.nuvio.tv.domain.model.GlassTintMode
import com.nuvio.tv.domain.model.V2AppearancePreferences
import com.nuvio.tv.domain.model.VisualStyle
import com.nuvio.tv.ui.theme.ThemeColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiquidTintTest {
    private val eps = 1e-4f

    @Test
    fun `the palette is the subtle set, exactly`() {
        val expected = mapOf(
            GlassTintMode.BLACK to 0x0E0F12, GlassTintMode.SLATE to 0x5E646C, GlassTintMode.MIDNIGHT to 0x3A5478,
            GlassTintMode.OCEAN to 0x3E7377, GlassTintMode.EMERALD to 0x4C7560, GlassTintMode.AMBER to 0xA8814F,
            GlassTintMode.COPPER to 0x98634A, GlassTintMode.RUBY to 0x86424D, GlassTintMode.ROSE to 0xA3727F,
            GlassTintMode.AMETHYST to 0x6A5F93, GlassTintMode.ICE to 0x91A9B6
        )
        assertEquals(expected, GlassTintMode.entries.filter { it.rgb != null }.associateWith { it.rgb })
        listOf(GlassTintMode.NEUTRAL, GlassTintMode.ACCENT, GlassTintMode.FROM_ARTWORK).forEach { assertFalse(it.ownColour) }
        assertTrue(GlassTintMode.CUSTOM.ownColour)
        assertTrue(GlassTintMode.ICE.ownColour)
    }

    @Test
    fun `each Glass colour resolves to its own colour, the accent or the artwork`() {
        val accent = Color(0xFF2E7DD7)
        val art = Color(0xFFAA5500)
        assertNull(LiquidTint.resolve(GlassTintMode.NEUTRAL, 0, accent, art))
        assertEquals(accent, LiquidTint.resolve(GlassTintMode.ACCENT, 0, accent, art))
        assertEquals(art, LiquidTint.resolve(GlassTintMode.FROM_ARTWORK, 0, accent, art))
        assertEquals(accent, LiquidTint.resolve(GlassTintMode.FROM_ARTWORK, 0, accent, null))
        assertEquals(Color(0xFF3A5478), LiquidTint.resolve(GlassTintMode.MIDNIGHT, 0, accent, art))
        assertEquals(Color(0xFF123456), LiquidTint.resolve(GlassTintMode.CUSTOM, 0x7F123456, accent, art))
    }

    @Test
    fun `pages without a title leave the glass clear only for colours that come from the artwork`() {
        GlassTintMode.entries.forEach {
            listOf(false, true).forEach { adaptive ->
                assertEquals(it, glassModeShown(it, adaptive, titleShown = true))
                val stale = it == GlassTintMode.FROM_ARTWORK || (it == GlassTintMode.ACCENT && adaptive)
                assertEquals(if (stale) GlassTintMode.NEUTRAL else it, glassModeShown(it, adaptive, titleShown = false))
            }
        }
    }

    @Test
    fun `the title colour shows only while a page holds it`() {
        val art = Color(0xFFAA5500)
        val state = ArtworkAccentState(mutableStateOf(art))
        assertNull(state.shownColor())
        state.hold()
        state.hold()
        state.release()
        assertEquals(art, state.shownColor())
        state.release()
        assertNull(state.shownColor())
    }

    @Test
    fun `the glass colour row shows a dot only for a colour there is to show`() {
        val accent = Color(0xFF2E7DD7)
        fun dot(mode: GlassTintMode) = com.nuvio.tv.ui.screens.settings.glassColourDot(mode, 0x123456, accent)
        assertNull(dot(GlassTintMode.NEUTRAL))
        assertNull(dot(GlassTintMode.FROM_ARTWORK))
        assertEquals(accent, dot(GlassTintMode.ACCENT))
        assertEquals(Color(0xFF3A5478), dot(GlassTintMode.MIDNIGHT))
        assertEquals(Color(0xFF123456), dot(GlassTintMode.CUSTOM))
    }

    @Test
    fun `only Black is smoked glass`() {
        assertTrue(LiquidTint.isBlack(Color(0xFF0E0F12)))
        GlassTintMode.entries.mapNotNull { it.rgb }.filter { it != 0x0E0F12 }.forEach {
            assertFalse(Integer.toHexString(it), LiquidTint.isBlack(Color(0xFF000000.toInt() or it)))
        }
    }

    @Test
    fun `a cast keeps half the picture's colour, pulls 44 percent towards the hue and darkens a little`() {
        val tint = Color(0xFF3A5478)
        val h = LiquidTint.hue(tint)
        assertEquals(1f, h[2], eps)
        assertEquals(0x3A / 255f / (0x78 / 255f), h[0], eps)
        val grey = floatArrayOf(.5f, .5f, .5f)
        val middle = LiquidTint.cast(grey, tint, 0f)
        for (i in 0..2) assertEquals(.5f * (1f + (h[i] - 1f) * .44f) * .86f, middle[i], eps)
        val red = floatArrayOf(1f, 0f, 0f)
        val l = .2126f
        val keptRed = LiquidTint.cast(red, Color(0xFF808080), 0f)
        assertEquals((l + (1f - l) * .5f) * .86f, keptRed[0], eps)
        assertEquals((l * .5f) * .86f, keptRed[1], eps)
    }

    @Test
    fun `the rim takes a touch more of the hue`() {
        val tint = Color(0xFFA8814F)
        val middle = LiquidTint.cast(floatArrayOf(.6f, .6f, .6f), tint, 0f)
        val rim = LiquidTint.cast(floatArrayOf(.6f, .6f, .6f), tint, 1f)
        val h = LiquidTint.hue(tint)
        for (i in 0..2) assertEquals(middle[i] + (middle[i] * h[i] - middle[i]) * .14f, rim[i], eps)
        assertTrue(rim[2] < middle[2])
        assertEquals(middle[0], rim[0], eps)
    }

    @Test
    fun `Black dims and greys the picture, a little more at the rim`() {
        val black = Color(0xFF0E0F12)
        val out = LiquidTint.cast(floatArrayOf(1f, 0f, 0f), black, 0f)
        val l = .2126f
        assertEquals(1f * .3f + (l * .3f - .3f) * .55f, out[0], eps)
        assertEquals(l * .3f * .55f, out[1], eps)
        val rim = LiquidTint.cast(floatArrayOf(1f, 0f, 0f), black, 1f)
        assertEquals(out[0] * .65f, rim[0], eps)
    }

    @Test
    fun `the focused row is 16 percent tint over 11 percent white, with Arc's white ring`() {
        val tint = Color(0xFF3A5478)
        val fill = LiquidTint.focusFill(tint)
        val alpha = .16f + .84f * .11f
        assertEquals(alpha, fill.alpha, 1f / 255f)
        assertEquals((.16f * tint.red + .84f * .11f) / alpha, fill.red, 1f / 255f)
        assertEquals((.16f * tint.blue + .84f * .11f) / alpha, fill.blue, 1f / 255f)
        assertNull(LiquidTint.focusLine(tint))
        assertEquals(Color.White.copy(alpha = .62f), LiquidTint.FocusRing)
    }

    @Test
    fun `with Black the focused row is a silver pane with a fine line`() {
        val black = Color(0xFF0E0F12)
        assertEquals(Color.White.copy(alpha = .17f), LiquidTint.focusFill(black))
        assertEquals(Color.White.copy(alpha = .55f), LiquidTint.focusLine(black))
    }

    @Test
    fun `player smoke is the tint deepened, the film faintly through it`() {
        val smoke = LiquidTint.playerSmoke(Color(0xFF91A9B6))
        assertEquals(.85f, smoke.alpha, 1f / 255f)
        assertEquals(0x91 / 255f * .34f, smoke.red, 1f / 255f)
        val neutral = LiquidTint.playerSmoke(null, .4f)
        assertEquals(.4f, neutral.alpha, 1f / 255f)
        assertEquals(neutral.red, neutral.green, .02f)
    }

    @Test
    fun `Frosted Glass takes the tint more mildly than Liquid Glass`() {
        val tint = Color(0xFF4C7560)
        assertTrue(LiquidTint.panelTint(tint, frosted = true).alpha < LiquidTint.panelTint(tint, frosted = false).alpha)
        assertEquals(tint.green * .55f, LiquidTint.panelTint(tint, frosted = false).green, 1f / 255f)
    }

    @Test
    fun `a matched accent keeps the tint's hue and is bright enough to read, Black's is silver`() {
        val midnight = LiquidTint.accentFor(Color(0xFF3A5478))
        assertEquals(.78f, midnight.blue, 1f / 255f)
        assertEquals(0x3A / 255f / (0x78 / 255f) * .78f, midnight.red, 1f / 255f)
        assertEquals(LiquidTint.Silver, LiquidTint.accentFor(Color(0xFF0E0F12)))
        val bright = Color(0xFFD0D0D0)
        assertEquals(bright, LiquidTint.accentFor(bright))
    }

    @Test
    fun `the accent follows the glass only when asked, and only for a colour of its own`() {
        val theme = ThemeColors.Ocean
        val off = v2Palette(theme, V2AppearancePreferences(visualStyle = VisualStyle.LIQUID_GLASS, glassTintMode = GlassTintMode.AMBER))
        assertEquals(theme.secondary, off.secondary)
        val on = v2Palette(theme, V2AppearancePreferences(visualStyle = VisualStyle.LIQUID_GLASS, glassTintMode = GlassTintMode.AMBER,
            matchAccentToGlass = true))
        assertEquals(LiquidTint.accentFor(Color(0xFFA8814F)), on.secondary)
        assertEquals(listOf(on.secondary), on.accentGradient)
        val picture = v2Palette(theme, V2AppearancePreferences(visualStyle = VisualStyle.LIQUID_GLASS, glassTintMode = GlassTintMode.NEUTRAL,
            matchAccentToGlass = true))
        assertEquals(theme.secondary, picture.secondary)
        val solid = v2Palette(theme, V2AppearancePreferences(visualStyle = VisualStyle.OBSIDIAN, glassTintMode = GlassTintMode.AMBER,
            matchAccentToGlass = true))
        assertEquals(theme.secondary, solid.secondary)
    }
}
