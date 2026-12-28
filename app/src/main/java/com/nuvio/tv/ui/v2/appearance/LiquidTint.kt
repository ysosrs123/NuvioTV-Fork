package com.nuvio.tv.ui.v2.appearance

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.Color
import com.nuvio.tv.domain.model.AccentMode
import com.nuvio.tv.domain.model.GlassTintMode
import com.nuvio.tv.domain.model.V2AppearancePreferences
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.v2.components.ClearGlass
import kotlin.math.max

/**
 * Liquid Glass colour, the quiet way: a tint is a cast in dark glass, not a coloured layer. The picture behind keeps
 * half its own colour and the tint only filters it, a touch more at the rim. Light (the light line, glints, the focus
 * ring) stays white. Everything here is worked out once per tint, never per frame.
 */
object LiquidTint {
    /** How much of the picture's own colour the glass keeps. */
    const val CAST_KEEP = .50f
    /** How far the colour is pulled towards the tint's hue. */
    const val HUE_MIX = .44f
    const val CAST_DARKEN = .86f
    /** The extra hue at the rim, where the glass is thickest. */
    const val RIM_EXTRA = .14f
    /** Tints darker than this are smoked glass: the picture dims and greys instead of taking a colour. */
    const val BLACK_LUMA = .08f
    const val BLACK_KEEP = .30f
    const val BLACK_GREY = .55f
    const val BLACK_RIM = .35f

    /** The focused row: 16 % tint over 11 % white. */
    const val FOCUS_TINT = .16f
    const val FOCUS_WHITE = .11f
    /** With Black the focused row is a silver pane. */
    const val BLACK_FOCUS_WHITE = .17f
    val FocusRing = Color.White.copy(alpha = .62f)
    val BlackFocusLine = Color.White.copy(alpha = .55f)

    /** Clear has no colour of its own; in the player its smoke is a neutral grey. */
    val NeutralSmoke = Color(0xFF73787E)
    /** Player panels, pills, HUD and stats: smoked glass in the tint, the film faintly through it. */
    const val PLAYER_SMOKE = .34f
    const val PLAYER_ALPHA = .85f
    /** Panels and menus off the player: the tint goes into the body fill, milder in Frosted Glass. */
    const val PANEL_TINT_LIQUID = .22f
    const val PANEL_TINT_FROSTED = .16f
    const val PANEL_TINT_SHADE = .55f

    fun luma(r: Float, g: Float, b: Float): Float = .2126f * r + .7152f * g + .0722f * b

    fun isBlack(tint: Color): Boolean = luma(tint.red, tint.green, tint.blue) < BLACK_LUMA

    /** The tint's hue at full strength: its brightest channel lifted to 1. */
    fun hue(tint: Color): FloatArray {
        val top = max(max(tint.red, tint.green), max(tint.blue, .01f))
        return floatArrayOf(tint.red / top, tint.green / top, tint.blue / top)
    }

    /**
     * One pixel of the picture seen through the tinted lens, [rim] 0 in the middle to 1 at the rim. The Arc Lens shader
     * does the same sum on the box; this is its reference.
     */
    fun cast(rgb: FloatArray, tint: Color, rim: Float): FloatArray {
        val l = luma(rgb[0], rgb[1], rgb[2])
        if (isBlack(tint)) {
            val k = 1f - BLACK_RIM * rim
            return FloatArray(3) { i -> mix(rgb[i] * BLACK_KEEP, l * BLACK_KEEP, BLACK_GREY) * k }
        }
        val h = hue(tint)
        val base = FloatArray(3) { i -> mix(l, rgb[i], CAST_KEEP) * mix(1f, h[i], HUE_MIX) * CAST_DARKEN }
        return FloatArray(3) { i -> mix(base[i], base[i] * h[i], RIM_EXTRA * rim) }
    }

    /** The focused row's fill: a slightly lighter pane of the same glass. */
    fun focusFill(tint: Color): Color {
        if (isBlack(tint)) return Color.White.copy(alpha = BLACK_FOCUS_WHITE)
        val white = (1f - FOCUS_TINT) * FOCUS_WHITE
        val alpha = FOCUS_TINT + white
        fun channel(c: Float) = (FOCUS_TINT * c + white) / alpha
        return Color(channel(tint.red), channel(tint.green), channel(tint.blue), alpha)
    }

    /** The fine line inside the focused row: only Black's silver pane has one; the tints keep just the white ring. */
    fun focusLine(tint: Color): Color? = if (isBlack(tint)) BlackFocusLine else null

    /** How dark a player panel is: Clear lets a little more of the film through than a tint. */
    internal fun playerAlpha(tint: Color?): Float = if (tint == null && ClearGlass.on) ClearGlass.PLAYER_ALPHA else PLAYER_ALPHA

    /** The body of player panels and pills. */
    fun playerSmoke(tint: Color?, alpha: Float = PLAYER_ALPHA): Color {
        if (tint == null && ClearGlass.on) return ClearGlass.Shade.copy(alpha = alpha)
        val c = tint ?: NeutralSmoke
        return Color(c.red * PLAYER_SMOKE, c.green * PLAYER_SMOKE, c.blue * PLAYER_SMOKE, alpha)
    }

    /** The tint laid over a panel's body: deeper than the tint itself, so it reads as glass and keeps white text clear. */
    fun panelTint(tint: Color, frosted: Boolean): Color = Color(
        tint.red * PANEL_TINT_SHADE, tint.green * PANEL_TINT_SHADE, tint.blue * PANEL_TINT_SHADE,
        if (frosted) PANEL_TINT_FROSTED else PANEL_TINT_LIQUID
    )

    /** The colour of a tint with one of its own (a named tint or Custom); null for those that follow something else. */
    fun ownColour(mode: GlassTintMode, custom: Int): Color? = when {
        mode.rgb != null -> Color(OPAQUE or mode.rgb)
        mode == GlassTintMode.CUSTOM -> Color(OPAQUE or (custom and 0xFFFFFF))
        else -> null
    }

    /** The Glass colour in force: null is Clear. */
    fun resolve(mode: GlassTintMode, custom: Int, accent: Color, artwork: Color?): Color? = when (mode) {
        GlassTintMode.NEUTRAL -> null
        GlassTintMode.ACCENT -> accent
        GlassTintMode.FROM_ARTWORK -> artwork ?: accent
        else -> ownColour(mode, custom)
    }

    /**
     * The accent taken from the glass ("Match the accent to the glass"): the tint's hue lifted until it reads as an
     * accent on a dark screen. Black's accent is silver.
     */
    fun accentFor(tint: Color): Color {
        if (isBlack(tint)) return Silver
        val top = max(max(tint.red, tint.green), tint.blue)
        val k = if (top >= ACCENT_TOP) 1f else ACCENT_TOP / max(top, .01f)
        return Color((tint.red * k).coerceAtMost(1f), (tint.green * k).coerceAtMost(1f), (tint.blue * k).coerceAtMost(1f))
    }

    const val ACCENT_TOP = .78f
    val Silver = Color(0xFFC9CED6)
    private const val OPAQUE = 0xFF shl 24

    private fun mix(a: Float, b: Float, t: Float): Float = a + (b - a) * t
}

/**
 * On pages without a title, a glass colour that comes from the artwork (From the artwork, or Accent colour while the
 * colour theme follows the artwork) leaves the glass clear.
 */
internal fun glassModeShown(mode: GlassTintMode, accentFromArtwork: Boolean, titleShown: Boolean): GlassTintMode {
    val fromArtwork = mode == GlassTintMode.FROM_ARTWORK || (mode == GlassTintMode.ACCENT && accentFromArtwork)
    return if (!titleShown && fromArtwork) GlassTintMode.NEUTRAL else mode
}

@Composable
internal fun glassModeInForce(mode: GlassTintMode?): GlassTintMode? {
    if (mode != GlassTintMode.ACCENT && mode != GlassTintMode.FROM_ARTWORK) return mode
    val accentFromArtwork = LocalV2Appearance.current?.accentMode == AccentMode.ADAPTIVE_ARTWORK
    if (mode == GlassTintMode.ACCENT && !accentFromArtwork) return mode
    return glassModeShown(mode, accentFromArtwork, LocalArtworkAccent.current?.titleShown != false)
}

/**
 * The Glass colour of the look in force, for the glass on screen now: worked out once when the surface opens (again
 * only if the choice or the accent changes), so From the artwork does not follow a changing title colour.
 */
@Composable
fun liquidGlassTint(appearance: V2AppearancePreferences?): Color? {
    val mode = glassModeInForce(appearance?.glassTintMode)
    val custom = appearance?.glassTintCustom ?: 0
    val accent = NuvioTheme.colors.Secondary
    val artworkState = LocalArtworkAccent.current
    return remember(mode, custom, accent, artworkState) {
        if (mode == null) return@remember null
        val artwork = if (mode == GlassTintMode.FROM_ARTWORK) Snapshot.withoutReadObservation { artworkState?.color?.value } else null
        LiquidTint.resolve(mode, custom, accent, artwork)
    }
}
