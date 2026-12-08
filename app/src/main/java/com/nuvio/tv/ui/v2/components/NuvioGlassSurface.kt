@file:OptIn(dev.chrisbanes.haze.ExperimentalHazeApi::class)

package com.nuvio.tv.ui.v2.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import android.graphics.BitmapShader
import androidx.compose.ui.unit.dp
import com.nuvio.tv.domain.model.GlassTintMode
import com.nuvio.tv.domain.model.VisualStyle
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import com.nuvio.tv.ui.v2.quality.GlassQualityTokens
import com.nuvio.tv.ui.v2.quality.LocalGlassTokens
import dev.chrisbanes.haze.HazeInputScale
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.HazeTint

enum class GlassRole { NAVIGATION, CONTROL, PANEL, MODAL, HUD, CARD_FOCUS, TOOLTIP }

val LocalGlassBackdrop = staticCompositionLocalOf<HazeState?> { null }

/** 0..1 while moving video replaces the glass source behind a surface; null everywhere else. */
val LocalGlassVideoSmoke = compositionLocalOf<State<Float>?> { null }

/** Attach to background layers; compatible trailer textures join only at Maximum quality. */
@Composable
fun Modifier.v2GlassSource(): Modifier {
    val state = LocalGlassBackdrop.current
    return if (state != null && LocalGlassTokens.current.liveBlur &&
        LocalV2Appearance.current?.visualStyle == VisualStyle.CINEMATIC_GLASS) hazeSource(state) else this
}

/** One bounded blur policy shared by surfaces. Playback continues to use static tokens. */
fun Modifier.v2GlassBlur(role: GlassRole, tokens: GlassQualityTokens, state: HazeState?, refreshVideo: Boolean = false): Modifier {
    val allowed = role != GlassRole.CARD_FOCUS
    if (!allowed || !tokens.liveBlur || state == null) return this
    return hazeEffect(state = state) {
        backgroundColor = Color(0xFF080A0C)
        tints = listOf(HazeTint(Color.Transparent))
        blurRadius = tokens.blurRadiusDp.dp
        inputScale = HazeInputScale.Fixed(tokens.inputScale)
        noiseFactor = tokens.noise
        // TextureView can update without a Compose state change. Refresh attached
        // Maximum effects on their window's draw, including cross-window dialogs.
        forceInvalidateOnPreDraw = tokens.edgeLayers >= 3 && refreshVideo
    }
}

/** Smoked glass remains useful without blur; screens choose a role, never blur parameters. */
@Composable
fun NuvioGlassSurface(
    role: GlassRole,
    modifier: Modifier = Modifier,
    focused: Boolean = false,
    shape: Shape = RoundedCornerShape(20.dp),
    hazeState: HazeState? = null,
    playerPanel: Boolean = false,
    stoneCard: Boolean = false,
    content: @Composable BoxScope.() -> Unit
) {
    Box(modifier.nuvioGlass(role, focused, shape, hazeState, playerPanel = playerPanel, stoneCard = stoneCard), content = content)
}

@Composable
fun Modifier.nuvioGlass(
    role: GlassRole,
    focused: Boolean = false,
    shape: Shape = RoundedCornerShape(20.dp),
    hazeState: HazeState? = null,
    trailingEdgeOnly: Boolean = false,
    neutralBackdrop: Boolean = false,
    clipContent: Boolean = true,
    /** A player side panel: smoked stone in Obsidian while a film plays. */
    playerPanel: Boolean = false,
    /** A settings card, side panel or drop-down: Obsidian's stone and cut edge, with nothing moving (no focus light, no glint). */
    stoneCard: Boolean = false
): Modifier {
    val appearance = LocalV2Appearance.current
    val clearGlass = usesClearGlassTheme()
    val qualityTokens = LocalGlassTokens.current
    val tokens = if (clearGlass) qualityTokens.copy(noise = 0f) else qualityTokens
    val accent = NuvioTheme.colors.Secondary
    val playback = com.nuvio.tv.ui.v2.appearance.LocalResolvedAppearance.current?.playbackActive == true
    val dark = appearance?.visualStyle?.isSolidDark == true
    val obsidian = appearance?.visualStyle == VisualStyle.OBSIDIAN
    val black = appearance?.visualStyle == VisualStyle.PURE_BLACK || obsidian
    val inPlayer = ObsidianGlass.inPlayer()
    val smokedStone = obsidian && ObsidianGlass.smokedStone(role, playback || inPlayer, playerPanel, trailingEdgeOnly)
    val obsidianEdge = obsidian && (ObsidianGlass.carriesEdge(role, playback, trailingEdgeOnly) || smokedStone)
    val glassStyle = appearance?.visualStyle == VisualStyle.CINEMATIC_GLASS || appearance?.visualStyle == VisualStyle.PURE_LIQUID_DARK
    val qualityTier = com.nuvio.tv.ui.v2.quality.LocalVisualQuality.current.tier
    val glassCutEdge = glassStyle && ObsidianGlass.carriesEdge(role, playback, trailingEdgeOnly) &&
        ObsidianGlass.cutEdgesOn(appearance?.cutEdges, qualityTier)
    val context = androidx.compose.ui.platform.LocalContext.current
    val groupStone = obsidian && stoneCard && !playback && !inPlayer && !trailingEdgeOnly
    val edgeOn = appearance?.obsidianEdge != false
    val stoneOn = (obsidianEdge || (groupStone && ObsidianGlass.cardStoneOn(qualityTier))) && appearance?.obsidianTexture != false
    val stoneTile = if (stoneOn) ObsidianGlass.stoneTile(context) else null
    val stone = remember(stoneTile, groupStone) { stoneTile?.let { ObsidianGlass.Stone(it, onSelf = groupStone && !obsidianEdge) } }
    val playbackGlass = playback && !dark
    // The decoded video is already beneath this surface. Never replace it with
    // the navigation backdrop (which can still contain the last hero artwork).
    val popupBackdrop = LocalPopupGlassBackdrop.current
    val capturePopup = role == GlassRole.MODAL && !playback && !dark && tokens.liveBlur
    DisposableEffect(popupBackdrop, capturePopup) {
        if (capturePopup) popupBackdrop?.attach()
        onDispose { if (capturePopup) popupBackdrop?.detach() }
    }
    val backdrop = if (role == GlassRole.MODAL) popupBackdrop?.state else LocalGlassBackdrop.current
    val cinematic = appearance?.visualStyle == VisualStyle.CINEMATIC_GLASS
    val smoke = LocalGlassVideoSmoke.current.takeIf { cinematic && !playback && role != GlassRole.MODAL }
    val smoked = if (smoke != null) remember(smoke) { derivedStateOf { smoke.value >= 1f } }.value else false
    // Popup capture attaches on demand, after this consumer enters composition.
    // Let Haze observe the initially empty state rather than conditionally adding
    // its effect after attachment; this also survives returning from playback.
    val source = (hazeState ?: backdrop).takeIf {
        !smoked && !neutralBackdrop && !playback && !dark &&
            (it === popupBackdrop?.state || it?.areas?.isNotEmpty() == true)
    }
    val frosted = tokens.liveBlur && source != null
    val artwork = com.nuvio.tv.ui.v2.appearance.LocalArtworkAccent.current
    val adaptive = appearance?.accentMode == com.nuvio.tv.domain.model.AccentMode.ADAPTIVE_ARTWORK
    val neutralGlass = NuvioTheme.currentTheme == com.nuvio.tv.domain.model.AppTheme.GLASS
    // Let the live picture supply playback's colour. Keep navigation artwork/accent
    // tint out of resting player surfaces; focus still uses the selected theme.
    val tintMode = if (neutralBackdrop || neutralGlass || playbackGlass || black) GlassTintMode.NEUTRAL
        else appearance?.glassTintMode ?: GlassTintMode.NEUTRAL
    val accentColors = com.nuvio.tv.ui.v2.appearance.v2AccentColors()
    val transparency = appearance?.glassTransparencyPercent ?: 60
    val bodyAlpha = remember(dark, black, role, frosted, playback, transparency, cinematic, clearGlass, neutralBackdrop, smokedStone) {
        val legacyAlpha = when (role) {
            GlassRole.HUD -> if (playbackGlass) .38f else if (playback) .82f else .91f
            GlassRole.CONTROL -> if (playbackGlass) .18f else if (playback) .55f else if (dark) .80f else if (frosted) .48f else .84f
            GlassRole.NAVIGATION -> if (frosted) .48f else .94f
            GlassRole.MODAL -> if (frosted) .62f else .97f
            else -> if (playbackGlass) .28f else if (playback) .70f else if (dark) .94f else if (frosted) .50f else .94f
        }
        if (smokedStone) ObsidianGlass.SMOKED_ALPHA else if (black && !playback) 1f else if (neutralBackdrop) .96f else if (clearGlass) clearGlassBodyAlpha(role, transparency)
            else if (cinematic) glassBodyAlpha(role, playback, legacyAlpha, transparency) else legacyAlpha
    }
    val background = remember(tokens, dark, black, obsidian, neutralGlass, playbackGlass, clearGlass, neutralBackdrop, bodyAlpha, playback) {
        val alpha = bodyAlpha
        // A translucent body and lit rim give playback glass depth without copying
        // decoded video or adding a blur pass to the playback surface.
        // Pure Black stays black even where a pop-up asks for the solid neutral body (boxes without live blur).
        // Obsidian and Pure Black are one plain fill: a single-colour gradient costs the Fire Stick a shader pass per card and row.
        if (obsidian) return@remember SolidColor(com.nuvio.tv.ui.v2.appearance.ObsidianBody.copy(alpha = alpha))
        // In the player Pure Black keeps its reflection, which the body and reflection baked into one fill draw cheaper.
        if (black) return@remember if (playback) Brush.verticalGradient(listOf(Color.Black.copy(alpha = alpha), Color.Black.copy(alpha = alpha)))
            else SolidColor(Color.Black.copy(alpha = alpha))
        Brush.verticalGradient(if (neutralBackdrop) listOf(Color(0xFF202125).copy(alpha = alpha), Color(0xFF121317).copy(alpha = alpha))
            else if (clearGlass) listOf(Color.Black.copy(alpha = alpha), Color.Black.copy(alpha = alpha))
            else if (playbackGlass) listOf(Color(0xFF353B40).copy(alpha = alpha), Color(0xFF101418).copy(alpha = alpha))
            else if (neutralGlass) listOf(Color(0xFF1A1D20).copy(alpha = alpha), Color(0xFF080A0C).copy(alpha = alpha))
            else if (dark) listOf(Color(0xFF102332).copy(alpha = alpha), Color(0xFF040D16).copy(alpha = alpha))
            else listOf(Color(0xFF202225).copy(alpha = alpha), Color(0xFF0C0E11).copy(alpha = alpha)))
    }
    val edge = remember(tokens, dark, black, playbackGlass, clearGlass) {
        if (clearGlass) Brush.verticalGradient(listOf(
            Color.White.copy(alpha = .28f), Color.White.copy(alpha = .045f), Color.White.copy(alpha = .14f)
        )) else Brush.verticalGradient(listOf(
            Color.White.copy(alpha = if (playbackGlass) .50f else if (black) 0.16f else if (dark) 0.12f else 0.18f),
            Color.White.copy(alpha = if (tokens.edgeLayers > 1) 0.08f else 0.03f),
            if (playbackGlass) Color.White.copy(alpha = .23f) else Color.Black.copy(alpha = 0.35f)
        ))
    }
    val smokeFill = if (clearGlass) Color.Black else if (neutralGlass) Color(0xFF080A0C) else Color(0xFF0C0E11)
    val smokeFillAlpha = if (smoke != null) smokedGlassFillAlpha(bodyAlpha, transparency) else 0f
    // Without blur and with content kept inside, only the rim needs the outline; clipping the whole card costs a lot at 4K.
    // Before Android 9 a path clip on the rim is stepped and uses the stencil buffer, so those boxes keep the card clip.
    val clipCard = clipContent || frosted || android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.P
    val light = if (obsidianEdge && edgeOn && !playback && !inPlayer) ObsidianGlass.rememberLight() else null
    val live = ObsidianLive.rememberBorder(
        obsidianEdge && edgeOn && ObsidianLive.gate(android.os.Build.VERSION.SDK_INT, tokens.liveBlur, qualityTier, role, playback || inPlayer)
    )
    if (light != null && role == GlassRole.MODAL) LaunchedEffect(light) { light.open() }
    val shadowed = if (obsidianEdge && role == GlassRole.MODAL && !smokedStone && ObsidianGlass.cardStoneOn(qualityTier))
        with(ObsidianGlass) { this@nuvioGlass.obsidianShadow(shape) }.graphicsLayer() else this
    val keyed = if (obsidianEdge) with(ObsidianGlass) { shadowed.obsidianKeyline(shape) } else shadowed
    val lit = if (light != null) keyed.then(light.tracking) else keyed
    val stoned = if (stone != null) lit.then(stone.tracking) else lit
    val placed = if (live != null) stoned.then(live.tracking) else stoned
    return (if (clipCard) placed.clip(shape) else placed)
            .v2GlassBlur(role, tokens, source, refreshVideo = (popupBackdrop?.liveTrailers ?: 0) > 0)
            .drawWithCache {
                val outline = shape.createOutline(size, layoutDirection, this)
                val cutEdge = if (((obsidianEdge || groupStone) && edgeOn) || glassCutEdge) with(ObsidianGlass) { cutEdge(shape) } else null
                stone?.setOutline(outline)
                if (live != null) live.radius = (outline as? androidx.compose.ui.graphics.Outline.Rounded)?.roundRect?.topLeftCornerRadius?.x ?: 0f
                val stroke = Stroke(1.dp.toPx())
                val accentBrush = com.nuvio.tv.ui.theme.createThemeBrush(accentColors)
                val reflection = if (clearGlass) Brush.verticalGradient(
                    0f to Color.White.copy(alpha = .065f),
                    .10f to Color.Transparent,
                    .92f to Color.Transparent,
                    1f to Color.White.copy(alpha = .015f)
                ) else if (playbackGlass) Brush.verticalGradient(
                    0f to Color.White.copy(alpha = if (role == GlassRole.CONTROL) .22f else .14f),
                    .38f to Color.White.copy(alpha = .025f),
                    .72f to Color.Transparent,
                    1f to Color.White.copy(alpha = .06f)
                ) else Brush.linearGradient(listOf(
                    Color.White.copy(alpha = .12f), Color.Transparent, Color.White.copy(alpha = .025f)))
                val reflectionOn = !obsidian && (playback || (cinematic && tokens.edgeLayers > 1))
                // Body, tint and reflection in one pass where the result is the same: one fill per card.
                val oneFillBrush = when {
                    tintMode == GlassTintMode.ACCENT ->
                        glassOneFill(background, accentColors, glassAccentTintAlpha(focused), reflection.takeIf { reflectionOn },
                            size, this, layoutDirection)
                    tintMode == GlassTintMode.NEUTRAL ->
                        glassOneFill(background, accentColors.takeIf { focused && !neutralGlass }, .16f, reflection.takeIf { reflectionOn },
                            size, this, layoutDirection)
                    else -> null
                }
                val rimInset = 1.5.dp.toPx()
                val innerOutline = if (!trailingEdgeOnly && (playbackGlass || (clearGlass && tokens.edgeLayers > 1)) && size.minDimension > rimInset * 2) {
                    shape.createOutline(Size(size.width - rimInset * 2, size.height - rimInset * 2), layoutDirection, this)
                } else null
                val innerRim = Brush.verticalGradient(listOf(Color.White.copy(alpha = if (clearGlass) .07f else .13f), Color.Transparent, Color.Black.copy(alpha = .18f)))
                val smokeEdge = SolidColor(Color.White.copy(alpha = .22f))
                val rimClip = if (clipCard) null else androidx.compose.ui.graphics.Path().apply { addOutline(outline) }
                onDrawWithContent {
                    val smokeAmount = smoke?.value ?: 0f
                    val oneFill = oneFillBrush.takeIf { smokeAmount <= 0f }
                    if (oneFill != null) {
                        drawOutline(outline, oneFill)
                    } else {
                        drawOutline(outline, background)
                        if (smokeAmount > 0f) drawOutline(outline, smokeFill, alpha = smokeFillAlpha * smokeAmount)
                        val artworkColor = artwork?.color?.value ?: accent
                        val resolvedAccent = if (adaptive) artworkColor else accent
                        val tint = when (tintMode) {
                            GlassTintMode.NEUTRAL -> Color.Transparent
                            GlassTintMode.ACCENT -> resolvedAccent.copy(alpha = if (focused) .20f else .09f)
                            GlassTintMode.ARTWORK -> artworkColor.copy(alpha = if (focused) .20f else .09f)
                        }
                        if (tintMode == GlassTintMode.ACCENT) {
                            drawOutline(outline, accentBrush, alpha = if (focused) .20f else .09f)
                        } else if (tint.alpha > 0f) {
                            drawOutline(outline, tint)
                        }
                        if (focused && !neutralGlass) drawOutline(outline, accentBrush, alpha = .16f)
                        if (reflectionOn) drawOutline(outline, reflection)
                    }
                    if (stone != null) with(stone) { drawStone() }
                    if (stone != null && light != null) with(light) { drawSheen(stone) }
                    val livePicture = live?.pictureFor(size.width.toInt(), size.height.toInt())
                    val liveShown = if (livePicture != null) live?.shown?.value ?: 0f else 0f
                    if (livePicture != null) drawImage(livePicture, alpha = liveShown)
                    drawContent()
                    val rims: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit = {
                        if (trailingEdgeOnly) {
                            // Edge-attached navigation has a divider, not a rectangular frame.
                            val x = if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Ltr)
                                size.width - stroke.width / 2f else stroke.width / 2f
                            drawLine(edge, androidx.compose.ui.geometry.Offset(x, 0f),
                                androidx.compose.ui.geometry.Offset(x, size.height), strokeWidth = stroke.width)
                        } else if (smokeAmount > 0f) {
                            drawOutline(outline, edge, alpha = 1f - smokeAmount, style = stroke)
                            drawOutline(outline, smokeEdge, alpha = smokeAmount, style = stroke)
                        } else if (cutEdge != null) {
                            if (liveShown < 1f) with(ObsidianGlass) { drawCutEdge(cutEdge, 1f - liveShown) }
                            if (light != null) with(light) { drawLight(outline) }
                        } else drawOutline(outline, edge, style = stroke)
                        if (innerOutline != null) translate(rimInset, rimInset) {
                            drawOutline(innerOutline, innerRim, style = stroke)
                        }
                        if (focused) drawOutline(outline, accentBrush, alpha = if (clearGlass) .18f else .8f, style = stroke)
                    }
                    if (rimClip != null) clipPath(rimClip, block = rims) else rims(this)
                }
            }
}

/**
 * The body with the tint and the reflection composited over it once into a small bitmap, stretched over the card
 * as one texture fill. Null where that cannot match the separate fills.
 */
internal fun glassOneFill(
    body: Brush,
    tintStops: List<Color>?,
    tintAlpha: Float,
    reflection: Brush?,
    size: Size,
    density: Density,
    layoutDirection: LayoutDirection
): Brush? {
    if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.P) return null
    if (body !is ShaderBrush || size.width <= 0f || size.height <= 0f) return null
    val tint = if (tintStops != null) glassTintStops(tintStops, tintAlpha) ?: return null else null
    val layers = buildList {
        add(body)
        if (tint != null) add(Brush.linearGradient(tint))
        if (reflection != null) add(reflection as? ShaderBrush ?: return null)
    }
    if (layers.size < 2) return null
    val columns = glassFillGrid(size.width)
    val rows = glassFillGrid(size.height)
    val key = glassFillKey(columns, rows, size, body, tint, reflection)
    val bitmap = synchronized(glassFillCache) { glassFillCache.get(key) }
        ?: bakeGlassFill(layers, columns, rows, size, density, layoutDirection).also { baked ->
            synchronized(glassFillCache) { glassFillCache.put(key, baked) }
        }
    return object : ShaderBrush() {
        override fun createShader(size: Size): Shader =
            BitmapShader(bitmap, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP).apply {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                    filterMode = BitmapShader.FILTER_MODE_LINEAR
                }
                setLocalMatrix(android.graphics.Matrix().apply {
                    setTranslate(-.5f, -.5f)
                    postScale(size.width / (columns - 1), size.height / (rows - 1))
                })
            }
    }
}

/**
 * What decides a baked fill's texels. Size-relative gradients depend on the grid and, for diagonal ones, on the
 * card's aspect, so the size is kept to the nearest pixel. Brushes compare by value (gradient colours, stops and
 * geometry); the tint enters as its stops with the alpha already baked in.
 */
internal data class GlassFillKey(
    val columns: Int,
    val rows: Int,
    val width: Int,
    val height: Int,
    val body: Brush,
    val tint: List<Color>?,
    val reflection: Brush?
)

internal fun glassFillKey(columns: Int, rows: Int, size: Size, body: Brush, tint: List<Color>?, reflection: Brush?) =
    GlassFillKey(columns, rows, kotlin.math.round(size.width).toInt(), kotlin.math.round(size.height).toInt(),
        body, tint, reflection)

/** Small, access-ordered and process-wide, so recompositions and equal cards reuse one uploaded texture. */
internal class GlassFillCache<V : Any>(private val maxEntries: Int) {
    private val map = object : LinkedHashMap<GlassFillKey, V>(16, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<GlassFillKey, V>?) = size > maxEntries
    }
    fun get(key: GlassFillKey): V? = map[key]
    fun put(key: GlassFillKey, value: V) { map[key] = value }
    val size: Int get() = map.size
}

private val glassFillCache = GlassFillCache<android.graphics.Bitmap>(48)

private fun bakeGlassFill(
    layers: List<Brush>,
    columns: Int,
    rows: Int,
    size: Size,
    density: Density,
    layoutDirection: LayoutDirection
): android.graphics.Bitmap {
    val texelWidth = size.width / (columns - 1)
    val texelHeight = size.height / (rows - 1)
    val image = ImageBitmap(columns, rows)
    // Texel centres land on the card's edges and evenly between, so stretching reproduces each linear span exactly.
    val canvas = Canvas(image).apply {
        translate(.5f, .5f)
        scale(1f / texelWidth, 1f / texelHeight)
    }
    CanvasDrawScope().draw(density, layoutDirection, canvas, size) {
        val cover = Size(size.width + texelWidth * 2, size.height + texelHeight * 2)
        // Shaders sized to the card, not to the slightly larger rect that covers the edge texels.
        layers.forEach { drawRect(ShaderBrush((it as ShaderBrush).createShader(size)), Offset(-texelWidth, -texelHeight), cover) }
    }
    return android.graphics.Bitmap.createBitmap(image.asAndroidBitmap(), 0, 0, columns, rows)
}

/** Texels along one side of the baked fill: one per pixel on small cards, at most 64. */
internal fun glassFillGrid(px: Float): Int = kotlin.math.ceil(px).toInt().coerceIn(2, 64)

/** The accent tint, plus the focus tint drawn over it with the same brush, as one alpha. */
internal fun glassAccentTintAlpha(focused: Boolean): Float = if (focused) 1f - (1f - .20f) * (1f - .16f) else .09f

/** Tint stops with the fill alpha baked in; null unless every stop is opaque, where one fill matches the two exactly. */
internal fun glassTintStops(tintStops: List<Color>, tintAlpha: Float): List<Color>? {
    val first = tintStops.firstOrNull() ?: return null
    if (tintStops.any { it.alpha != 1f }) return null
    return (if (tintStops.size == 1) listOf(first, first) else tintStops).map { it.copy(alpha = it.alpha * tintAlpha) }
}
