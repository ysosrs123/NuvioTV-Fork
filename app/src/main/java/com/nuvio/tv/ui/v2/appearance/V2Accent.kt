package com.nuvio.tv.ui.v2.appearance

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import com.nuvio.tv.domain.model.AccentMode
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.ThemeColorPalette
import com.nuvio.tv.ui.theme.ThemeColors

/** Preserve supporter colorways; artwork mode intentionally follows the focused artwork. */
internal fun v2AccentStops(
    palette: ThemeColorPalette,
    adaptive: Boolean,
    artwork: Color?,
    focus: Boolean = false,
    override: Color? = null
): List<Color> {
    if (override != null && override != palette.secondary) return listOf(override)
    if (override == null && adaptive && artwork != null) return listOf(artwork)
    val gradient = if (focus) palette.focusRingGradient else palette.accentGradient
    return if (gradient.size > 1) gradient else listOf(palette.secondary)
}

/**
 * The same stops, read when called. Call it from a draw block: the artwork colour fades on every focus move, and
 * reading it there redraws only the surfaces that show it instead of recomposing every surface on screen.
 */
@Composable
internal fun rememberV2AccentStops(focus: Boolean = false, override: Color? = null): () -> List<Color> {
    val adaptive = LocalV2Appearance.current?.accentMode == AccentMode.ADAPTIVE_ARTWORK
    val palette = NuvioTheme.palette
    val artwork = if (adaptive && override == null) LocalArtworkAccent.current else null
    return remember(palette, adaptive, artwork, focus, override) {
        { v2AccentStops(palette, adaptive, artwork?.shownColor(), focus, override) }
    }
}

/** A progress bar's colour: the title's while "Follow the artwork" is on and a title is up, else the theme's. */
internal fun progressFill(follow: Boolean, shown: Color?, secondary: Color): Color =
    if (follow && shown != null) shown else secondary

/** Call the result from a draw block, as with [rememberV2AccentStops]. */
@Composable
internal fun rememberProgressFill(): () -> Color {
    val follow = LocalV2Appearance.current?.accentMode == AccentMode.ADAPTIVE_ARTWORK
    val secondary = NuvioTheme.colors.Secondary
    val artwork = if (follow) LocalArtworkAccent.current else null
    return remember(follow, secondary, artwork) {
        { progressFill(follow, artwork?.shownColor(), secondary) }
    }
}

@Composable
internal fun v2AccentColors(focus: Boolean = false, override: Color? = null): List<Color> {
    val adaptive = LocalV2Appearance.current?.accentMode == AccentMode.ADAPTIVE_ARTWORK
    // Fixed-theme surfaces do not use this animated value. Reading it anyway made
    // every surface recompose on each artwork-colour frame, including cached rows.
    val artwork = if (adaptive && override == null) LocalArtworkAccent.current?.shownColor() else null
    return v2AccentStops(
        palette = NuvioTheme.palette,
        adaptive = adaptive,
        artwork = artwork,
        focus = focus,
        override = override
    )
}
