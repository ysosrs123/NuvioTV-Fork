package com.nuvio.tv.ui.v2.appearance

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import coil3.imageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import com.nuvio.tv.domain.model.SettingsBackground
import com.nuvio.tv.ui.v2.components.ArcLook
import com.nuvio.tv.ui.v2.components.BackdropStill
import com.nuvio.tv.ui.v2.components.LocalGlassVideoSmoke
import com.nuvio.tv.ui.v2.components.StillBake
import com.nuvio.tv.ui.v2.components.arcLook
import com.nuvio.tv.ui.v2.components.arcPageColor
import com.nuvio.tv.ui.v2.profile.PURE_BLACK_TILES
import com.nuvio.tv.ui.v2.profile.PosterWallGeometry
import com.nuvio.tv.ui.v2.profile.ProfilePosterWall
import com.nuvio.tv.ui.v2.profile.WallNavy
import com.nuvio.tv.ui.v2.profile.posterWallCentre
import com.nuvio.tv.ui.v2.profile.posterWallEdges
import com.nuvio.tv.ui.v2.quality.LocalGlassTokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Makes the blurred still of a page's background for its glass, again whenever what the page shows changes. */
internal class GlassStillBaker(private val target: MutableState<BackdropStill?>, private val rim: Boolean = false) {
    private var mine: BackdropStill? = null
    private var pageWidth by mutableStateOf(0)
    private var pageHeight by mutableStateOf(0)
    private var originX by mutableStateOf(0f)
    private var originY by mutableStateOf(0f)
    private var settledPosters by mutableStateOf<List<String>?>(null)

    val tracking: Modifier = Modifier.onGloballyPositioned {
        val p = it.positionOnScreen()
        if (pageWidth != it.size.width) pageWidth = it.size.width
        if (pageHeight != it.size.height) pageHeight = it.size.height
        if (originX != p.x) originX = p.x
        if (originY != p.y) originY = p.y
    }

    fun postersSettled(posters: List<String>) {
        if (settledPosters != posters) settledPosters = posters
    }

    @Composable
    fun Bake(
        artworkUrl: String?,
        background: SettingsBackground,
        base: Color,
        ambience: Color?,
        ambienceAlpha: Float,
        shade: List<Color>,
        clearGlass: Boolean,
        rich: Boolean
    ) {
        val context = LocalContext.current
        val density = LocalDensity.current.density
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        val look = arcLook()
        val tokens = LocalGlassTokens.current
        val playback = LocalResolvedAppearance.current?.playbackActive == true
        val smoke = LocalGlassVideoSmoke.current != null
        val family = com.nuvio.tv.ui.v2.components.GlassFamily
        val eligible = if (rim) !playback && !smoke else StillBake.eligible(look, tokens.liveBlur, android.os.Build.VERSION.SDK_INT, playback, smoke, StillBake.switchedOff, family.on)
        val wallBase = arcPageColor(WallNavy)
        val posters = if (background == SettingsBackground.POSTERS) settledPosters else emptyList()
        val key = if (!eligible || pageWidth <= 0 || pageHeight <= 0 || posters == null) null else StillBake.Key(
            artworkUrl = artworkUrl,
            background = background.name,
            posters = posters,
            look = look,
            clearGlass = clearGlass,
            accent = ambience?.toArgb() ?: 0,
            pageWidth = pageWidth,
            pageHeight = pageHeight,
            density = density,
            blurDp = family.blurDp(tokens.liveBlur, tokens.blurRadiusDp),
            noise = if (clearGlass) 0f else family.noise(tokens.liveBlur, tokens.noise),
            rich = rich
        )
        DisposableEffect(Unit) {
            val trim: (Int) -> Unit = { StillBake.trim() }
            com.nuvio.tv.core.player.MemoryPressure.addListener(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW, trim)
            onDispose {
                com.nuvio.tv.core.player.MemoryPressure.removeListener(trim)
                show(null)
            }
        }
        LaunchedEffect(key, originX, originY) {
            if (key == null) {
                show(null)
                return@LaunchedEffect
            }
            StillBake.cached(key)?.takeIf { it.originX == originX && it.originY == originY }?.let {
                show(it)
                return@LaunchedEffect
            }
            try {
                val art = artworkUrl?.let { load(context, it, 480, 270) }
                val dimmer = if (look == ArcLook.PURE_BLACK) PURE_BLACK_TILES else 1f
                val wall = if (background == SettingsBackground.POSTERS && !posters.isNullOrEmpty()) {
                    val tiles = PosterWallGeometry.tiles(pageWidth.toFloat(), density, rtl)
                    val pictures = (0 until PosterWallGeometry.COLUMNS).flatMap { column ->
                        (0 until PosterWallGeometry.ROWS).map { row -> PosterWallGeometry.posterAt(posters.orEmpty(), column, row) }
                    }.let { urls -> urls.filterNotNull().distinct().associateWith { load(context, it, 120, 180, cacheOnly = true) }.let { got -> urls.map { url -> url?.let { got[it] } } } }
                    StillBake.Wall(
                        base = wallBase.toArgb(),
                        tiles = tiles,
                        pictures = pictures,
                        rotation = PosterWallGeometry.ROTATION,
                        scale = PosterWallGeometry.SCALE,
                        alpha = if (pictures.any { it != null }) PosterWallGeometry.PAGE_ALPHA * dimmer else 0f,
                        cornerPx = PosterWallGeometry.CORNER_DP * density,
                        tileFill = PosterWallGeometry.TILE_FILL,
                        centre = posterWallCentre(wallBase, true).map { it.toArgb() }.toIntArray(),
                        edges = posterWallEdges(wallBase, true).map { it.toArgb() }.toIntArray()
                    )
                } else null
                val scene = StillBake.Scene(
                    base = base.toArgb(),
                    wall = wall,
                    artwork = art,
                    artworkAlpha = .82f,
                    ambience = ambience?.toArgb(),
                    ambienceAlpha = ambienceAlpha,
                    shade = shade.map { it.toArgb() }.toIntArray()
                )
                val made = withContext(Dispatchers.Default) {
                    if (rim) com.nuvio.tv.ui.v2.components.PanelRim.warmUp()
                    StillBake.bake(key, scene, originX, originY)
                }
                show(made)
            } catch (e: CancellationException) {
                throw e
            } catch (failure: Throwable) {
                android.util.Log.w("ArcGlassStill", "still not made, live blur kept", failure)
                show(null)
            }
        }
    }

    /** A page that leaves clears only its own still: the next page may have set one already. */
    private fun show(still: BackdropStill?) {
        if (still != null || target.value === mine) target.value = still
        mine = still
    }

    private suspend fun load(context: android.content.Context, url: String, w: Int, h: Int, cacheOnly: Boolean = false): Bitmap? =
        runCatching {
            context.imageLoader.execute(
                ImageRequest.Builder(context).data(url).size(w, h).allowHardware(false)
                    .memoryCachePolicy(CachePolicy.DISABLED)
                    .diskCachePolicy(if (cacheOnly) CachePolicy.READ_ONLY else CachePolicy.ENABLED)
                    .apply { if (cacheOnly) networkCachePolicy(CachePolicy.DISABLED) }
                    .build()
            ).image?.toBitmap()
        }.getOrNull()
}

@Composable
internal fun rememberGlassStillBaker(target: MutableState<BackdropStill?>, rim: Boolean = false): GlassStillBaker =
    remember(target, rim) { GlassStillBaker(target, rim) }
