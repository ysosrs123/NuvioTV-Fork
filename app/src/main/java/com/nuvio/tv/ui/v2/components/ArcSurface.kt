package com.nuvio.tv.ui.v2.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nuvio.tv.domain.model.OriginalLook
import com.nuvio.tv.domain.model.V2AppearancePreferences
import com.nuvio.tv.domain.model.VisualStyle
import com.nuvio.tv.ui.light.drawsOwnFocus
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.v2.appearance.LocalResolvedAppearance
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import com.nuvio.tv.ui.v2.appearance.LiquidTint
import com.nuvio.tv.ui.v2.appearance.liquidGlassTint
import com.nuvio.tv.ui.v2.appearance.ObsidianBody
import com.nuvio.tv.ui.v2.appearance.PureBlackLook
import com.nuvio.tv.ui.v2.appearance.pureBlackPill

/** The look a surface is drawn in, for both interfaces. STANDARD is Nuvio Original's own colours. */
enum class ArcLook {
    STANDARD, FROSTED_GLASS, LIQUID_GLASS, PURE_BLACK, OBSIDIAN;

    val isGlass: Boolean get() = this == FROSTED_GLASS || this == LIQUID_GLASS

    companion object {
        fun of(style: VisualStyle): ArcLook = when (style) {
            VisualStyle.CINEMATIC_GLASS -> FROSTED_GLASS
            VisualStyle.LIQUID_GLASS -> LIQUID_GLASS
            VisualStyle.PURE_BLACK -> PURE_BLACK
            VisualStyle.OBSIDIAN -> OBSIDIAN
        }

        fun of(look: OriginalLook): ArcLook = when (look) {
            OriginalLook.STANDARD -> STANDARD
            OriginalLook.LIQUID_GLASS -> LIQUID_GLASS
            OriginalLook.PURE_BLACK -> PURE_BLACK
            OriginalLook.OBSIDIAN -> OBSIDIAN
        }
    }
}

enum class SurfaceKind {
    /** Pop-ups and menus. Opened over the player they take the player's smoked, still body. */
    POPUP,
    /** Panels and cards on a page outside the player: sign-in panes, membership card, detail panes. */
    PANEL,
    /** Player side panels and player pop-ups. */
    PLAYER_PANEL,
    /** Player controls, pills, notices, HUD, stats and prompt cards, and banners and notices on pages. */
    PLAIN
}

/**
 * What one look gives one kind of surface. [fill] and [line] are for surfaces that draw a plain colour; [material]
 * surfaces go through Arc's shared glass (every Arc look) or Obsidian's pane (Nuvio Original's Obsidian).
 */
@Immutable
data class ArcSurfaceSpec(
    val look: ArcLook,
    val kind: SurfaceKind,
    val arc: Boolean,
    val inPlayer: Boolean,
    /** Liquid Glass's Glass colour; null is Clear. */
    val tint: Color? = null
) {
    private val smoked: Boolean get() = kind == SurfaceKind.PLAYER_PANEL || (kind == SurfaceKind.POPUP && inPlayer)

    val material: Boolean get() = kind != SurfaceKind.PLAIN &&
        (arc || look == ArcLook.OBSIDIAN || (look == ArcLook.LIQUID_GLASS && kind == SurfaceKind.POPUP && !inPlayer))

    /** [fallback] is the surface's own colour; its alpha is the strength a plain surface keeps in every look. */
    fun fill(fallback: Color): Color = when (look) {
        ArcLook.STANDARD, ArcLook.FROSTED_GLASS -> fallback
        ArcLook.PURE_BLACK -> Color.Black.copy(alpha = when {
            kind == SurfaceKind.PLAIN -> fallback.alpha
            smoked -> PureBlackLook.PLAYER_ALPHA
            else -> 1f
        })
        ArcLook.OBSIDIAN -> ObsidianBody.copy(alpha = when {
            kind == SurfaceKind.PLAIN -> fallback.alpha
            smoked -> ObsidianGlass.SMOKED_ALPHA
            else -> 1f
        })
        ArcLook.LIQUID_GLASS -> LiquidTint.playerSmoke(tint, when {
            kind == SurfaceKind.PLAIN -> fallback.alpha
            else -> LiquidTint.playerAlpha(tint)
        })
    }

    /** The 1 dp line around a plain surface; null where the look draws none (or its pane draws its own edge). */
    val line: Color? get() = when (look) {
        ArcLook.PURE_BLACK -> PureBlackLook.Line
        ArcLook.OBSIDIAN -> if (kind == SurfaceKind.PLAIN) ObsidianGlass.PLAIN_LINE else null
        // A dark pop-up over a dark page or another panel has no other edge.
        ArcLook.STANDARD -> if (kind == SurfaceKind.POPUP) StandardPopupLine else null
        else -> null
    }

    /** Scrims behind player panels: [solid] is the dim the surface used outside the glass looks. */
    fun scrim(solid: Float): Color = when (look) {
        ArcLook.FROSTED_GLASS -> Color.Black.copy(alpha = SCRIM_FROSTED)
        ArcLook.LIQUID_GLASS -> Color.Black.copy(alpha = solid * SCRIM_LIQUID_GLASS)
        ArcLook.PURE_BLACK -> Color.Black.copy(alpha = (solid * SCRIM_BLACK).coerceAtMost(1f))
        ArcLook.OBSIDIAN -> ObsidianBody.copy(alpha = solid * SCRIM_OBSIDIAN)
        ArcLook.STANDARD -> Color.Black.copy(alpha = solid)
    }

    companion object {
        const val SCRIM_FROSTED = .08f
        const val SCRIM_LIQUID_GLASS = .50f
        const val SCRIM_BLACK = 1.25f
        const val SCRIM_OBSIDIAN = .90f
    }
}

/** The edge of a pop-up in Nuvio Original's Standard Look. */
internal val StandardPopupLine = Color.White.copy(alpha = .18f)

/** The look in force: Arc's style, or Nuvio Original's Look. */
@Composable
fun arcLook(): ArcLook {
    val arc = LocalV2Appearance.current
    // Liquid Glass: in the player nuvioGlass draws its panels and pop-ups as smoked glass in the Glass colour with the
    // light line and its controls, pills and HUD as the same smoke, never with the lens; plain surfaces take that smoke
    // as their fill in ArcSurfaceSpec.fill.
    if (arc != null) return ArcLook.of(arc.visualStyle)
    val stored = LocalResolvedAppearance.current?.appearance
    return ArcLook.of(OriginalLook.of(NuvioTheme.colors.isPureBlack, stored?.originalObsidian == true, stored?.originalLiquidGlass == true))
}

/** Nuvio Original's Liquid Glass pop-ups have no blurred page under them, so their smoked body stays strong for the text. */
internal const val ORIGINAL_LIQUID_ALPHA = .88f

/** As solid as Arc's pop-ups without blur. */
internal const val OVER_TRAILER_ALPHA = .96f

/**
 * Nuvio Original's pop-up body while a trailer plays on the page behind it: that page is not softened then, so the body
 * has to keep it from showing through the text.
 */
internal fun overTrailerAlpha(alpha: Float, popup: Boolean, inPlayer: Boolean, trailers: Int): Float =
    if (popup && !inPlayer && trailers > 0) alpha.coerceAtLeast(OVER_TRAILER_ALPHA) else alpha

/** Only a pop-up depends on being over the player, so only a pop-up reads it. */
@Composable
fun arcSurface(kind: SurfaceKind): ArcSurfaceSpec {
    val look = arcLook()
    return ArcSurfaceSpec(
        look = look,
        kind = kind,
        arc = LocalV2Appearance.current != null,
        inPlayer = kind == SurfaceKind.POPUP && ObsidianGlass.inPlayer(),
        tint = if (look == ArcLook.LIQUID_GLASS) arcGlassTint() else null
    )
}

/** The Glass colour of Liquid Glass, Arc's or Nuvio Original's: both keep the same stored choice. */
@Composable
fun arcGlassTint(): Color? = liquidGlassTint(glassAppearance())

@Composable
private fun glassAppearance(): V2AppearancePreferences? =
    LocalV2Appearance.current ?: LocalResolvedAppearance.current?.appearance

/** A plain colour in the look, for surfaces that take a colour rather than a modifier. */
@Composable
fun arcSurfaceColor(fallback: Color, kind: SurfaceKind = SurfaceKind.PLAIN): Color = arcSurface(kind).fill(fallback)

/** The scrim behind a player panel in the look. */
@Composable
fun arcScrim(solid: Float): Color = arcSurface(SurfaceKind.PLAYER_PANEL).scrim(solid)

/**
 * One surface in the look. [fallback] is the surface's own colour, kept in Nuvio Original's Standard Look and, for
 * plain surfaces, in the glass looks. Each look is a fill, a ready-made edge or a value: nothing here moves in the player.
 */
@Composable
fun Modifier.arcSurface(kind: SurfaceKind, shape: Shape, fallback: Color): Modifier {
    val spec = arcSurface(kind)
    val trailers = if (kind == SurfaceKind.POPUP && !spec.arc) LocalPopupGlassBackdrop.current?.liveTrailers ?: 0 else 0
    if (spec.material) {
        if (spec.arc) return when (kind) {
            SurfaceKind.POPUP -> nuvioGlass(GlassRole.MODAL, shape = shape)
            SurfaceKind.PANEL -> nuvioGlass(GlassRole.PANEL, shape = shape, stoneCard = true)
            else -> nuvioGlass(GlassRole.PANEL, shape = shape, playerPanel = true)
        }
        if (spec.look == ArcLook.LIQUID_GLASS) return liquidPane(shape, spec.tint,
            overTrailerAlpha(ORIGINAL_LIQUID_ALPHA, popup = true, inPlayer = spec.inPlayer, trailers = trailers), liquidLensOn())
        val still = when (kind) {
            SurfaceKind.POPUP -> !ObsidianGlass.originalPaneMoves(spec.inPlayer, LocalResolvedAppearance.current?.playbackActive == true)
            else -> true
        }
        val smoked = kind == SurfaceKind.PLAYER_PANEL || (kind == SurfaceKind.POPUP && still)
        return with(ObsidianGlass) { obsidianPane(shape, smoked = smoked, still = still) }
    }
    // Nuvio Original's Liquid Glass player panels frost over a paused film too.
    if (kind == SurfaceKind.PLAYER_PANEL && !spec.arc && PauseFrost.frosts(spec.look, arc = false)) {
        val frost = PauseFrost.current.value
        if (frost != null) {
            val body = spec.fill(fallback)
            val over = PauseFrost.bodyOver(spec.look, arc = false, smoke = body.alpha)
            return backdropStill(frost.still, shape, shown = frost.amount).drawWithCache {
                val outline = shape.createOutline(size, layoutDirection, this)
                onDrawBehind { drawOutline(outline, body, alpha = PauseFrost.bodyScale(body.alpha, over, frost.amount.value)) }
            }
        }
    }
    val line = spec.line
    val fill = spec.fill(fallback)
    val filled = background(fill.copy(alpha = overTrailerAlpha(fill.alpha, kind == SurfaceKind.POPUP, spec.inPlayer, trailers)), shape)
    return if (line != null) filled.border(1.dp, line, shape) else filled
}

/**
 * A tile or value box inside a panel. Pure Black leaves it black and parts it with the fine line; the other looks keep
 * [fallback], which is drawn over the look's own panel body.
 */
@Composable
fun Modifier.arcInset(shape: Shape, fallback: Color): Modifier =
    if (arcLook() == ArcLook.PURE_BLACK) border(1.dp, PureBlackLook.Line, shape) else background(fallback, shape)

/**
 * The fill of the focused control inside a panel: Pure Black's pale pill, Liquid Glass's tint, Obsidian's silver wash
 * laid on its stone (opaque, as its focused controls look), [fallback] in the other looks.
 */
@Composable
fun arcControlFocusFill(fallback: Color): Color = when (arcLook()) {
    ArcLook.PURE_BLACK -> pureBlackPill()
    ArcLook.LIQUID_GLASS -> liquidFocusTint()?.let { LiquidTint.focusFill(it) } ?: fallback
    ArcLook.OBSIDIAN -> NuvioTheme.colors.Secondary.copy(alpha = OBSIDIAN_CONTROL_FOCUS).compositeOver(ObsidianBody)
    else -> fallback
}

/** Liquid Glass's tint when its focused rows take it: the tints with a colour of their own and From the artwork. */
@Composable
private fun liquidFocusTint(): Color? {
    val mode = glassAppearance()?.glassTintMode ?: return null
    if (!mode.ownColour && mode != com.nuvio.tv.domain.model.GlassTintMode.FROM_ARTWORK) return null
    return arcGlassTint()
}

/** Text on [arcControlFocusFill]: on Obsidian's wash the light row text, which dark text would lose; an accent mark keeps a light accent. */
@Composable
fun arcControlFocusContent(fallback: Color): Color = when (arcLook()) {
    ArcLook.PURE_BLACK -> PureBlackLook.PillText
    ArcLook.LIQUID_GLASS -> if (liquidFocusTint() != null) Color.White else fallback
    ArcLook.OBSIDIAN -> if (fallback == NuvioTheme.colors.Secondary && fallback.luminance() >= OBSIDIAN_ACCENT_READS) fallback
        else NuvioTheme.colors.TextPrimary
    else -> fallback
}

/**
 * A full-screen page drawn over everything (synopsis, comments, shuffle preview): Pure Black and Obsidian give it
 * their own body, the other looks keep [fallback].
 */
@Composable
fun Modifier.arcPage(fallback: Brush): Modifier {
    val look = arcLook()
    return if (look == ArcLook.PURE_BLACK || look == ArcLook.OBSIDIAN) background(ArcSurfaceSpec(look, SurfaceKind.PANEL, false, false).fill(Color.Black))
    else background(fallback)
}

/** A page's own base colour: Pure Black's black and Obsidian's stone, [fallback] in the other looks. */
@Composable
fun arcPageColor(fallback: Color): Color = when (arcLook()) {
    ArcLook.PURE_BLACK -> Color.Black
    ArcLook.OBSIDIAN -> ObsidianBody
    else -> fallback
}

/**
 * The body of a button, pill or option row in the look. Frosted Glass: the glass control. Pure Black: black parted by
 * the fine line, the focused one the pale pill (its text: [arcControlFocusContent]). Obsidian: the stone with its
 * polished bevel, the focused one lit in the accent. Nuvio Original's Standard Look and Liquid Dark keep [fallback].
 */
@Composable
fun Modifier.arcControl(focused: Boolean, shape: Shape, fallback: Color, neutralBackdrop: Boolean = false): Modifier =
    when (arcLook()) {
        ArcLook.FROSTED_GLASS, ArcLook.LIQUID_GLASS -> nuvioGlass(GlassRole.CONTROL, focused, shape, neutralBackdrop = neutralBackdrop)
        ArcLook.PURE_BLACK -> if (focused) background(pureBlackPill(), shape)
            else background(Color.Black, shape).border(1.dp, PureBlackLook.Line, shape)
        ArcLook.OBSIDIAN -> obsidianControl(focused, shape)
        else -> background(fallback, shape)
    }

/**
 * [arcControl] with the look's focus for a control that draws its own: Arc's focus ring in Arc (Pure Black's pill alone); in Nuvio Original the
 * pale pill in Pure Black, the prism ring in Obsidian, and [fallback] with the focus ring border (or [restBorder]) in
 * its Standard Look.
 */
@Composable
fun Modifier.arcControlSurface(focused: Boolean, shape: Shape, fallback: Color, restBorder: BorderStroke? = null): Modifier {
    if (LocalV2Appearance.current != null) {
        return if (arcLook() == ArcLook.PURE_BLACK) arcControl(focused, shape, fallback)
            else nuvioV2Focus(focused, shape, stationary = true).arcControl(focused, shape, fallback)
    }
    return when (arcLook()) {
        ArcLook.PURE_BLACK -> arcControl(focused, shape, fallback)
        ArcLook.OBSIDIAN -> with(ObsidianGlass) {
            this@arcControlSurface.arcControl(focused, shape, fallback).originalCutRing(shape, { focused }, true)
        }
        else -> {
            val filled = drawsOwnFocus(focused).background(fallback, shape)
            val border = if (focused) NuvioTheme.focusRing.border(2.dp) else restBorder
            if (border != null) filled.border(border, shape) else filled
        }
    }
}

/** True where a control with colours of its own hands its body to the look: every look but Nuvio Original's Standard. */
@Composable
fun arcDrawsControl(): Boolean = arcLook() != ArcLook.STANDARD

/** A control's own container colour, cleared where the look draws the body. */
@Composable
fun arcControlOwn(own: Color): Color = if (arcDrawsControl()) Color.Transparent else own

/**
 * The look's body for a control resting on [rest]: the focused one takes the look's focus fill, and a disabled one
 * keeps its resting body with the focus ring around it.
 */
@Composable
fun Modifier.arcControlDrawn(focused: Boolean, shape: Shape, rest: Color, enabled: Boolean = true): Modifier {
    val lit = focused && enabled
    val fill = if (lit) arcControlFocusFill(NuvioTheme.colors.FocusBackground) else rest
    val waiting = focused && !enabled
    val body = arcControlSurface(lit, shape, fill).drawsOwnFocus(waiting)
    return if (waiting) body.border(NuvioTheme.focusRing.border(2.dp), shape) else body
}

/**
 * [arcControlDrawn] for a control that has colours of its own: Nuvio Original's Standard Look keeps them, drawn by
 * [own], and every other look gives it its body.
 */
@Composable
fun Modifier.arcControlOrOwn(
    focused: Boolean,
    shape: Shape,
    rest: Color,
    enabled: Boolean = true,
    own: Modifier.() -> Modifier
): Modifier = if (arcDrawsControl()) arcControlDrawn(focused, shape, rest, enabled) else own()

/**
 * True where the chosen one of a set of Nuvio Original controls (a view, a filter) can't keep its accent fill: Pure
 * Black, whose focused control is already a pale pill in the accent. There [arcChosenControl] draws it.
 */
@Composable
fun arcChosenByEdge(): Boolean = LocalV2Appearance.current == null && arcLook() == ArcLook.PURE_BLACK

/**
 * Pure Black's chosen control: the pale pill while focused, otherwise black with the pill's colour as its edge, as the
 * menu marks the current page, so focus and choice never look the same. Its text: [arcOriginalFocusContent].
 */
@Composable
fun Modifier.arcChosenControl(focused: Boolean, shape: Shape): Modifier =
    if (focused) background(pureBlackPill(), shape)
    else background(Color.Black, shape).border(CHOSEN_EDGE, pureBlackPill(), shape)

private val CHOSEN_EDGE = 1.5.dp

private const val OBSIDIAN_CONTROL_FOCUS = .24f

/** A menu row's focus fill once the artwork's colour replaces the theme's. Fills without the accent stay. */
internal fun menuArtworkFill(themeFill: Color, themeAccent: Color, artwork: Color?, obsidian: Boolean): Color = when {
    artwork == null -> themeFill
    themeFill == themeAccent.copy(alpha = .20f) -> artwork.copy(alpha = .20f)
    obsidian -> artwork.copy(alpha = OBSIDIAN_CONTROL_FOCUS).compositeOver(ObsidianBody)
    else -> themeFill
}

/** A dark accent on Obsidian's wash falls under 3:1; below this it gives way to the light row text. */
private const val OBSIDIAN_ACCENT_READS = .3f

@Composable
private fun Modifier.obsidianControl(focused: Boolean, shape: Shape): Modifier {
    val context = LocalContext.current
    val tile = if (ObsidianGlass.cardStoneOn(com.nuvio.tv.ui.v2.quality.LocalVisualQuality.current.tier)) {
        ObsidianGlass.stoneTile(context)
    } else null
    val stoneBody = if (tile != null) ObsidianGlass.stoneOnBody() else null
    val stone = remember(tile, stoneBody) { (stoneBody ?: tile)?.let { ObsidianGlass.Stone(it, onSelf = true) } }
    val focusFill = if (focused) NuvioTheme.colors.Secondary.copy(alpha = OBSIDIAN_CONTROL_FOCUS) else Color.Transparent
    return drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val edge = with(ObsidianGlass) { cutEdge(shape) }
        stone?.setOutline(outline)
        onDrawBehind {
            if (stoneBody == null) drawOutline(outline, ObsidianBody)
            if (stone != null) with(stone) { drawStone() }
            if (focusFill.alpha > 0f) drawOutline(outline, focusFill)
            with(ObsidianGlass) { drawCutEdge(edge) }
        }
    }
}

/**
 * The ring a focused Nuvio Original control draws for itself: [fallback] in its Standard and Liquid Glass Looks, none
 * where the look draws its own focus (Pure Black's pill, Obsidian's cut ring).
 */
@Composable
fun arcOwnRing(fallback: Color): Color =
    if (arcLook() == ArcLook.PURE_BLACK || ObsidianGlass.originalCutRing()) Color.Transparent else fallback

/** [arcSurfaceColor] in Nuvio Original only: Arc's own pages keep [fallback] where they already have their look. */
@Composable
fun arcOriginalSurfaceColor(fallback: Color): Color = if (LocalV2Appearance.current == null) arcSurfaceColor(fallback) else fallback

/** The ring of a focused Nuvio Original card that keeps its own body: [fallback], none where Obsidian's cut ring is drawn. */
@Composable
fun arcRingUnlessCut(fallback: Color): Color = if (ObsidianGlass.originalCutRing()) Color.Transparent else fallback

/** Text on a focused Nuvio Original control filled by [arcControlFocusFill]; Arc's controls keep [fallback]. */
@Composable
fun arcOriginalFocusContent(focused: Boolean, fallback: Color): Color =
    if (focused && LocalV2Appearance.current == null) arcControlFocusContent(fallback) else fallback

/**
 * [arcControlFocusFill] for a control drawn straight over the film: Liquid Glass's tint is laid on the control floor,
 * so its white text still reads over a bright scene.
 */
@Composable
fun arcFilmControlFocusFill(fallback: Color): Color {
    val fill = arcControlFocusFill(fallback)
    return if (arcLook() == ArcLook.LIQUID_GLASS && liquidFocusTint() != null) fill.compositeOver(arcControlFloor()) else fill
}

/** True where the focused control is Pure Black's pale pill: its text and marks take [PureBlackLook.PillText] and no ring is drawn. */
@Composable
fun arcShowsPill(focused: Boolean): Boolean = focused && arcLook() == ArcLook.PURE_BLACK

/** The resting fill of a control inside a panel: black in Pure Black, parted by [arcControlLine]; [fallback] in the other looks. */
@Composable
fun arcControlRestFill(fallback: Color): Color = if (arcLook() == ArcLook.PURE_BLACK) Color.Black else fallback

/** Pure Black's fine line around a resting control; [fallback] in the other looks. */
@Composable
fun arcControlLine(fallback: Color): Color = if (arcLook() == ArcLook.PURE_BLACK) PureBlackLook.Line else fallback

private const val CONTROL_FLOOR = .55f

/** The least body under a player button's white text, where the look's playback glass alone is too thin over a bright film. */
@Composable
fun arcControlFloor(): Color = arcSurface(SurfaceKind.PLAIN).fill(Color.Black.copy(alpha = CONTROL_FLOOR))

/** A prompt's main button (Play, Next episode): the accent, Pure Black's pale pill. Obsidian keeps the solid accent. */
@Composable
fun arcPrimaryFill(): Color =
    if (arcLook() == ArcLook.OBSIDIAN) NuvioTheme.colors.Secondary else arcControlFocusFill(NuvioTheme.colors.Secondary)

/** Text on [arcPrimaryFill]. */
@Composable
fun arcPrimaryContent(): Color =
    if (arcLook() == ArcLook.OBSIDIAN) NuvioTheme.colors.OnSecondary else arcControlFocusContent(NuvioTheme.colors.OnSecondary)
