package com.nuvio.tv.ui.v2.appearance

import android.content.Context
import androidx.core.graphics.get
import androidx.compose.animation.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import coil3.BitmapImage
import coil3.imageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import com.nuvio.tv.domain.model.AccentMode
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.v2.components.V2Motion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collectLatest

data class ArtworkReference(val contentId: String, val imageUrl: String)

@Stable
class ArtworkAccentState(val color: State<Color>) {
    var artwork by mutableStateOf<ArtworkReference?>(null)
        private set
    /** Colours already decoded, so a page can show one at once. Main thread only. */
    internal val decoded = object : LinkedHashMap<ArtworkReference, Color>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ArtworkReference, Color>?): Boolean = size > 256
    }
    var imageGeneration by mutableIntStateOf(0)
        private set
    fun select(contentId: String, imageUrl: String?) {
        artwork = imageUrl?.takeIf(String::isNotBlank)?.let { ArtworkReference(contentId, it) }
    }
    fun imageLoaded(imageUrl: String?) {
        if (imageUrl != null && imageUrl == artwork?.imageUrl) imageGeneration++
    }
    private var holds by mutableIntStateOf(0)
    /** Whether a page with a film or show of its own is up. Elsewhere the last title's colour is not shown. */
    val titleShown: Boolean by derivedStateOf { holds > 0 }
    fun hold() { holds++ }
    fun release() { holds-- }
    /** The title's colour; null on pages without a title. */
    fun shownColor(): Color? = if (titleShown) color.value else null
    /** What is left of the title's colour in the menus while it fades out after leaving a title. */
    internal var leftOver by mutableFloatStateOf(0f)
    fun menuWeight(): Float = if (titleShown) 1f else leftOver
    /** The menus' accent. Read it while drawing only. */
    fun menuAccent(theme: Color): Color {
        val weight = menuWeight()
        return if (weight <= 0f) theme else lerp(theme, color.value, weight)
    }
}

/** The artwork's colour for the menus, when "Follow the artwork" is on. */
@Composable
internal fun menuArtworkAccent(): ArtworkAccentState? =
    LocalArtworkAccent.current.takeIf { LocalV2Appearance.current?.accentMode == AccentMode.ADAPTIVE_ARTWORK }

val LocalArtworkAccent = staticCompositionLocalOf<ArtworkAccentState?> { null }

@Composable
fun rememberArtworkAccent(): ArtworkAccentState {
    val context = LocalContext.current
    val fallback = NuvioTheme.colors.Secondary
    val appearance = LocalV2Appearance.current
    // The clear glass focus edge takes its colour from the artwork too.
    val enabled = appearance != null && (appearance.accentMode == AccentMode.ADAPTIVE_ARTWORK ||
        (com.nuvio.tv.ui.v2.components.isClearGlassTheme(NuvioTheme.currentTheme, appearance.visualStyle, appearance.glassPreset) &&
            appearance.focusStyle != com.nuvio.tv.domain.model.FocusStyle.OUTLINE))
    val color = remember { Animatable(fallback) }
    val state = remember { ArtworkAccentState(color.asState()) }
    LaunchedEffect(state) {
        snapshotFlow { state.titleShown }.collectLatest { shown ->
            if (shown) state.leftOver = 1f
            else if (state.leftOver > 0f) animate(state.leftOver, 0f, animationSpec = tween(V2Motion.BackdropCrossfadeMs)) { value, _ ->
                state.leftOver = value
            }
        }
    }
    LaunchedEffect(enabled, fallback) {
        // Selection and every animated frame stay outside the Activity's composition reads.
        snapshotFlow { state.artwork to state.imageGeneration }.collectLatest { (artwork, _) ->
            val resolved = if (!enabled || artwork == null) fallback else {
                delay(V2Motion.BackdropDebounceMs)
                state.decoded[artwork] ?: resolveCachedArtworkAccent(context, artwork.imageUrl)?.also { state.decoded[artwork] = it } ?: fallback
            }
            color.animateTo(resolved, tween(V2Motion.BackdropCrossfadeMs))
        }
    }
    return state
}

@Composable
fun HoldArtworkAccent() {
    val state = LocalArtworkAccent.current ?: return
    DisposableEffect(state) {
        state.hold()
        onDispose { state.release() }
    }
}

@Composable
fun ObserveArtworkAccent(contentId: String?, imageUrl: String?) {
    HoldArtworkAccent()
    val state = LocalArtworkAccent.current
    LaunchedEffect(contentId, imageUrl, state) {
        state?.select(contentId.orEmpty(), imageUrl)
    }
}

/** A small software decode from Coil's existing caches; never a second artwork network fetch. */
internal suspend fun resolveCachedArtworkAccent(context: Context, url: String): Color? = withContext(Dispatchers.IO) {
    val result = try {
        context.imageLoader.execute(ImageRequest.Builder(context).data(url).diskCacheKey(url).size(48, 48).allowHardware(false)
            .memoryCachePolicy(CachePolicy.ENABLED).diskCachePolicy(CachePolicy.READ_ONLY)
            .networkCachePolicy(CachePolicy.DISABLED).build())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) { null }
    val bitmap = ((result as? SuccessResult)?.image as? BitmapImage)?.bitmap ?: return@withContext null
    // A compatible cache hit can return a larger bitmap than the requested decode.
    // Keep sampling/allocation bounded even then; do not copy a full hero bitmap.
    val width = minOf(48, bitmap.width)
    val height = minOf(48, bitmap.height)
    val pixels = IntArray(width * height) { index ->
        bitmap[(index % width) * bitmap.width / width, (index / width) * bitmap.height / height]
    }
    sampleArtworkAccent(pixels)
}

/** Dominant saturated hue buckets avoid muddy averaging and reject near-black/white artwork. */
internal fun sampleArtworkAccent(pixels: IntArray): Color? {
    val weight = FloatArray(12)
    val red = FloatArray(12)
    val green = FloatArray(12)
    val blue = FloatArray(12)
    for (pixel in pixels) {
        if ((pixel ushr 24) < 128) continue
        val r = ((pixel ushr 16) and 255) / 255f
        val g = ((pixel ushr 8) and 255) / 255f
        val b = (pixel and 255) / 255f
        val high = maxOf(r, g, b)
        val low = minOf(r, g, b)
        val delta = high - low
        if (high < 0.12f || delta < 0.08f || high == 0f) continue
        val saturation = delta / high
        if (saturation < 0.18f) continue
        val hue = ((when (high) {
            r -> (g - b) / delta
            g -> 2f + (b - r) / delta
            else -> 4f + (r - g) / delta
        } * 60f) + 360f) % 360f
        val bucket = (hue / 30f).toInt().coerceIn(0, 11)
        val w = saturation * saturation * high
        weight[bucket] += w
        red[bucket] += r * w; green[bucket] += g * w; blue[bucket] += b * w
    }
    val bucket = weight.indices.maxByOrNull { weight[it] } ?: return null
    if (weight[bucket] == 0f) return null
    var color = Color(red[bucket] / weight[bucket], green[bucket] / weight[bucket], blue[bucket] / weight[bucket])
    while (color.luminance() < 0.24f) color = lerp(color, Color.White, 0.08f)
    while (color.luminance() > 0.65f) color = lerp(color, Color.Black, 0.08f)
    return color
}
