@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.atmosphere.AtmospherePhase
import com.nuvio.tv.core.atmosphere.AtmosphereResolver
import com.nuvio.tv.core.atmosphere.motion.AtmosManifest
import com.nuvio.tv.core.atmosphere.motion.AtmosMotions
import com.nuvio.tv.core.atmosphere.motion.AtmosSprites
import com.nuvio.tv.core.atmosphere.motion.AtmosTier
import com.nuvio.tv.core.atmosphere.motion.STAGE_W
import com.nuvio.tv.domain.model.AtmosphereAmount
import com.nuvio.tv.domain.model.AtmosphereMode
import com.nuvio.tv.domain.model.AtmosphereTheme
import com.nuvio.tv.domain.model.VisualStyle
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import com.nuvio.tv.ui.v2.atmosphere.AtmosCanvasSink
import com.nuvio.tv.ui.v2.atmosphere.AtmosGrade
import com.nuvio.tv.ui.v2.atmosphere.parseAtmosGrade
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** The theme tiles in the order the row shows them: any time first, then the special days. */
internal val AtmosphereTileOrder: List<AtmosphereTheme> = AtmosphereTheme.anyTime + AtmosphereTheme.specialDays

/** What the Appearance row says is on; null while the settings are not read yet. */
internal fun atmosphereRowValue(mode: AtmosphereMode?, off: String, specialDays: String, always: String): String? = when (mode) {
    null -> null
    AtmosphereMode.OFF -> off
    AtmosphereMode.SPECIAL_DAYS -> specialDays
    AtmosphereMode.ALWAYS -> always
}

/** OK on a tile keeps that theme on all the time, so from Off or On special days it also switches to Always. */
internal fun atmosphereTileTurnsOnAlways(mode: AtmosphereMode): Boolean = mode != AtmosphereMode.ALWAYS

/** The flat sample surface as the theme's tint shows it: one colour through one colour matrix. */
internal fun atmosphereTintedColor(color: Color, matrix: FloatArray?): Color {
    if (matrix == null || matrix.size != 20) return color
    val r = color.red * 255f
    val g = color.green * 255f
    val b = color.blue * 255f
    val a = color.alpha * 255f
    fun row(i: Int) = (matrix[i] * r + matrix[i + 1] * g + matrix[i + 2] * b + matrix[i + 3] * a + matrix[i + 4])
        .coerceIn(0f, 255f) / 255f
    return Color(row(0), row(5), row(10), row(15))
}

/**
 * Renders [keys] one after the other: each one's material is opened, drawn from and closed before the next one is
 * opened, so no more than one is ever held. A key whose material cannot be opened is reported with null.
 */
internal suspend fun <K, A : Any, R> renderOneAtATime(
    keys: List<K>,
    open: (K) -> A?,
    draw: (K, A) -> R?,
    close: (A) -> Unit,
    done: suspend (K, R?) -> Unit
) {
    for (key in keys) {
        currentCoroutineContext().ensureActive()
        val opened = open(key)
        val result = if (opened == null) null else try {
            draw(key, opened)
        } finally {
            close(opened)
        }
        done(key, result)
    }
}

/** A tile's picture: the theme's pieces caught at one moment, and its tint. Drawn once, never moved. */
internal class AtmosphereTileStill(val pieces: ImageBitmap?, val grade: AtmosGrade?)

private class AtmosphereTileArt(val atlas: Bitmap, val sprites: AtmosSprites, val grade: AtmosGrade?)

private const val TILE_STILL_MAX_WIDTH = 512
private const val TILE_STILL_STEPS = 180
private const val TILE_STILL_STEP_SECONDS = 1f / 30f

/** Like the effect layer's loader, but in software pixels: a hardware bitmap cannot be drawn into a plain bitmap. */
private fun openTileArt(context: Context, theme: AtmosphereTheme, southern: Boolean): AtmosphereTileArt? = runCatching {
    val folder = AtmosMotions.assetFolder(theme, southern)
    fun read(name: String) = context.assets.open("$folder/$name").bufferedReader().use { it.readText() }
    val sprites = AtmosManifest.parse(read("manifest.json"))
    val grade = runCatching { parseAtmosGrade(read("grade.json")) }.getOrNull()
    val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
    val atlas = context.assets.open("$folder/atlas.webp").use { BitmapFactory.decodeStream(it, null, options) }
    atlas?.let { AtmosphereTileArt(it, sprites, grade) }
}.getOrNull()

private fun drawTileStill(theme: AtmosphereTheme, art: AtmosphereTileArt, southern: Boolean, width: Int, height: Int): AtmosphereTileStill {
    val pieces = runCatching {
        val newYear = theme == AtmosphereTheme.NEW_YEAR
        val motion = AtmosMotions.create(
            theme, AtmosTier.PERFORMANCE, art.sprites, theme.ordinal + 1, lessFlashing = true,
            phase = if (newYear) AtmospherePhase.NEW_YEAR_COUNTDOWN else AtmospherePhase.NORMAL,
            strong = newYear, southern = southern
        ) ?: return@runCatching null
        val mood = if (newYear && "strong" in motion.moodNames) "strong" else motion.moodNames.firstOrNull { it != "strong" }
        mood?.let { motion.setMood(it, 0f) }
        motion.env.home = true
        motion.env.master = 1f
        motion.env.amount = AtmosphereResolver.density(AtmosphereAmount.NORMAL)
        repeat(TILE_STILL_STEPS) { motion.step(TILE_STILL_STEP_SECONDS) }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val sink = AtmosCanvasSink(art.atlas)
        sink.canvas = android.graphics.Canvas(bitmap)
        sink.pixelsPerDp = width / STAGE_W
        try {
            motion.draw(sink)
        } catch (failed: Throwable) {
            bitmap.recycle()
            throw failed
        }
        sink.canvas = null
        bitmap.asImageBitmap()
    }.getOrNull()
    return AtmosphereTileStill(pieces, art.grade)
}

/**
 * Each tile's still, rendered in the background once per visit to the page, [first] first. One theme's artwork is
 * open at a time and let go straight after; only the small stills stay, and they go with the page.
 */
@Composable
internal fun rememberAtmosphereTileStills(
    first: AtmosphereTheme,
    southern: Boolean,
    widthPx: Int
): Map<AtmosphereTheme, State<AtmosphereTileStill?>> {
    val context = LocalContext.current.applicationContext
    val stills = remember(southern, widthPx) {
        AtmosphereTheme.entries.associateWith { mutableStateOf<AtmosphereTileStill?>(null) }
    }
    val start = remember(southern, widthPx) { first }
    LaunchedEffect(stills) {
        if (widthPx <= 0) return@LaunchedEffect
        val width = widthPx.coerceAtMost(TILE_STILL_MAX_WIDTH)
        val height = width * 9 / 16
        withContext(Dispatchers.Default) {
            renderOneAtATime(
                keys = listOf(start) + (AtmosphereTileOrder - start),
                open = { openTileArt(context, it, southern) },
                draw = { theme, art -> drawTileStill(theme, art, southern, width, height) },
                close = { it.atlas.recycle() }
            ) { theme, still ->
                if (still != null) withContext(Dispatchers.Main) { stills.getValue(theme).value = still }
            }
        }
    }
    return stills
}

/** One theme in the row: its still over a small plain Home in its tint, its name and when it comes. */
@Composable
internal fun AtmosphereThemeTile(
    theme: AtmosphereTheme,
    still: State<AtmosphereTileStill?>,
    chosen: Boolean,
    width: Dp,
    onClick: () -> Unit,
    onFocused: () -> Unit,
    modifier: Modifier = Modifier
) {
    var focused by remember { mutableStateOf(false) }
    val title = stringResource(theme.titleRes())
    val shape = settingsItemShape()
    Card(
        onClick = onClick,
        modifier = modifier
            .width(width)
            .settingsItemFocus(focused)
            .onFocusChanged {
                if (focused != it.isFocused) {
                    focused = it.isFocused
                    if (it.isFocused) onFocused()
                }
            },
        colors = CardDefaults.colors(
            containerColor = settingsItemColor(NuvioTheme.colors.Background),
            focusedContainerColor = if (isV2Settings()) settingsFocusFillColor() else NuvioTheme.colors.Background
        ),
        border = CardDefaults.border(
            border = Border.None,
            focusedBorder = if (isV2Settings()) Border.None else Border(
                border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs),
                shape = shape
            )
        ),
        shape = CardDefaults.shape(shape),
        scale = CardDefaults.scale(focusedScale = 1f, pressedScale = 1f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clearAndSetSemantics {
                    contentDescription = title
                    role = Role.RadioButton
                    selected = chosen
                }
                .padding(NuvioTheme.spacing.sm),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xxs)
        ) {
            Box {
                AtmosphereTilePicture(still.value, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                if (chosen) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(NuvioTheme.spacing.xs)
                            .size(NuvioTheme.spacing.lg)
                            .background(NuvioTheme.colors.Secondary, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = null,
                            tint = NuvioTheme.colors.OnSecondary,
                            modifier = Modifier.fillMaxSize().padding(NuvioTheme.spacing.xxs)
                        )
                    }
                }
            }
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = if (focused || chosen) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = stringResource(theme.whenRes() ?: R.string.atmosphere_group_any_time),
                style = MaterialTheme.typography.labelSmall,
                color = NuvioTheme.colors.TextTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun AtmosphereTilePicture(still: AtmosphereTileStill?, modifier: Modifier) {
    val colors = NuvioTheme.colors
    val dark = LocalV2Appearance.current?.visualStyle == VisualStyle.PURE_LIQUID_DARK
    val grade = still?.grade
    val picture = remember(grade, dark, colors.Background, colors.TextPrimary) {
        atmosphereTintedColor(
            lerp(colors.Background, colors.TextPrimary, SAMPLE_PICTURE_LIGHTNESS),
            if (dark) grade?.pureLiquidDark else grade?.cinematicGlass
        )
    }
    val ground = colors.Background
    val ink = colors.TextPrimary
    val ring = NuvioTheme.focusRing.brush()
    val ringWidth = NuvioTheme.strokes.focus
    val cardRadius = NuvioTheme.radii.md
    val barRadius = NuvioTheme.radii.sm
    val edge = NuvioTheme.spacing.screen.horizontal
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val screenWidth = LocalWindowInfo.current.containerSize.width.coerceAtLeast(1)
    Canvas(modifier.clip(RoundedCornerShape(NuvioTheme.radii.sm))) {
        val miniature = size.width / screenWidth
        drawRect(picture)
        drawSampleFades(ground, rtl)
        still?.pieces?.let { pieces ->
            if (rtl) {
                scale(-1f, 1f) { drawStill(pieces) }
            } else {
                drawStill(pieces)
            }
        }
        drawSampleHome(
            ink = ink,
            ring = ring,
            ringWidth = ringWidth.toPx() * miniature,
            cardRadius = cardRadius.toPx() * miniature,
            barRadius = barRadius.toPx() * miniature,
            start = edge.toPx() * miniature,
            rtl = rtl
        )
    }
}

private fun DrawScope.drawStill(pieces: ImageBitmap) = drawImage(
    image = pieces,
    srcSize = IntSize(pieces.width, pieces.height),
    dstSize = IntSize(size.width.toInt(), size.height.toInt())
)

internal const val SAMPLE_PICTURE_LIGHTNESS = 0.22f

/** The fades Home lays over its backdrop: the text side, then the rows at the bottom. */
internal fun DrawScope.drawSampleFades(ground: Color, rtl: Boolean) {
    val textSide = listOf(ground.copy(alpha = 0.7f), Color.Transparent)
    drawRect(
        Brush.horizontalGradient(
            if (rtl) textSide.reversed() else textSide,
            startX = if (rtl) size.width * 0.4f else 0f,
            endX = if (rtl) size.width else size.width * 0.6f
        )
    )
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, ground.copy(alpha = 0.85f)), startY = size.height * 0.45f))
}

/** The plain sample Home: title bars on the text side and two rows of cards, the first one focused. */
internal fun DrawScope.drawSampleHome(
    ink: Color,
    ring: Brush,
    ringWidth: Float,
    cardRadius: Float,
    barRadius: Float,
    start: Float,
    rtl: Boolean
) {
    val bar = CornerRadius(barRadius)
    val card = CornerRadius(cardRadius)
    fun block(x: Float, y: Float, w: Float, h: Float, alpha: Float, radius: CornerRadius) = drawRoundRect(
        color = ink.copy(alpha = alpha),
        topLeft = Offset(if (rtl) size.width - x - w else x, y),
        size = Size(w, h),
        cornerRadius = radius
    )
    block(start, size.height * 0.27f, size.width * 0.19f, size.height * 0.022f, 0.55f, bar)
    block(start, size.height * 0.315f, size.width * 0.33f, size.height * 0.042f, 0.9f, bar)
    block(start, size.height * 0.385f, size.width * 0.25f, size.height * 0.016f, 0.35f, bar)
    block(start, size.height * 0.413f, size.width * 0.22f, size.height * 0.016f, 0.25f, bar)
    val cardWidth = size.width * 0.15f
    val cardHeight = cardWidth * 9f / 16f
    val step = cardWidth + size.width * 0.014f
    repeat(6) { block(start + it * step, size.height * 0.58f, cardWidth, cardHeight, if (it == 0) 0.3f else 0.16f, card) }
    repeat(6) { block(start + it * step, size.height * 0.8f, cardWidth, cardHeight, 0.1f, card) }
    drawRoundRect(
        brush = ring,
        topLeft = Offset(if (rtl) size.width - start - cardWidth else start, size.height * 0.58f),
        size = Size(cardWidth, cardHeight),
        cornerRadius = card,
        style = Stroke(ringWidth)
    )
}
