package com.nuvio.tv.ui.v2.components

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.runtime.State
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.unit.IntSize
import com.nuvio.tv.ui.components.SoftStill
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** The page under the settings glass, blurred once: [pxPerStillPx] page pixels per still pixel, page corner on screen at [originX], [originY]. */
class BackdropStill(
    val bitmap: ImageBitmap,
    val pxPerStillPx: Float,
    val originX: Float,
    val originY: Float,
    val noise: Float,
    val madeAt: Long = 0L
)

/** One glass family on every box: boxes without live blur get the same still under their cards and pop-ups. */
object GlassFamily {
    /** Off: on a Fire TV Stick the cards cost a scrolling page about two refreshes a frame. */
    const val ENABLED = false
    /** The blur and grain of the still where there is no live blur to copy them from: Enhanced's. */
    const val STILL_BLUR_DP = 16f
    const val STILL_NOISE = .015f
    /** Keeps a pop-up as solid as today until the page behind it has softened. */
    const val MODAL_UNDERLAY = .92f
    internal val ModalUnderlay = androidx.compose.ui.graphics.SolidColor(androidx.compose.ui.graphics.Color(0xFF121317))

    /** `adb shell setprop debug.arc.glassfamily 1` turns it on, for measuring on a box. */
    val on: Boolean by lazy {
        ENABLED || runCatching {
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                .invoke(null, "debug.arc.glassfamily") as? String
        }.getOrNull() == "1"
    }

    fun blurDp(liveBlur: Boolean, liveBlurDp: Float): Float = if (liveBlur) liveBlurDp else STILL_BLUR_DP
    fun noise(liveBlur: Boolean, liveNoise: Float): Float = if (liveBlur) liveNoise else STILL_NOISE
}

/** Set by a page whose background stands still (Settings); the glass on it draws from the still instead of blurring per frame. */
val LocalStillBackdrop = staticCompositionLocalOf<State<BackdropStill?>?> { null }

object StillBake {
    const val PX_PER_DP = .67f
    const val MAX_WIDTH = 640
    private const val NOISE_PX = 64
    private const val LOG = "ArcGlassStill"

    /** Everything the still is made from: when any of it changes, the still is made again. */
    data class Key(
        val artworkUrl: String?,
        val background: String,
        val posters: List<String>,
        val look: ArcLook,
        val clearGlass: Boolean,
        val accent: Int,
        val pageWidth: Int,
        val pageHeight: Int,
        val density: Float,
        val blurDp: Float,
        val noise: Float,
        val rich: Boolean
    )

    /** Whether the still also replaces the live blur where a box has it; without live blur [GlassFamily] decides. */
    const val OVER_LIVE_BLUR = false

    /**
     * Only the two glass looks, outside playback and without moving smoke: in place of the live blur on Android 12 and
     * up with [overLiveBlur], and with [family] on every other box.
     */
    fun eligible(
        look: ArcLook, liveBlur: Boolean, sdk: Int, playback: Boolean, smoke: Boolean, switchedOff: Boolean,
        family: Boolean = false, overLiveBlur: Boolean = this.overLiveBlur
    ): Boolean = look.isGlass && !playback && !smoke && !switchedOff &&
        ((overLiveBlur && liveBlur && sdk >= android.os.Build.VERSION_CODES.S) || (family && !liveBlur))

    /** For comparing on a box: `adb shell setprop debug.arc.glassstill 1` puts the still over the live blur too, 0 takes it off everywhere. */
    private val property: String? by lazy {
        runCatching {
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                .invoke(null, "debug.arc.glassstill") as? String
        }.getOrNull()
    }
    val switchedOff: Boolean get() = property == "0"
    val overLiveBlur: Boolean get() = OVER_LIVE_BLUR || property == "1"

    fun size(widthDp: Float, heightDp: Float): IntSize {
        if (widthDp <= 0f || heightDp <= 0f) return IntSize(1, 1)
        val w = (widthDp * PX_PER_DP).roundToInt().coerceIn(1, MAX_WIDTH)
        return IntSize(w, (w * heightDp / widthDp).roundToInt().coerceAtLeast(1))
    }

    /** The live blur's spread in still pixels: Android turns a blur radius r into sigma 0.57735 r + 0.5. */
    fun sigma(blurDp: Float): Float = 0.57735f * blurDp * PX_PER_DP + .5f

    /** Three box passes of radius b spread as sqrt(b(b+1)); the b nearest the live blur. */
    fun boxRadius(blurDp: Float): Int {
        val s = sigma(blurDp)
        return ((-1f + sqrt(1f + 4f * s * s)) / 2f).roundToInt().coerceAtLeast(1)
    }

    fun boxSigma(b: Int): Float = sqrt(b * (b + 1f))

    /** Still pixels onto a card: scale, then the shift from the card's corner to the page's corner. Screen positions, so the same in right-to-left. */
    fun mapping(pxPerStillPx: Float, originX: Float, originY: Float, cardX: Float, cardY: Float): FloatArray =
        floatArrayOf(pxPerStillPx, originX - cardX, originY - cardY)

    private val cache = object : LinkedHashMap<Key, BackdropStill>(4, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, BackdropStill>?) = size > 2
    }

    fun cached(key: Key): BackdropStill? = synchronized(cache) { cache[key] }

    fun trim() = synchronized(cache) { cache.clear() }

    /** The page as V2Atmosphere draws it, in page pixels. */
    class Scene(
        val base: Int,
        val wall: Wall?,
        val artwork: Bitmap?,
        val artworkAlpha: Float,
        val ambience: Int?,
        val ambienceAlpha: Float,
        val shade: IntArray
    )

    class Wall(
        val base: Int,
        val tiles: List<androidx.compose.ui.geometry.Rect>,
        val pictures: List<Bitmap?>,
        val rotation: Float,
        val scale: Float,
        val alpha: Float,
        val cornerPx: Float,
        val tileFill: Int,
        val centre: IntArray,
        val edges: IntArray
    )

    /** Paints [scene] at still size and blurs it. Runs off the main thread. */
    fun bake(key: Key, scene: Scene, originX: Float, originY: Float): BackdropStill {
        val started = android.os.SystemClock.uptimeMillis()
        val size = size(key.pageWidth / key.density, key.pageHeight / key.density)
        val bitmap = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val s = size.width / key.pageWidth.toFloat()
        canvas.scale(s, s)
        paint(canvas, key.pageWidth.toFloat(), key.pageHeight.toFloat(), scene)
        val pixels = IntArray(size.width * size.height)
        bitmap.getPixels(pixels, 0, size.width, 0, 0, size.width, size.height)
        val r = boxRadius(key.blurDp)
        var blurred = SoftStill.premultiply(pixels)
        repeat(3) { blurred = SoftStill.boxBlur(blurred, size.width, size.height, r) }
        bitmap.setPixels(SoftStill.unpremultiply(blurred), 0, size.width, 0, 0, size.width, size.height)
        bitmap.prepareToDraw()
        val still = BackdropStill(bitmap.asImageBitmap(), key.pageWidth / size.width.toFloat(), originX, originY, key.noise, android.os.SystemClock.uptimeMillis())
        synchronized(cache) { cache[key] = still }
        android.util.Log.i(LOG, "bake ${size.width}x${size.height} r=$r ms=${android.os.SystemClock.uptimeMillis() - started} key=$key")
        return still
    }

    private fun paint(canvas: Canvas, w: Float, h: Float, scene: Scene) {
        canvas.drawColor(scene.base)
        scene.wall?.let { wall(canvas, w, h, it) }
        scene.artwork?.let { art ->
            val scale = maxOf(w / art.width, h / art.height)
            val dw = art.width * scale
            val dh = art.height * scale
            val p = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = (scene.artworkAlpha * 255).roundToInt() }
            canvas.drawBitmap(art, null, RectF((w - dw) / 2f, (h - dh) / 2f, (w + dw) / 2f, (h + dh) / 2f), p)
        }
        scene.ambience?.let { colour ->
            val a = (scene.ambienceAlpha * 255).roundToInt() shl 24
            val centre = (colour and 0xFFFFFF) or a
            canvas.drawRect(0f, 0f, w, h, Paint().apply {
                shader = RadialGradient(w * .77f, h * .15f, w * .8f, centre, colour and 0xFFFFFF, Shader.TileMode.CLAMP)
            })
        }
        canvas.drawRect(0f, 0f, w, h, Paint().apply {
            shader = LinearGradient(0f, 0f, w, 0f, scene.shade, null, Shader.TileMode.CLAMP)
        })
    }

    private fun wall(canvas: Canvas, w: Float, h: Float, wall: Wall) {
        canvas.drawColor(wall.base)
        canvas.saveLayerAlpha(0f, 0f, w, h, (wall.alpha * 255).roundToInt())
        canvas.save()
        canvas.rotate(wall.rotation, w / 2f, h / 2f)
        canvas.scale(wall.scale, wall.scale, w / 2f, h / 2f)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = wall.tileFill }
        val picture = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val crop = Matrix()
        wall.tiles.forEachIndexed { i, r ->
            val tile = RectF(r.left, r.top, r.right, r.bottom)
            canvas.drawRoundRect(tile, wall.cornerPx, wall.cornerPx, fill)
            val bmp = wall.pictures.getOrNull(i) ?: return@forEachIndexed
            val scale = maxOf(tile.width() / bmp.width, tile.height() / bmp.height)
            crop.setScale(scale, scale)
            crop.postTranslate(tile.centerX() - bmp.width * scale / 2f, tile.centerY() - bmp.height * scale / 2f)
            picture.shader = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(crop) }
            canvas.drawRoundRect(tile, wall.cornerPx, wall.cornerPx, picture)
        }
        canvas.restore()
        canvas.restore()
        canvas.drawRect(0f, 0f, w, h, Paint().apply {
            shader = RadialGradient(w * .5f, h * .48f, w * .65f, wall.centre, null, Shader.TileMode.CLAMP)
        })
        canvas.drawRect(0f, 0f, w, h, Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, h, wall.edges, null, Shader.TileMode.CLAMP)
        })
    }

    /** The grain Haze lays over its blur, as one small tile drawn repeated. */
    internal val noiseTile: Bitmap by lazy {
        val random = java.util.Random(7)
        val px = IntArray(NOISE_PX * NOISE_PX) {
            val v = random.nextInt(256)
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        Bitmap.createBitmap(px, NOISE_PX, NOISE_PX, Bitmap.Config.ARGB_8888)
    }
}

/**
 * Fills the card's outline with its part of [still], then its grain; only this draw is redone when the card moves.
 * With a [bodyAlpha] the patch is shifted so that body reads as thick as the art under the card needs (GlassDensity).
 */
fun Modifier.backdropStill(still: BackdropStill, shape: Shape, bodyAlpha: Float = Float.NaN, shown: State<Float>? = null): Modifier =
    this.then(StillBackdropElement(still, shape, bodyAlpha, shown))

private class StillBackdropElement(val still: BackdropStill, val shape: Shape, val bodyAlpha: Float, val shown: State<Float>?) :
    ModifierNodeElement<StillBackdropNode>() {
    override fun create() = StillBackdropNode(still, shape, bodyAlpha, shown)
    override fun update(node: StillBackdropNode) {
        node.update(still, shape, bodyAlpha, shown)
    }
    override fun hashCode() = ((31 * still.hashCode() + shape.hashCode()) * 31 + bodyAlpha.hashCode()) * 31 + shown.hashCode()
    override fun equals(other: Any?) = other is StillBackdropElement && other.still === still && other.shape == shape &&
        other.bodyAlpha.toBits() == bodyAlpha.toBits() && other.shown === shown
}

private class StillBackdropNode(
    private var still: BackdropStill, private var shape: Shape, private var bodyAlpha: Float, private var fade: State<Float>?
) :
    Modifier.Node(), GlobalPositionAwareModifierNode, DrawModifierNode {
    private var cardX = Float.NaN
    private var cardY = Float.NaN
    private var cardW = 0
    private var cardH = 0
    private var shader: BitmapShader? = null
    private var brush: Brush? = null
    private var noiseBrush: Brush? = null
    private val matrix = Matrix()
    private var wanted = Float.NaN
    private val shown = androidx.compose.animation.core.Animatable(Float.NaN)
    private var filterFor = Float.NaN
    private var filter: androidx.compose.ui.graphics.ColorFilter? = null

    fun update(next: BackdropStill, nextShape: Shape, nextBody: Float, nextFade: State<Float>?) {
        fade = nextFade
        if (next !== still) {
            still = next
            shader = null
            brush = null
            read()
        }
        shape = nextShape
        if (nextBody.toBits() != bodyAlpha.toBits()) {
            bodyAlpha = nextBody
            filterFor = Float.NaN
        }
        invalidateDraw()
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        val p = coordinates.positionOnScreen()
        if (p.x != cardX || p.y != cardY || coordinates.size.width != cardW || coordinates.size.height != cardH) {
            cardX = p.x
            cardY = p.y
            cardW = coordinates.size.width
            cardH = coordinates.size.height
            read()
            invalidateDraw()
        }
    }

    /** Reads the still under the card at five points and eases towards the body that reading asks for. */
    private fun read() {
        if (bodyAlpha.isNaN() || cardX.isNaN() || cardW <= 0 || !GlassDensity.on) return
        val bitmap = still.bitmap.asAndroidBitmap()
        val pts = GlassDensity.points(cardX, cardY, cardW.toFloat(), cardH.toFloat())
        val samples = IntArray(5) { i ->
            val x = ((pts[i * 2] - still.originX) / still.pxPerStillPx).toInt().coerceIn(0, bitmap.width - 1)
            val y = ((pts[i * 2 + 1] - still.originY) / still.pxPerStillPx).toInt().coerceIn(0, bitmap.height - 1)
            bitmap.getPixel(x, y)
        }
        val next = GlassDensity.bodyFor(samples)
        if (!wanted.isNaN() && kotlin.math.abs(next - wanted) < GlassDensity.STEP) return
        wanted = next
        if (!isAttached) return
        coroutineScope.launch {
            if (shown.value.isNaN()) shown.snapTo(bodyAlpha)
            shown.animateTo(next, androidx.compose.animation.core.tween(GlassDensity.EASE_MS)) { invalidateDraw() }
        }
    }

    override fun ContentDrawScope.draw() {
        if (!cardX.isNaN()) {
            val s = shader ?: BitmapShader(still.bitmap.asAndroidBitmap(), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) filterMode = BitmapShader.FILTER_MODE_LINEAR
            }.also { shader = it }
            val m = StillBake.mapping(still.pxPerStillPx, still.originX, still.originY, cardX, cardY)
            matrix.setScale(m[0], m[0])
            matrix.postTranslate(m[1], m[2])
            s.setLocalMatrix(matrix)
            val b = brush ?: androidx.compose.ui.graphics.ShaderBrush(s).also { brush = it }
            val outline = shape.createOutline(size, layoutDirection, this)
            drawOutline(outline, b, alpha = fade?.value ?: 1f, colorFilter = densityFilter())
            if (still.noise > 0f) {
                val n = noiseBrush ?: androidx.compose.ui.graphics.ShaderBrush(
                    BitmapShader(StillBake.noiseTile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
                ).also { noiseBrush = it }
                drawOutline(outline, n, alpha = still.noise)
            }
        }
        drawContent()
    }

    private fun densityFilter(): androidx.compose.ui.graphics.ColorFilter? {
        val now = shown.value
        if (bodyAlpha.isNaN() || now.isNaN() || kotlin.math.abs(now - bodyAlpha) < .005f) return null
        if (now != filterFor) {
            filterFor = now
            filter = androidx.compose.ui.graphics.ColorFilter.colorMatrix(
                androidx.compose.ui.graphics.ColorMatrix(GlassDensity.underMatrix(bodyAlpha, now)))
        }
        return filter
    }
}
