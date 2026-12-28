package com.nuvio.tv.ui.v2.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.nuvio.tv.ui.light.drawsOwnFocus
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import com.nuvio.tv.ui.v2.quality.LocalGlassTokens

/** Decorates an existing focus target without adding another focus node or measuring again. */
@Composable
/**
 * [hardwareShadow] false for see-through glass: a hardware shadow shows through it as a polygon.
 * [over] draws on top of the focus edge, inside the focus layer, unclipped.
 */
fun Modifier.nuvioV2Focus(focused: Boolean, shape: Shape, accentOverride: Color? = null, hardwareShadow: Boolean = true, stationary: Boolean = false,
    landing: (() -> Int)? = null,
    swellOnPress: Boolean = true,
    over: (androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit)? = null): Modifier {
    // Stationary focus snaps off: idle posters have no outgoing animation or decoration.
    // Do not create per-card animation jobs, draw caches and glint state for an invisible edge.
    // This also keeps idle cards out of the artwork/theme observation path.
    if (stationary && !focused) return this
    val appearance = LocalV2Appearance.current ?: return this
    val clearGlass = usesClearGlassTheme()
    val transform = FocusTransform.forStyle(appearance.focusStyle)
    val tokens = LocalGlassTokens.current
    val cinematic = appearance.focusStyle == com.nuvio.tv.domain.model.FocusStyle.GLOW
    // Clear glass keeps its glinting glass edge for Glow; Glint draws the look's ring everywhere.
    val glassEdge = clearGlass && appearance.focusStyle == com.nuvio.tv.domain.model.FocusStyle.GLOW
    val maximumFocus = com.nuvio.tv.ui.v2.quality.LocalVisualQuality.current.tier ==
        com.nuvio.tv.ui.v2.quality.VisualQualityTier.MAXIMUM
    val density = LocalDensity.current
    val accent = NuvioTheme.colors.Secondary
    val artwork = com.nuvio.tv.ui.v2.appearance.LocalArtworkAccent.current
    val adaptive = appearance.accentMode == com.nuvio.tv.domain.model.AccentMode.ADAPTIVE_ARTWORK
    val focusStops = com.nuvio.tv.ui.v2.appearance.rememberV2AccentStops(focus = true, override = accentOverride)
    val ring = focusRingFor(appearance.visualStyle, appearance.focusStyle, appearance.glintRing, accentOverride != null)
    val cutRing = ring == com.nuvio.tv.domain.model.GlintRing.PRISM
    val richRing = ObsidianPrismRing.rememberRichRing()
    val glint = if (ring != null) ObsidianPrismRing.rememberGlint(
        slide = ObsidianPrismRing.sweeps(richRing), totalMs = glintTravelMs(ring) + glintFadeMs(ring)
    ) else null
    val liquidSwell = ring == com.nuvio.tv.domain.model.GlintRing.LIQUID
    val progress = animateFloatAsState(
        targetValue = if (focused) 1f else 0f,
        animationSpec = if (stationary) androidx.compose.animation.core.snap()
            else tween(if (focused) V2Motion.FocusResponseMs else V2Motion.FocusSettleMs),
        label = "v2Focus"
    )
    val visible = remember(progress) { derivedStateOf { progress.value > 0f } }
    val glassDecoration = if (glassEdge) Modifier.glassFocusEdge(
        shape, focused, progress, artworkColor = artwork?.takeIf { it.titleShown }?.color.takeUnless {
            com.nuvio.tv.ui.v2.appearance.LocalResolvedAppearance.current?.playbackActive == true
        }
    ) else Modifier
    val liquid = appearance.visualStyle == com.nuvio.tv.domain.model.VisualStyle.LIQUID_GLASS
    val press = if (swellOnPress) rememberPressSwell(focused) else null
    // Stationary posters never transform or cast a shadow. Avoid a RenderNode per
    // cached card and, especially, subscribing every idle shadow to hero accent changes.
    // A sweeping glint on a stationary item redraws only that item, not the row or page it sits in.
    val transformLayer = if (stationary) (if (glint?.slide == true) Modifier.graphicsLayer() else Modifier) else Modifier.graphicsLayer {
        // Read animated state in the layer, not in composition or measurement.
        val p = progress.value
        val swell = if (liquidSwell && glint != null && p >= 1f) GlintDrawing.swell(glint.elapsed.floatValue) else 0f
        scaleX = (if (stationary) 1f else 1f + (transform.scale - 1f) * p + swell) * PressSwell.scale(press?.value ?: 0f)
        scaleY = scaleX
        translationY = if (stationary) 0f else -transform.liftDp * density.density * p
        shadowElevation = if (hardwareShadow && !stationary && !clearGlass) tokens.shadowDp * density.density * p else 0f
        this.shape = shape
        clip = false
        ambientShadowColor = if (p > 0f && hardwareShadow && !clearGlass)
            (accentOverride ?: if (adaptive) artwork?.shownColor() ?: accent else accent).copy(alpha = tokens.focusBloomAlpha)
            else Color.Transparent
        spotShadowColor = Color.Black
    }
    // The focus layer carries the swell. A stationary item has none, so there the swell is drawn without one.
    val pressed = if (press == null) Modifier else Modifier.pressSwell(press, focused)
        .then(if (stationary) Modifier.drawPressSwell(press) else Modifier)
    val pressedLight = if (press != null && liquid) Modifier.pressLight(shape) else Modifier
    val decorated = drawsOwnFocus(focused).then(pressed).then(transformLayer).then(pressedLight).then(glassDecoration).drawWithCache {
        if (glassEdge || !visible.value) {
            return@drawWithCache onDrawWithContent { drawContent(); over?.invoke(this) }
        }
        if (cutRing && glint != null) {
            // The prism ring is made once per size (ObsidianPrismRing) and reads no accent colour.
            val prism = with(ObsidianPrismRing) { prismRing(shape, 1f, richRing) }
            return@drawWithCache onDrawWithContent {
                drawContent()
                val p = progress.value
                glint.observe(focused, landing?.invoke() ?: 0)
                if (p > 0f) with(prism) { draw(glint, p) }
                over?.invoke(this)
            }
        }
        val focusColors = focusStops()
        val outline = shape.createOutline(size, layoutDirection, this)
        val stroke = Stroke((if (clearGlass) 1.5.dp else 2.dp).toPx())
        val contrastStroke = Stroke(3.dp.toPx())
        // Closely spaced, low-alpha layers avoid visible concentric bands on TV panels.
        val bloomWidths = when {
            clearGlass -> emptyList()
            !cinematic -> listOf(3)
            maximumFocus -> listOf(20, 14, 10, 7, 5, 3)
            tokens.edgeLayers <= 1 -> listOf(10, 6, 3)
            tokens.edgeLayers == 2 -> listOf(12, 8, 5, 3)
            else -> listOf(20, 14, 10, 7, 5, 3)
        }
        val blooms = bloomWidths.map { width ->
            val falloff = (25f - width) / 22f
            val bloomAlpha = if (clearGlass) .16f else if (maximumFocus) .16f else tokens.focusBloomAlpha.coerceAtLeast(.10f)
            Stroke(width.dp.toPx()) to (if (!cinematic) .10f else (.015f + .16f * falloff * falloff) * (bloomAlpha / .10f))
        }
        val bloomBrush = if (clearGlass) androidx.compose.ui.graphics.Brush.linearGradient(listOf(
            Color(0xFFDBF3FF), Color.White, Color(0xFFC6D6EE)
        )) else com.nuvio.tv.ui.theme.createThemeBrush(focusColors)
        val edgeBrush = if (clearGlass) androidx.compose.ui.graphics.Brush.verticalGradient(
            listOf(Color.White.copy(alpha = .90f), Color.White.copy(alpha = .48f), Color.White.copy(alpha = .72f)))
        else com.nuvio.tv.ui.theme.createThemeBrush(focusColors.map {
            androidx.compose.ui.graphics.lerp(it, Color.White, .7f)
        })
        val sister = if (ring != null) GlintDrawing.build(ring, shape, size, layoutDirection, this, focusColors.first(), richRing) else null
        onDrawWithContent {
            drawContent()
            val p = progress.value
            if (sister != null && glint != null) {
                glint.observe(focused, landing?.invoke() ?: 0)
                if (p > 0f) with(sister) { draw(glint.elapsed.floatValue, glint.side, p) }
            } else if (p > 0f) {
                if (clearGlass) drawOutline(outline, Color.Black, alpha = p * .38f, style = contrastStroke)
                blooms.forEach { (width, alpha) -> drawOutline(outline, bloomBrush, alpha = p * alpha, style = width) }
                drawOutline(outline, edgeBrush, alpha = p, style = stroke)
            }
            over?.invoke(this)
        }
    }
    // While the ring sweeps, the item's content sits in a layer of its own, so each frame redraws the ring, not the card.
    return if (focused && glint?.slide == true) decorated.graphicsLayer() else decorated
}

/** True when the V2 focus is the clear glass edge, which each card draws on itself. */
@Composable
fun v2FocusDrawsOwnEdge(): Boolean {
    val appearance = LocalV2Appearance.current ?: return true
    return usesClearGlassTheme() && appearance.focusStyle != com.nuvio.tv.domain.model.FocusStyle.OUTLINE
}
