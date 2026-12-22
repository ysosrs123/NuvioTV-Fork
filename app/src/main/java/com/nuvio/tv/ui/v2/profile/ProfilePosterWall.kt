package com.nuvio.tv.ui.v2.profile

import android.content.Context
import androidx.core.content.edit
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import com.nuvio.tv.ui.v2.components.ArcLook
import com.nuvio.tv.ui.v2.components.arcLook
import com.nuvio.tv.ui.v2.components.arcPageColor
import com.nuvio.tv.ui.v2.quality.LocalVisualQuality
import com.nuvio.tv.ui.v2.quality.VisualQualityTier
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import org.json.JSONArray

internal val WallNavy = Color(0xFF040B14)
internal const val PURE_BLACK_TILES = .85f

/** Where the wall's tiles sit, shared by the wall and the settings glass still so the two never drift apart. */
internal object PosterWallGeometry {
    const val COLUMNS = 8
    const val ROWS = 3
    const val TILES_ACROSS = 7
    const val GAP_X_DP = 12f
    const val GAP_Y_DP = 14f
    const val EVEN_OFFSET_DP = -75f
    const val ODD_OFFSET_DP = -15f
    const val ROTATION = -7f
    const val SCALE = 1.2f
    const val CORNER_DP = 9f
    const val PAGE_ALPHA = .60f
    const val ALPHA = .72f
    const val TILE_FILL = 0xFF142332.toInt()

    /** Each tile's rectangle in page pixels before the wall's turn and zoom, column by column; right-to-left starts at the right. */
    fun tiles(widthPx: Float, density: Float, rtl: Boolean): List<Rect> {
        val tile = widthPx / TILES_ACROSS
        val tall = tile * 1.5f
        return (0 until COLUMNS).flatMap { column ->
            val start = column * (tile + GAP_X_DP * density)
            val left = if (rtl) widthPx - start - tile else start
            val top = (if (column % 2 == 0) EVEN_OFFSET_DP else ODD_OFFSET_DP) * density
            (0 until ROWS).map { row ->
                val y = top + row * (tall + GAP_Y_DP * density)
                Rect(left, y, left + tile, y + tall)
            }
        }
    }

    fun posterAt(posters: List<String>, column: Int, row: Int): String? =
        posters.getOrNull((column * ROWS + row) % posters.size.coerceAtLeast(1))
}

/** A bounded device-local artwork snapshot. No account state and no additional network fetches. */
object ProfilePosterWall {
    private const val File = "v2_profile_poster_wall"
    fun rememberPosters(context: Context, urls: List<String>, profileId: Int? = null) {
        val bounded = urls.filter(String::isNotBlank).distinct().take(24)
        if (bounded.isEmpty()) return
        val encoded = JSONArray(bounded).toString()
        val prefs = context.getSharedPreferences(File, Context.MODE_PRIVATE)
        val key = profileId?.let { "posters_$it" } ?: "posters"
        if (prefs.getString(key, null) != encoded) prefs.edit { putString(key, encoded) }
    }
    fun clear(context: Context, profileId: Int? = null) {
        context.getSharedPreferences(File, Context.MODE_PRIVATE).edit {
            if (profileId == null) clear() else remove("posters_$profileId")
        }
    }
    fun posters(context: Context, profileId: Int? = null): List<String> = runCatching {
        val list = JSONArray(context.getSharedPreferences(File, Context.MODE_PRIVATE).getString(profileId?.let { "posters_$it" } ?: "posters", "[]"))
        (0 until minOf(list.length(), 24)).map { list.getString(it) }
    }.getOrDefault(emptyList())
}

@Composable
fun ProfilePosterWallBackground(pageBackground: Boolean = false, profilePosters: List<String>? = null, showTiles: Boolean = true,
    pictureFilter: (() -> ColorFilter?)? = null, onDecodeWidth: ((Int) -> Unit)? = null,
    onTilesSettled: ((List<String>) -> Unit)? = null,
    /** False where the page paints the wall's vignette itself, baked with its own shades. */
    drawShade: Boolean = true) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val decodeLimit = when (LocalVisualQuality.current.tier) {
        VisualQualityTier.PERFORMANCE -> 180
        VisualQualityTier.ENHANCED -> 270
        VisualQualityTier.MAXIMUM -> 360
    }
    val posters = profilePosters ?: remember(context) { ProfilePosterWall.posters(context) }
    val filterPaint = remember { Paint() }
    // Cache-only tiles: a profile with nothing on this box would otherwise show a wall of empty grey cards.
    val tileLoaded = remember(posters) { mutableStateOf(false) }
    val base = arcPageColor(WallNavy)
    val dimmer = if (arcLook() == ArcLook.PURE_BLACK) PURE_BLACK_TILES else 1f
    // The rotated, overscanned tiles must not escape the shaded canvas when the
    // page slides aside for navigation. Otherwise a bright strip leaks beside it.
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().background(base)) {
        val tileWidth = maxWidth / PosterWallGeometry.TILES_ACROSS
        val decodeWidth = with(density) { posterWallDecodeWidth(tileWidth.toPx(), decodeLimit) }
        if (onDecodeWidth != null) SideEffect { onDecodeWidth(decodeWidth) }
        val tilesSettled by rememberUpdatedState(onTilesSettled)
        val tileDone = remember(posters, decodeWidth) {
            var done = 0
            val onDone: () -> Unit = { if (++done == ProfileWallWarm.WALL_TILES) tilesSettled?.invoke(posters) }
            onDone
        }
        if (showTiles && posters.isNotEmpty()) Row(Modifier.fillMaxSize().graphicsLayer {
                rotationZ = PosterWallGeometry.ROTATION; scaleX = PosterWallGeometry.SCALE; scaleY = PosterWallGeometry.SCALE
                alpha = if (!tileLoaded.value) 0f else (if (pageBackground) PosterWallGeometry.PAGE_ALPHA else PosterWallGeometry.ALPHA) * dimmer
                // Cached while tinted: the tint pass then runs when a tile or the tint changes, not every frame.
                if (pictureFilter != null) compositingStrategy = CompositingStrategy.Offscreen
            }.then(if (pictureFilter == null) Modifier else Modifier.drawWithContent {
                val filter = pictureFilter()
                if (filter == null) drawContent() else drawIntoCanvas { canvas ->
                    filterPaint.colorFilter = filter
                    canvas.saveLayer(Rect(Offset.Zero, size), filterPaint)
                    drawContent()
                    canvas.restore()
                }
            }),
            horizontalArrangement = Arrangement.spacedBy(PosterWallGeometry.GAP_X_DP.dp)) {
            repeat(PosterWallGeometry.COLUMNS) { column ->
                Column(Modifier.width(tileWidth).offset(y = (if (column % 2 == 0) PosterWallGeometry.EVEN_OFFSET_DP else PosterWallGeometry.ODD_OFFSET_DP).dp),
                    verticalArrangement = Arrangement.spacedBy(PosterWallGeometry.GAP_Y_DP.dp)) {
                    repeat(PosterWallGeometry.ROWS) { row ->
                        val url = PosterWallGeometry.posterAt(posters, column, row)
                        val request = remember(context, url, decodeWidth) { url?.let {
                            posterWallRequest(context, it, decodeWidth, keyed = profilePosters != null).build()
                        } }
                        AsyncImage(request, contentDescription = null, contentScale = ContentScale.Crop,
                            onSuccess = { tileLoaded.value = true; tileDone() },
                            onError = { tileDone() },
                            modifier = Modifier.width(tileWidth).height(tileWidth * 1.5f)
                                .clip(RoundedCornerShape(PosterWallGeometry.CORNER_DP.dp)).background(Color(PosterWallGeometry.TILE_FILL)))
                    }
                }
            }
        }
        if (drawShade) Box(Modifier.fillMaxSize().drawWithCache {
            val center = Brush.radialGradient(posterWallCentre(base, pageBackground),
                center = Offset(size.width * .5f, size.height * .48f), radius = size.width * .65f)
            val edges = Brush.verticalGradient(posterWallEdges(base, pageBackground))
            onDrawBehind { drawRect(center); drawRect(edges) }
        })
    }
}

internal fun posterWallCentre(base: Color, pageBackground: Boolean): List<Color> {
    fun shade(alpha: Int) = base.copy(alpha = alpha / 255f)
    return if (pageBackground) listOf(shade(0x88), shade(0x70), shade(0x98)) else listOf(shade(0xE0), shade(0xA0), shade(0x40))
}

internal fun posterWallEdges(base: Color, pageBackground: Boolean): List<Color> {
    fun shade(alpha: Int) = base.copy(alpha = alpha / 255f)
    return if (pageBackground) listOf(shade(0x60), Color.Transparent, shade(0xA0)) else listOf(shade(0x60), Color.Transparent, shade(0xBF))
}
