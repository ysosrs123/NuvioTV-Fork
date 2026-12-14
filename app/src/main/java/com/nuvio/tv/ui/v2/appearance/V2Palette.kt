package com.nuvio.tv.ui.v2.appearance

import androidx.compose.ui.graphics.Color
import com.nuvio.tv.domain.model.V2AppearancePreferences
import com.nuvio.tv.domain.model.VisualStyle
import com.nuvio.tv.ui.theme.ThemeColorPalette

/**
 * Keep the existing accent (including supporter palettes), while style owns all dark surfaces. With "Match the accent to
 * the glass" a glass look's own Glass colour becomes the accent.
 */
fun v2Palette(accent: ThemeColorPalette, appearance: V2AppearancePreferences, theme: com.nuvio.tv.domain.model.AppTheme? = null): ThemeColorPalette {
    val tint = if (appearance.matchAccentToGlass && appearance.visualStyle.isGlass)
        LiquidTint.ownColour(appearance.glassTintMode, appearance.glassTintCustom) else null
    return lookPalette(if (tint == null) accent else glassAccent(accent, LiquidTint.accentFor(tint)), appearance, theme)
}

/** [accent] with its accent colours replaced by [colour]; surfaces untouched. */
internal fun glassAccent(accent: ThemeColorPalette, colour: Color): ThemeColorPalette {
    val ring = androidx.compose.ui.graphics.lerp(colour, Color.White, .35f)
    return accent.copy(
        secondary = colour,
        secondaryVariant = androidx.compose.ui.graphics.lerp(colour, Color.Black, .25f),
        accentGradient = listOf(colour),
        focusRing = ring,
        focusRingGradient = listOf(ring),
        focusBackground = colour.copy(alpha = .12f)
    )
}

private fun lookPalette(accent: ThemeColorPalette, appearance: V2AppearancePreferences, theme: com.nuvio.tv.domain.model.AppTheme?): ThemeColorPalette {
    val cinematic = appearance.visualStyle.blursPage
    val palette = accent.copy(
        background = if (cinematic) Color(0xFF0B1119) else Color(0xFF03080D),
        backgroundElevated = if (cinematic) Color(0xFF1B2733) else Color(0xFF0A141E),
        backgroundCard = if (cinematic) Color(0xFF22303C) else Color(0xFF0C1822),
        surface = if (cinematic) Color(0xFF1A2834) else Color(0xFF08121B),
        surfaceVariant = if (cinematic) Color(0xFF304351) else Color(0xFF142430),
        panel = if (cinematic) Color(0xFF162532) else Color(0xFF07111A),
        overlay = Color(0xE6000000),
        field = if (cinematic) Color(0xFF263643) else Color(0xFF10212D),
        menu = if (cinematic) Color(0xFF1B2A38) else Color(0xFF091520),
        modal = if (cinematic) Color(0xFF1D2C3B) else Color(0xFF0B1925),
        playerOverlay = Color(0xE6000000),
        focusBackground = accent.secondary.copy(alpha = 0.12f)
    )
    if (appearance.visualStyle == VisualStyle.OBSIDIAN) return palette.copy(
        background = Color.Black, backgroundElevated = ObsidianBody,
        backgroundCard = Color(0xFF0E0E10), surface = ObsidianBody,
        surfaceVariant = Color(0xFF1A1A1D), panel = ObsidianBody,
        field = Color(0xFF141416), menu = ObsidianBody, modal = ObsidianBody
    )
    if (appearance.visualStyle == VisualStyle.PURE_BLACK) return palette.copy(
        background = Color.Black, backgroundElevated = Color.Black,
        backgroundCard = Color(0xFF0E0E0E), surface = Color.Black,
        surfaceVariant = Color(0xFF1A1A1A), panel = Color.Black,
        field = Color(0xFF141414), menu = Color.Black, modal = Color.Black
    )
    // Clear Glass keeps its backing neutrals achromatic; no blue/grey focus fill.
    val clearGlass = theme != null && com.nuvio.tv.ui.v2.components.isClearGlassTheme(theme, appearance.visualStyle, appearance.glassPreset)
    return if (clearGlass) palette.copy(
        background = Color(0xFF090909), backgroundElevated = Color(0xFF141414),
        backgroundCard = Color(0xFF191919), surface = Color(0xFF141414),
        surfaceVariant = Color(0xFF242424), panel = Color(0xFF141414),
        field = Color(0xFF202020), menu = Color(0xFF181818), modal = Color(0xFF1B1B1B),
        focusBackground = Color.Black.copy(alpha = .04f)
    ) else palette
}

/** Obsidian's glass body: black with the faintest warmth, so the cut edge and the stone read against it. */
val ObsidianBody = Color(0xFF050506)
