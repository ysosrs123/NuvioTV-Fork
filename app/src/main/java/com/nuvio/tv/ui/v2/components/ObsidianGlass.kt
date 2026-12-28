package com.nuvio.tv.ui.v2.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.onFocusedBoundsChanged
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.nuvio.tv.ui.light.drawsOwnFocus
import com.nuvio.tv.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Obsidian: black glass with one fine cut edge and faint stone bands. Outlines, brushes and the stone path are made
 * once per size, the stone picture is decoded off the main thread, and nothing animates, so a still screen draws nothing new.
 */
internal object ObsidianGlass {
    /**
     * Pop-ups and menus carry the cut edge, the stone and the focus light. PANEL is shared by many lists, which stay
     * plain; settings cards, side panels and drop-downs ask for the still stone and edge themselves (stoneCard).
     */
    fun carriesEdge(role: GlassRole, playback: Boolean, trailingEdgeOnly: Boolean): Boolean =
        !playback && !trailingEdgeOnly && (role == GlassRole.MODAL || role == GlassRole.NAVIGATION)

    /** Player side panels and pop-ups, playing or paused: the same stone let through a little, nothing moving. */
    fun smokedStone(role: GlassRole, inPlayer: Boolean, playerPanel: Boolean, trailingEdgeOnly: Boolean): Boolean =
        inPlayer && !trailingEdgeOnly && (playerPanel || role == GlassRole.MODAL)

    internal const val SMOKED_ALPHA = .86f

    /** Settings cards scroll, so their stone is the first thing the Performance level drops. */
    fun cardStoneOn(tier: com.nuvio.tv.ui.v2.quality.VisualQualityTier): Boolean =
        tier != com.nuvio.tv.ui.v2.quality.VisualQualityTier.PERFORMANCE

    internal val playerCount = com.nuvio.tv.ui.v2.AppWideValue(0)

    /** Called by the player screen: its pop-ups and panels stay smoked and still whether the film plays or is paused. */
    @Composable
    fun MarkPlayer() {
        androidx.compose.runtime.DisposableEffect(Unit) {
            playerCount.update { it + 1 }
            onDispose { playerCount.update { it - 1 } }
        }
    }

    /** True while the player screen is open, paused or not. */
    @Composable
    fun inPlayer(): Boolean = com.nuvio.tv.ui.v2.LocalAppWideLook.current.inPlayer

    /** Original Obsidian pop-ups: the light and glint only outside the player. */
    fun originalPaneMoves(inPlayer: Boolean, playing: Boolean): Boolean = !inPlayer && !playing

    internal data class EdgeLayer(val color: Color, val alpha: Float)

    /** The cut edge from outside in: a cool rim, the lit core and a warm inner face, brightest towards the upper left. */
    internal val EdgeLayers = listOf(
        EdgeLayer(Color(0xFF9CC4FF), .55f),
        EdgeLayer(Color.White, .85f),
        EdgeLayer(Color(0xFFFFC98A), .45f)
    )
    /** The focus ring's cut edge: the same three colours as the pane edge, wider and at full strength. */
    internal val FocusLayers = listOf(
        EdgeLayer(Color(0xFF6FA8FF), .95f),
        EdgeLayer(Color.White, 1f),
        EdgeLayer(Color(0xFFFFB060), .85f)
    )
    internal const val FAR_LIGHT = .30f
    internal const val STONE_ALPHA = 10
    private val KEYLINE = Color.Black.copy(alpha = .62f)

    internal fun lightBrush(layer: EdgeLayer, size: Size): Brush = Brush.linearGradient(
        listOf(layer.color.copy(alpha = layer.alpha), layer.color.copy(alpha = layer.alpha * FAR_LIGHT)),
        start = Offset.Zero, end = Offset(size.width, size.height)
    )

    /** Insets of the three strokes: each one pixel wide and stepped one pixel in, 2 dp in all at TV density. */
    internal fun edgeInsets(twoDpPx: Float): List<Float> {
        val px = (twoDpPx / EdgeLayers.size).coerceAtLeast(1f)
        return EdgeLayers.indices.map { px * it + px / 2f }
    }

    /** A rounded outline drawn in by [inset] on every side, its corners shrunk by the same amount so the strokes stay concentric. */
    internal fun inset(rect: RoundRect, inset: Float): RoundRect {
        fun CornerRadius.less() = CornerRadius((x - inset).coerceAtLeast(0f), (y - inset).coerceAtLeast(0f))
        return RoundRect(
            rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset,
            rect.topLeftCornerRadius.less(), rect.topRightCornerRadius.less(),
            rect.bottomRightCornerRadius.less(), rect.bottomLeftCornerRadius.less()
        )
    }

    class CutEdge internal constructor(internal val parts: List<Part>, internal val tile: EdgeTile? = null) {
        internal class Part(val shift: Float, val outline: Outline, val brush: Brush, val stroke: Stroke)
    }

    /**
     * The cut edge for one corner radius, made once: the four corners as they are and one pixel of each straight run,
     * which is stretched along the side. Whole pixels, no strokes, lit by the angle of the edge to the light.
     */
    class EdgeTile internal constructor(val image: androidx.compose.ui.graphics.ImageBitmap, val corner: Int, val band: Int)

    internal const val EDGE_PEAK = .90f
    internal const val EDGE_FLOOR = .07f
    private val edgeTiles = android.util.LruCache<Long, EdgeTile>(16)

    /** Edge width in pixels: 2 dp, never under 3 pixels so the three colours each keep one. */
    internal fun edgeWidthPx(twoDpPx: Float): Int = kotlin.math.max(3, kotlin.math.round(twoDpPx).toInt())

    /** How lit the edge is where its outward normal is ([nx], [ny]): light from the upper left, faint where it faces away. */
    internal fun edgeLight(nx: Float, ny: Float): Float {
        val facing = ((-nx - ny) * 0.70710677f).coerceAtLeast(0f)
        return EDGE_FLOOR + (EDGE_PEAK - EDGE_FLOOR) * facing
    }

    /**
     * ARGB pixels (not premultiplied) of a (2c+1) square holding a rounded rectangle of [radius] that fills it, with the
     * edge band [width] pixels wide inside its outline: blue hair outside, white core, amber hair inside, warmer and
     * dimmer on the far side. Everything off the band is transparent.
     */
    internal fun edgePixels(radius: Float, width: Int, kind: EdgeKind = EdgeKind.CUT, dp: Float = 2f): Pair<IntArray, Int> {
        val c = kotlin.math.ceil(kotlin.math.max(radius, width.toFloat())).toInt() + 1
        val t = 2 * c + 1
        val half = t / 2f
        val r = radius.coerceAtMost(half)
        val out = IntArray(t * t)
        for (y in 0 until t) for (x in 0 until t) {
            val px = x + .5f - half
            val py = y + .5f - half
            val qx = kotlin.math.abs(px) - (half - r)
            val qy = kotlin.math.abs(py) - (half - r)
            val ox = qx.coerceAtLeast(0f)
            val oy = qy.coerceAtLeast(0f)
            val depth = -(kotlin.math.sqrt(ox * ox + oy * oy) + kotlin.math.min(kotlin.math.max(qx, qy), 0f) - r)
            val cover = (depth + .5f).coerceIn(0f, 1f) - (depth - width + .5f).coerceIn(0f, 1f)
            if (cover <= 0f) continue
            var nx: Float
            var ny: Float
            if (ox > 0f && oy > 0f) {
                val len = kotlin.math.sqrt(ox * ox + oy * oy)
                nx = ox / len; ny = oy / len
            } else if (qx > qy) { nx = 1f; ny = 0f } else { nx = 0f; ny = 1f }
            if (px < 0f) nx = -nx
            if (py < 0f) ny = -ny
            if (kind != EdgeKind.CUT) {
                val p = when (kind) {
                    EdgeKind.BEVEL -> GlassLightLine.bevel(depth, nx, ny, dp)
                    EdgeKind.LIQUID_BEVEL -> GlassLightLine.liquidBevel(depth, nx, ny, dp)
                    EdgeKind.CLEAR_LINE -> GlassLightLine.clearLine(depth, nx, ny, dp)
                    else -> GlassLightLine.lightLine(depth, nx, ny, dp)
                }
                val a = (cover * p.alpha * 255f).toInt().coerceIn(0, 255)
                if (a > 0) out[y * t + x] = (a shl 24) or ((p.r * 255f).toInt() shl 16) or ((p.g * 255f).toInt() shl 8) or (p.b * 255f).toInt()
                continue
            }
            val lit = edgeLight(nx, ny)
            val across = (depth / width).coerceIn(0f, 1f)
            val blue = (1f - across / .34f).coerceIn(0f, 1f) * .6f
            val amber = ((across - .66f) / .34f).coerceIn(0f, 1f) * .55f + (1f - (lit - EDGE_FLOOR) / (EDGE_PEAK - EDGE_FLOOR)) * .25f
            val white = (1f - blue - amber).coerceAtLeast(0f)
            fun channel(b: Int, a: Int) = (white * 255f + blue * b + amber * a).coerceIn(0f, 255f).toInt()
            val alpha = (cover * lit * (if (across in .2f..0.8f) 1f else .8f) * 255f).toInt().coerceIn(0, 255)
            out[y * t + x] = (alpha shl 24) or (channel(0x9C, 0xFF) shl 16) or (channel(0xC4, 0xC9) shl 8) or channel(0xFF, 0x8A)
        }
        return out to c
    }

    internal fun edgeTile(radius: Float, width: Int, kind: EdgeKind = EdgeKind.CUT, dp: Float = 2f): EdgeTile = synchronized(edgeTiles) {
        val key = (kotlin.math.round(radius * 4f).toLong() shl 32) or (width.toLong().coerceAtMost(0xFFFF) shl 16) or
            (kind.ordinal.toLong() shl 12) or kotlin.math.round(dp * 8f).toLong().coerceIn(0, 0xFFF)
        edgeTiles.get(key) ?: run {
            val (pixels, c) = edgePixels(radius, width, kind, dp)
            val t = 2 * c + 1
            EdgeTile(Bitmap.createBitmap(pixels, t, t, Bitmap.Config.ARGB_8888).asImageBitmap(), c, kotlin.math.min(c, width + 1))
                .also { edgeTiles.put(key, it) }
        }
    }

    /** Makes the edge tiles for these corner radii ahead of use; call off the main thread. */
    internal fun warmEdgeTiles(radiiPx: List<Float>, kind: EdgeKind, dp: Float) {
        val width = kotlin.math.round(kind.widthDp * dp).toInt().coerceAtLeast(3)
        radiiPx.forEach { edgeTile(it, width, kind, dp) }
    }

    /** The pane's edge as a ready-made tile: Obsidian's polished [EdgeKind.BEVEL] unless asked for another kind. */
    fun CacheDrawScope.cutEdge(shape: Shape, kind: EdgeKind = EdgeKind.BEVEL): CutEdge {
        val full = shape.createOutline(size, layoutDirection, this)
        val rounded = (full as? Outline.Rounded)?.roundRect
        val corner = rounded?.topLeftCornerRadius
        val uniform = rounded != null && corner!!.x == corner.y && rounded.topRightCornerRadius == corner &&
            rounded.bottomLeftCornerRadius == corner && rounded.bottomRightCornerRadius == corner
        if (full is Outline.Rectangle || uniform) {
            val width = if (kind == EdgeKind.CUT) edgeWidthPx(2.dp.toPx()) else kotlin.math.round(kind.widthDp.dp.toPx()).toInt().coerceAtLeast(3)
            val tile = edgeTile(corner?.x ?: 0f, width, kind, density)
            if (size.width >= tile.corner * 2 + 1 && size.height >= tile.corner * 2 + 1) return CutEdge(emptyList(), tile)
        }
        // A shape or size the tile cannot take: the glass keeps a plain fine line, Obsidian the stroked cut edge.
        if (kind == EdgeKind.LIGHT_LINE || kind == EdgeKind.CLEAR_LINE) return CutEdge(listOf(CutEdge.Part(0f, full,
            androidx.compose.ui.graphics.SolidColor(Color.White.copy(alpha = .18f)), Stroke(1.dp.toPx()))))
        val insets = edgeInsets(2.dp.toPx())
        val stroke = Stroke((2.dp.toPx() / EdgeLayers.size).coerceAtLeast(1f))
        return CutEdge(EdgeLayers.mapIndexedNotNull { i, layer ->
            val d = insets[i]
            if (size.minDimension <= d * 2) return@mapIndexedNotNull null
            val brush = lightBrush(layer, size)
            if (full is Outline.Rounded) CutEdge.Part(0f, Outline.Rounded(inset(full.roundRect, d)), brush, stroke)
            else CutEdge.Part(d, shape.createOutline(Size(size.width - d * 2, size.height - d * 2), layoutDirection, this), brush, stroke)
        })
    }

    fun DrawScope.drawCutEdge(edge: CutEdge, alpha: Float = 1f) {
        if (alpha <= 0f) return
        edge.tile?.let { tile -> drawEdgeTile(tile, alpha); return }
        edge.parts.forEach { part ->
            if (part.shift == 0f) drawOutline(part.outline, part.brush, alpha = alpha, style = part.stroke)
            else translate(part.shift, part.shift) { drawOutline(part.outline, part.brush, alpha = alpha, style = part.stroke) }
        }
    }

    private fun DrawScope.drawEdgeTile(tile: EdgeTile, alpha: Float = 1f) {
        val c = tile.corner
        val b = tile.band
        val w = kotlin.math.round(size.width).toInt()
        val h = kotlin.math.round(size.height).toInt()
        val img = tile.image
        val none = androidx.compose.ui.graphics.FilterQuality.None
        fun piece(sx: Int, sy: Int, sw: Int, sh: Int, dx: Int, dy: Int, dw: Int, dh: Int) {
            if (dw > 0 && dh > 0) drawImage(img, androidx.compose.ui.unit.IntOffset(sx, sy), androidx.compose.ui.unit.IntSize(sw, sh),
                androidx.compose.ui.unit.IntOffset(dx, dy), androidx.compose.ui.unit.IntSize(dw, dh), alpha = alpha, filterQuality = none)
        }
        piece(0, 0, c, c, 0, 0, c, c)
        piece(c + 1, 0, c, c, w - c, 0, c, c)
        piece(0, c + 1, c, c, 0, h - c, c, c)
        piece(c + 1, c + 1, c, c, w - c, h - c, c, c)
        piece(c, 0, 1, b, c, 0, w - 2 * c, b)
        piece(c, 2 * c + 1 - b, 1, b, c, h - b, w - 2 * c, b)
        piece(0, c, b, 1, 0, c, b, h - 2 * c)
        piece(2 * c + 1 - b, c, b, 1, w - b, c, b, h - 2 * c)
    }

    /** The shadow a pop-up casts on the page: tight under its outline, then a wide soft fall, made once per size. */
    class ShadowTile internal constructor(val image: androidx.compose.ui.graphics.ImageBitmap, val corner: Int, val reach: Int)

    private val shadowTiles = android.util.LruCache<Long, ShadowTile>(4)
    internal val SHADOW_TIGHT = .45f
    internal val SHADOW_WIDE = .32f
    private val SHADOW_TINT = androidx.compose.ui.graphics.ColorFilter.tint(Color.Black, androidx.compose.ui.graphics.BlendMode.SrcIn)

    /** Shadow strength [distance] pixels outside the outline, for a [tight] and a [reach] pixel fall. */
    internal fun shadowAlpha(distance: Float, tight: Float, reach: Float): Float {
        if (distance <= 0f) return SHADOW_TIGHT + SHADOW_WIDE
        val near = SHADOW_TIGHT * kotlin.math.exp(-(distance / tight).let { it * it })
        val far = SHADOW_WIDE * (1f - distance / reach).coerceAtLeast(0f).let { it * it * it }
        return (near + far).coerceAtMost(1f)
    }

    internal fun shadowTile(radius: Float, tightPx: Float, reachPx: Int): ShadowTile = synchronized(shadowTiles) {
        val key = (kotlin.math.round(radius * 4f).toLong() shl 32) or (kotlin.math.round(tightPx * 4f).toLong() shl 16) or reachPx.toLong()
        shadowTiles.get(key) ?: run {
            val inner = kotlin.math.ceil(radius).toInt() + 1
            val c = inner + reachPx
            val t = 2 * c + 1
            val half = t / 2f
            val bodyHalf = half - reachPx
            val r = radius.coerceAtMost(bodyHalf)
            val bitmap = Bitmap.createBitmap(t, t, Bitmap.Config.ALPHA_8)
            val stride = bitmap.rowBytes
            val pixels = ByteArray(stride * t)
            for (y in 0 until t) for (x in 0 until t) {
                val qx = kotlin.math.abs(x + .5f - half) - (bodyHalf - r)
                val qy = kotlin.math.abs(y + .5f - half) - (bodyHalf - r)
                val outside = kotlin.math.sqrt(qx.coerceAtLeast(0f).let { it * it } + qy.coerceAtLeast(0f).let { it * it }) +
                    kotlin.math.min(kotlin.math.max(qx, qy), 0f) - r
                if (outside < -1f) continue
                pixels[y * stride + x] = (shadowAlpha(outside, tightPx, reachPx.toFloat()) * 255f).toInt().coerceIn(0, 255).toByte()
            }
            bitmap.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(pixels))
            ShadowTile(bitmap.asImageBitmap(), c, reachPx).also { shadowTiles.put(key, it) }
        }
    }

    /** Pop-ups only, drawn before the pane and its clip; the part under the pane is never drawn. */
    fun Modifier.obsidianShadow(shape: Shape): Modifier = drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val rounded = (outline as? Outline.Rounded)?.roundRect
        val radius = rounded?.topLeftCornerRadius?.x ?: 0f
        val tile = if (outline is Outline.Generic) null else shadowTile(radius, 2.dp.toPx(), kotlin.math.round(56.dp.toPx()).toInt())
        onDrawBehind {
            if (tile == null) return@onDrawBehind
            val c = tile.corner
            val e = tile.reach
            val inner = c - e
            val w = kotlin.math.round(size.width).toInt()
            val h = kotlin.math.round(size.height).toInt()
            if (w < inner * 2 + 1 || h < inner * 2 + 1) return@onDrawBehind
            val img = tile.image
            fun piece(sx: Int, sy: Int, sw: Int, sh: Int, dx: Int, dy: Int, dw: Int, dh: Int) {
                if (dw > 0 && dh > 0) drawImage(img, androidx.compose.ui.unit.IntOffset(sx, sy), androidx.compose.ui.unit.IntSize(sw, sh),
                    androidx.compose.ui.unit.IntOffset(dx, dy), androidx.compose.ui.unit.IntSize(dw, dh),
                    colorFilter = SHADOW_TINT, filterQuality = androidx.compose.ui.graphics.FilterQuality.None)
            }
            piece(0, 0, c, c, -e, -e, c, c)
            piece(c + 1, 0, c, c, w - inner, -e, c, c)
            piece(0, c + 1, c, c, -e, h - inner, c, c)
            piece(c + 1, c + 1, c, c, w - inner, h - inner, c, c)
            piece(c, 0, 1, e, inner, -e, w - 2 * inner, e)
            piece(c, 2 * c + 1 - e, 1, e, inner, h, w - 2 * inner, e)
            piece(0, c, e, 1, -e, inner, e, h - 2 * inner)
            piece(2 * c + 1 - e, c, e, 1, w, inner, e, h - 2 * inner)
        }
    }

    /**
     * Nuvio Original's ring in place of the item's border: the prism ring with the Obsidian Look, the accent streak with
     * Pure Black, none with Standard. Null where the item keeps its border.
     */
    @Composable
    fun originalRing(): com.nuvio.tv.domain.model.GlintRing? = originalRingFor(
        arcInterface = com.nuvio.tv.ui.v2.appearance.LocalV2Appearance.current != null,
        obsidianLook = com.nuvio.tv.ui.v2.appearance.LocalResolvedAppearance.current?.appearance?.originalObsidian == true,
        pureBlack = com.nuvio.tv.ui.theme.NuvioTheme.colors.isPureBlack
    )

    @Composable
    fun originalCutRing(): Boolean = originalRing() != null

    /** Never in the Arc interface, which has its own ring. */
    internal fun originalRingFor(arcInterface: Boolean, obsidianLook: Boolean, pureBlack: Boolean): com.nuvio.tv.domain.model.GlintRing? = when {
        arcInterface -> null
        obsidianLook -> com.nuvio.tv.domain.model.GlintRing.PRISM
        pureBlack -> com.nuvio.tv.domain.model.GlintRing.STREAK
        else -> null
    }

    /** How far the ring's outermost line reaches past its centre line: the prism's outer blue line, the streak's accent line. */
    internal fun ringOuterReachDp(kind: com.nuvio.tv.domain.model.GlintRing): Float = when (kind) {
        com.nuvio.tv.domain.model.GlintRing.STREAK -> 1f
        else -> 1.8f
    }

    /**
     * The offset that lays the ring's outer line on a card's edge, as the classic border sits, reaching
     * [CARD_EDGE_OVERLAP_DP] past it so the card's own clip leaves no sliver of artwork outside the ring.
     */
    internal fun cardEdgeOffsetDp(kind: com.nuvio.tv.domain.model.GlintRing): Float = CARD_EDGE_OVERLAP_DP - ringOuterReachDp(kind)

    internal const val CARD_EDGE_OVERLAP_DP = .5f

    /** [originalCutRing] on a poster or Continue Watching card: the ring hugs the card's edge. */
    @Composable
    fun Modifier.originalCardRing(shape: Shape, focused: () -> Boolean, on: Boolean): Modifier {
        if (!on) return this
        val kind = originalRing() ?: com.nuvio.tv.domain.model.GlintRing.PRISM
        return originalCutRing(shape, focused, true, cardEdgeOffsetDp(kind))
    }

    /**
     * The prism glint focus ring on an item of Nuvio Original, the same ring as Arc's. [offsetDp] -3 sets it just
     * inside the item, so a card's clip never cuts it and it grows with the card's focus scale.
     */
    @Composable
    fun Modifier.originalCutRing(shape: Shape, focused: () -> Boolean, on: Boolean, offsetDp: Float = -3f, grow: (() -> Float)? = null): Modifier {
        if (!on) return this
        // Original has no focus style setting: the glints slide as on Arc's ring.
        val kind = originalRing() ?: com.nuvio.tv.domain.model.GlintRing.PRISM
        val accent = com.nuvio.tv.ui.theme.NuvioTheme.colors.Secondary
        val rich = ObsidianPrismRing.rememberRichRing()
        val glint = ObsidianPrismRing.rememberGlint(slide = rich, totalMs = glintTravelMs(kind) + glintFadeMs(kind))
        return drawsOwnFocus().drawWithCache {
            // Made on the first focused draw only: cards that scroll past unfocused build nothing.
            var prism: ObsidianPrismRing.Drawing? = null
            var sister: GlintDrawing? = null
            onDrawWithContent {
                drawContent()
                val now = focused()
                glint.observe(now)
                if (now) scale(grow?.invoke() ?: 1f) {
                    if (kind == com.nuvio.tv.domain.model.GlintRing.PRISM) {
                        val drawing = prism ?: ObsidianPrismRing.build(shape, size, layoutDirection, this, offsetDp, rich).also { prism = it }
                        with(drawing) { draw(glint) }
                    } else {
                        val drawing = sister ?: GlintDrawing.build(kind, shape, size, layoutDirection, this, accent, rich, offsetDp).also { sister = it }
                        with(drawing) { draw(glint.elapsed.floatValue, glint.side) }
                    }
                }
            }
        }
    }

    /** A Nuvio Original button that zooms on focus: the cut ring follows its zoom, read while drawing. */
    @Composable
    fun Modifier.originalButtonRing(shape: Shape, focusedScale: Float = 1.1f): Modifier {
        if (!originalCutRing()) return this
        var focused by remember { mutableStateOf(false) }
        val grow = androidx.compose.animation.core.animateFloatAsState(if (focused) focusedScale else 1f, label = "originalRing")
        return onFocusChanged { focused = it.isFocused }.originalCutRing(shape, { focused }, true) { grow.value }
    }

    /** One pixel of dark line just outside the pane. Goes before the pane's clip; the body hides the stroke's inner half. */
    fun Modifier.obsidianKeyline(shape: Shape): Modifier = drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val stroke = Stroke(2f)
        onDrawBehind { drawOutline(outline, KEYLINE, style = stroke) }
    }

    internal val stoneTileValue = com.nuvio.tv.ui.v2.AppWideValue<Bitmap?>(null)
    internal val stoneBodyValue = com.nuvio.tv.ui.v2.AppWideValue<Bitmap?>(null)
    @Volatile private var loading = false

    /**
     * The tile with its strength baked in: warm white at [STONE_ALPHA] of the source's alpha, drawn plainly. A paint
     * alpha on an alpha-only tile is ignored by some renderers (the Fire Stick drew the bands at full strength).
     */
    internal fun stonePixel(sourceAlpha: Int): Int =
        (((sourceAlpha * STONE_ALPHA + 127) / 255) shl 24) or (232 shl 16) or (228 shl 8) or 222

    /** A stone pixel already laid on the opaque [base]: what the body fill and the stone over it show together. */
    internal fun stoneOver(base: Int, stone: Int): Int {
        val a = stone ushr 24
        fun channel(shift: Int): Int {
            val s = (stone ushr shift) and 0xFF
            val b = (base ushr shift) and 0xFF
            return (s * a + 127) / 255 + (b * (255 - a) + 127) / 255
        }
        return (0xFF shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    private fun bakeStone(source: Bitmap): Pair<Bitmap, Bitmap> {
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)
        val body = IntArray(pixels.size)
        val base = com.nuvio.tv.ui.v2.appearance.ObsidianBody.toArgb()
        for (i in pixels.indices) {
            pixels[i] = stonePixel(pixels[i] ushr 24)
            body[i] = stoneOver(base, pixels[i])
        }
        val onBody = Bitmap.createBitmap(body, w, h, Bitmap.Config.ARGB_8888).apply { setHasAlpha(false) }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888) to onBody
    }

    /** The stone picture, or null until it has been decoded off the main thread; reading it starts the decode once. */
    @Composable
    fun stoneTile(context: Context): Bitmap? {
        val ready = com.nuvio.tv.ui.v2.LocalAppWideLook.current.stoneTile
        if (ready == null && !loading) {
            loading = true
            val app = context.applicationContext
            Thread({
                val decoded = runCatching {
                    val argb = BitmapFactory.decodeResource(app.resources, R.drawable.obsidian_stone,
                        BitmapFactory.Options().apply { inScaled = false })
                    bakeStone(argb).also { argb.recycle() }
                }.getOrNull()
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    stoneBodyValue.value = decoded?.second
                    stoneTileValue.value = decoded?.first
                    if (decoded == null) loading = false
                }
            }, "ObsidianStone").apply { priority = Thread.MIN_PRIORITY }.start()
        }
        return ready
    }

    /**
     * The stone laid on Obsidian's solid body, ready once [stoneTile] is. A resting surface with that solid body draws
     * this in place of the body and the stone: one opaque pass instead of two, with the same picture.
     */
    @Composable
    fun stoneOnBody(): Bitmap? = com.nuvio.tv.ui.v2.LocalAppWideLook.current.stoneOnBody

    /** The stone for one surface, anchored to the screen so neighbouring panes, pop-ups included, look cut from one stone. */
    /** [onSelf]: anchored to the surface itself (a card that scrolls), so the bands move with it and never jump. */
    class Stone(tile: Bitmap, private val onSelf: Boolean = false) {
        private val shader = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        private val matrix = Matrix()
        private val path = android.graphics.Path()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = this@Stone.shader
        }
        private var origin = Offset.Zero
        val tracking: Modifier = if (onSelf) Modifier else Modifier.onGloballyPositioned { origin = it.positionOnScreen() }

        fun setOutline(outline: Outline) {
            path.set(Path().apply { addOutline(outline) }.asAndroidPath())
        }

        /** The tile is made for a 1080p screen (density 2); scale it so the bands look the same with the 4K interface. */
        fun DrawScope.drawStone(alpha: Float = 1f) {
            paint.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
            val k = density / 2f
            matrix.setScale(k, k)
            matrix.postTranslate(-origin.x, -origin.y)
            shader.setLocalMatrix(matrix)
            paint.isFilterBitmap = k != 1f
            drawIntoCanvas { it.nativeCanvas.drawPath(path, paint) }
        }
    }

    internal const val MOVE_MS = 300
    internal const val FADE_MS = 200
    internal const val GLINT_MS = 320
    internal const val LEAD_LIGHT = .95f
    internal const val TRAIL_LIGHT = .45f
    internal const val GLINT_LIGHT = .90f
    internal const val SHEEN = .60f

    /** The part of a side edge the focus light covers: straight edge only, never into the corners. */
    internal fun lightSpan(center: Float, half: Float, length: Float, corner: Float): ClosedFloatingPointRange<Float>? {
        val from = (center - half).coerceAtLeast(corner)
        val to = (center + half).coerceAtMost(length - corner)
        return if (to - from < 1f) null else from..to
    }

    /** Where the opening glint's centre is at [t] (0 to 1): it enters past the left end and leaves past the right. */
    internal fun glintCenter(t: Float, width: Float, half: Float): Float = -half + (width + half * 2) * t

    /** Brightest in the middle of the opening, nothing at its start and end. */
    internal fun glintStrength(t: Float): Float =
        if (t <= 0f || t >= 1f) 0f else kotlin.math.sin(Math.PI * t).toFloat()

    /**
     * Light that follows focus along the side edges, and one glint along the top edge as a pop-up opens. It only
     * moves when focus moves (a held key snaps it), and its values are read while drawing, so nothing is rebuilt.
     */
    class Light internal constructor(private val scope: CoroutineScope) {
        internal val focusY = Animatable(Float.NaN)
        internal val strength = Animatable(0f)
        internal val glint = Animatable(1f)
        private var pane: LayoutCoordinates? = null
        private var target = Float.NaN
        private var rowHalf = 0f
        private var lastMoveAt = 0L
        private var fade: Job? = null
        private var lit = false
        private var sideHalf = -1f
        private var sideBrush: Brush? = null
        private var glintHalf = -1f
        private var glintBrush: Brush? = null

        @OptIn(ExperimentalFoundationApi::class)
        val tracking: Modifier = Modifier
            .onGloballyPositioned { pane = it }
            .onFocusChanged { light(it.hasFocus) }
            .onFocusedBoundsChanged { if (it != null) moveTo(it) }

        private fun light(on: Boolean) {
            if (on == lit) return
            lit = on
            if (!on) target = Float.NaN
            fade?.cancel()
            fade = scope.launch { strength.animateTo(if (on) 1f else 0f, tween(FADE_MS)) }
        }

        private fun moveTo(child: LayoutCoordinates) {
            val p = pane?.takeIf { it.isAttached } ?: return
            if (!child.isAttached) return
            val box = p.localBoundingBoxOf(child, clipBounds = false)
            val y = box.center.y
            rowHalf = box.height / 2f
            if (y == target) return
            target = y
            val now = android.os.SystemClock.uptimeMillis()
            val held = now - lastMoveAt < MOVE_MS
            lastMoveAt = now
            scope.launch {
                if (focusY.value.isNaN() || strength.value == 0f || held) focusY.snapTo(y)
                else focusY.animateTo(y, tween(MOVE_MS))
            }
        }

        fun open() {
            scope.launch {
                glint.snapTo(0f)
                glint.animateTo(1f, tween(GLINT_MS, easing = LinearOutSlowInEasing))
            }
        }

        private fun sideBrush(half: Float): Brush {
            if (half != sideHalf || sideBrush == null) {
                sideHalf = half
                sideBrush = Brush.verticalGradient(
                    0f to Color.Transparent, .5f to Color.White, 1f to Color.Transparent, startY = -half, endY = half
                )
            }
            return sideBrush!!
        }

        private fun glintBrush(half: Float): Brush {
            if (half != glintHalf || glintBrush == null) {
                glintHalf = half
                glintBrush = Brush.horizontalGradient(
                    0f to Color.Transparent, .5f to Color.White, 1f to Color.Transparent, startX = -half, endX = half
                )
            }
            return glintBrush!!
        }

        /** The sheen: the stone once more under the focused row, so its bands show a little stronger there. */
        fun DrawScope.drawSheen(stone: Stone) {
            val amount = strength.value
            val y = focusY.value
            if (amount <= 0f || y.isNaN() || rowHalf <= 0f) return
            clipRect(0f, y - rowHalf, size.width, y + rowHalf) {
                with(stone) { drawStone(SHEEN * amount) }
            }
        }

        fun DrawScope.drawLight(outline: Outline) {
            val corner = (outline as? Outline.Rounded)?.roundRect?.topLeftCornerRadius?.x ?: 0f
            val width = 2.dp.toPx()
            val half = 45.dp.toPx()
            val amount = strength.value
            val y = focusY.value
            if (amount > 0f && !y.isNaN()) {
                lightSpan(y, half, size.height, corner)?.let { span ->
                    val brush = sideBrush(half)
                    val leadLeft = layoutDirection == LayoutDirection.Ltr
                    val left = width / 2f
                    val right = size.width - width / 2f
                    translate(top = y) {
                        listOf(left to (if (leadLeft) LEAD_LIGHT else TRAIL_LIGHT), right to (if (leadLeft) TRAIL_LIGHT else LEAD_LIGHT))
                            .forEach { (x, peak) ->
                                drawLine(brush, Offset(x, span.start - y), Offset(x, span.endInclusive - y), strokeWidth = width, alpha = peak * amount)
                            }
                    }
                }
            }
            val t = glint.value
            val glow = glintStrength(t)
            if (glow > 0f) {
                val gHalf = 60.dp.toPx()
                val x = glintCenter(t, size.width, gHalf)
                lightSpan(x, gHalf, size.width, corner)?.let { span ->
                    val brush = glintBrush(gHalf)
                    translate(left = x) {
                        drawLine(brush, Offset(span.start - x, width / 2f), Offset(span.endInclusive - x, width / 2f), strokeWidth = width, alpha = GLINT_LIGHT * glow)
                    }
                }
            }
        }
    }

    /**
     * Obsidian at the every-box level for Nuvio Original pop-ups, which do not go through nuvioGlass: the black body,
     * the stone, the cut edge and the focus light, all drawn once per size.
     */
    @Composable
    fun originalObsidian(): Boolean {
        val resolved = com.nuvio.tv.ui.v2.appearance.LocalResolvedAppearance.current
        return com.nuvio.tv.ui.v2.appearance.LocalV2Appearance.current == null && resolved?.appearance?.originalObsidian == true
    }

    /** Obsidian in either interface: the Arc style, or the Nuvio Original switch. */
    @Composable
    fun on(): Boolean =
        com.nuvio.tv.ui.v2.appearance.LocalV2Appearance.current?.visualStyle == com.nuvio.tv.domain.model.VisualStyle.OBSIDIAN ||
            originalObsidian()

    /** A surface that draws its own colour, in the look (see [arcSurfaceColor]). */
    @Composable
    fun plainColor(fallback: Color): Color = arcSurfaceColor(fallback)

    /** Pills, prompt cards and stats in the look (see [arcSurface]). */
    @Composable
    fun Modifier.plainOr(shape: Shape, fallback: Color): Modifier = arcSurface(SurfaceKind.PLAIN, shape, fallback)

    /** Pop-ups ([popup]) and player panels in the look (see [arcSurface]); [fallback] in Nuvio Original's Standard Look. */
    @Composable
    fun Modifier.panelOr(shape: Shape, popup: Boolean = true, fallback: @Composable Modifier.() -> Modifier): Modifier =
        if (arcLook() == ArcLook.STANDARD) fallback()
        else arcSurface(if (popup) SurfaceKind.POPUP else SurfaceKind.PLAYER_PANEL, shape, Color.Black)

    internal val PLAIN_LINE = Color.White.copy(alpha = .10f)

    /**
     * Arc's Settings rail in Obsidian: a smoked stone column from the screen's edge to half the [gutter] past the rail.
     * No line on its inner side: the fill fades out over the last [RAIL_FADE_DP] and the stone stops where the fade
     * starts, so no hard edge is left. Drawn with the rail only.
     */
    @Composable
    fun Modifier.obsidianRail(gutter: androidx.compose.ui.unit.Dp): Modifier {
        val appearance = com.nuvio.tv.ui.v2.appearance.LocalV2Appearance.current
        if (appearance?.visualStyle != com.nuvio.tv.domain.model.VisualStyle.OBSIDIAN) return this
        val context = androidx.compose.ui.platform.LocalContext.current
        val tier = com.nuvio.tv.ui.v2.quality.LocalVisualQuality.current.tier
        val tile = if (cardStoneOn(tier)) stoneTile(context) else null
        val stone = remember(tile) { tile?.let { Stone(it) } }
        val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
        return (if (stone != null) then(stone.tracking) else this).drawWithCache {
            val reach = 4000f
            val inner = if (rtl) -gutter.toPx() / 2f else size.width + gutter.toPx() / 2f
            val fade = RAIL_FADE_DP.dp.toPx()
            val fadeStart = if (rtl) inner + fade else inner - fade
            val left = if (rtl) fadeStart else -reach
            val right = if (rtl) size.width + reach else fadeStart
            val column = Outline.Rectangle(androidx.compose.ui.geometry.Rect(left, -reach, right, size.height + reach))
            stone?.setOutline(column)
            val body = com.nuvio.tv.ui.v2.appearance.ObsidianBody.copy(alpha = RAIL_ALPHA)
            val stripLeft = minOf(fadeStart, inner)
            val strip = Brush.horizontalGradient(listOf(body, body.copy(alpha = 0f)), startX = fadeStart, endX = inner)
            onDrawBehind {
                drawOutline(column, body)
                if (stone != null) with(stone) { drawStone() }
                drawRect(strip, Offset(stripLeft, -reach), androidx.compose.ui.geometry.Size(fade, size.height + reach * 2))
            }
        }
    }

    internal const val RAIL_ALPHA = .60f
    internal const val RAIL_FADE_DP = 104

    /** [smoked]: a player panel or pop-up, the stone let through a little and nothing moving. */
    @Composable
    fun Modifier.obsidianPane(shape: Shape, smoked: Boolean = false, still: Boolean = smoked): Modifier {
        val context = androidx.compose.ui.platform.LocalContext.current
        val tile = stoneTile(context)
        val stone = remember(tile) { tile?.let { Stone(it) } }
        val light = if (still) null else rememberLight()
        if (light != null) androidx.compose.runtime.LaunchedEffect(light) { light.open() }
        val body = if (smoked) com.nuvio.tv.ui.v2.appearance.ObsidianBody.copy(alpha = SMOKED_ALPHA) else com.nuvio.tv.ui.v2.appearance.ObsidianBody
        val placed = (if (light != null) then(light.tracking) else this).let { if (stone != null) it.then(stone.tracking) else it }
        return placed.drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val edge = cutEdge(shape)
            stone?.setOutline(outline)
            onDrawWithContent {
                drawOutline(outline, body)
                if (stone != null) with(stone) { drawStone() }
                if (stone != null && light != null) with(light) { drawSheen(stone) }
                drawContent()
                drawCutEdge(edge)
                if (light != null) with(light) { drawLight(outline) }
            }
        }
    }

    @Composable
    fun rememberLight(): Light {
        val scope = rememberCoroutineScope()
        return remember(scope) { Light(scope) }
    }
}
