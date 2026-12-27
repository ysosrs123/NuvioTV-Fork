package com.nuvio.tv.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.toIntSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The page behind open pop-ups, shared by every glass surface on screen: [soft] is the blurred quarter-size copy the
 * page shows while covered, [face] the lightly softened sharper copy a lens looks through (null until a lens asks for it).
 * [left], [top], [width] and [height] are where the page sits on screen, in pixels.
 */
class PageStill(
    val face: ImageBitmap?,
    val soft: ImageBitmap,
    val left: Float,
    val top: Float,
    val width: Int,
    val height: Int
) {
    fun withFace(face: ImageBitmap) = PageStill(face, soft, left, top, width, height)
}

/**
 * Where a covered page hands its still on to the glass over it. The face is made only while a lens asks for it
 * ([wantFace]), once the pop-up has settled.
 */
class PageStillSink {
    var faceWanted by mutableIntStateOf(0)
        private set
    fun wantFace() { faceWanted++ }
    fun unwantFace() { faceWanted = (faceWanted - 1).coerceAtLeast(0) }
    var still by mutableStateOf<PageStill?>(null)
        internal set
    /** Run as the first pop-up is asked for, before it draws. */
    internal var onCover: (() -> Unit)? = null
    /** When the first pop-up over the page drew its first frame (uptime ms), 0 until then. */
    var panelShownAt by mutableLongStateOf(0L)
        private set
    fun panelShown() {
        if (panelShownAt == 0L) panelShownAt = android.os.SystemClock.uptimeMillis()
    }
    internal fun resetPanel() { panelShownAt = 0L }
}

/**
 * While something covers this content, draw one soft still of it instead. The still is made once, from a small copy,
 * when the cover arrives; nothing is blurred per frame, and the content underneath is hidden while the still covers it.
 * If the still cannot be made the content simply stays sharp. With a [sink] the still is also shared with the glass on top;
 * [peek] asks for a shared still while nothing covers the content (the notice pill), without softening the page.
 * With [lens] the face is made with the soft still, from a window copy taken as the pop-up is asked for, and the page
 * itself is blurred as the pop-up enters until that still stands in for it.
 */
@Composable
fun Modifier.softWhenCovered(covered: Boolean, sink: PageStillSink? = null, peek: Boolean = false, lens: Boolean = false,
    softens: Boolean = false): Modifier {
    val content = rememberGraphicsLayer()
    val small = rememberGraphicsLayer()
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val view = LocalView.current
    val bounds = remember { android.graphics.Rect() }
    val onScreen = remember { FloatArray(2) }
    val still = remember { mutableStateOf<ImageBitmap?>(null) }
    val shown = remember { Animatable(0f) }
    val hidden = remember { derivedStateOf { still.value != null && shown.value >= 1f } }
    val making = remember { Mutex() }
    val coveredNow = rememberUpdatedState(covered)
    val peekNow = rememberUpdatedState(peek && sink != null)
    val lensNow = rememberUpdatedState(lens && sink != null)
    val softensNow = rememberUpdatedState(softens && sink != null)
    val earlyLens = remember { booleanArrayOf(false) }
    val scope = rememberCoroutineScope()
    val early = remember { arrayOfNulls<Deferred<SoftStill.Parts?>>(1) }
    val live = remember { Animatable(0f) }
    suspend fun shot(maxWidth: Int): ImageBitmap {
        val full = content.size
        val target = SoftStill.targetSize(full.width, full.height, maxWidth)
        small.record(density, direction, target) {
            scale(target.width / full.width.toFloat(), target.height / full.height.toFloat(), Offset.Zero) {
                drawLayer(content)
            }
        }
        return small.toImageBitmap()
    }
    suspend fun make(face: Boolean): PageStill? = making.withLock {
        val full = content.size
        if (full.width <= 0 || full.height <= 0) return@withLock null
        fun placed(parts: SoftStill.Parts) = PageStill(parts.face, parts.soft, onScreen[0], onScreen[1], full.width, full.height)
        val asked = early[0].takeIf { coveredNow.value }
        early[0] = null
        asked?.await()?.let { return@withLock placed(it) }
        // The window has to be sharp again before it is copied a second time.
        if (live.value > 0f) {
            live.snapTo(0f)
            repeat(2) { withFrameNanos { } }
        }
        var blank = false
        val made = if (SoftStill.offScreenBlank) null else try {
            val shot = shot(if (face) SoftStill.FACE_WIDTH else SoftStill.WIDTH)
            withContext(Dispatchers.Default) { SoftStill.prepare(shot, face) }.also { blank = it == null }
        } catch (e: CancellationException) {
            throw e
        } catch (failure: Throwable) {
            null
        }
        // Some boxes (Fire TV, AM9) cannot render a layer off screen and hand back an empty picture; copy the window instead.
        val result = made ?: try {
            SoftStill.windowCopy(view, bounds, face)?.also {
                if (blank) scope.launch { SoftStill.store(view.context, blank = true) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (failure: Throwable) {
            null
        }
        result?.let(::placed)
    }
    // A face asked for after the still, from the page's own layer. The window by now shows the soft still.
    suspend fun makeFace(): ImageBitmap? = making.withLock {
        val full = content.size
        if (full.width <= 0 || full.height <= 0) return@withLock null
        try {
            val shot = shot(SoftStill.FACE_WIDTH)
            withContext(Dispatchers.Default) { SoftStill.prepareFace(shot) }
        } catch (e: CancellationException) {
            throw e
        } catch (failure: Throwable) {
            null
        }
    }
    if (sink != null) DisposableEffect(sink) {
        sink.onCover = {
            early[0] = null
            earlyLens[0] = lensNow.value
            if (!lensNow.value && still.value == null && SoftStill.everyLookCopy(softensNow.value, SoftStill.panelRampOn)) {
                // Every other look: the soft copy is taken now, of the sharp page, and fades in with the panel.
                early[0] = SoftStill.requestCopy(view, bounds, SoftStill.WIDTH)?.let { copy ->
                    scope.async(Dispatchers.Default) {
                        try {
                            SoftStill.prepareCopy(copy, face = false)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (failure: Throwable) {
                            null
                        }
                    }
                }
            }
            if (lensNow.value && still.value == null) {
                early[0] = SoftStill.requestCopy(view, bounds, SoftStill.FACE_WIDTH)?.let { copy ->
                    scope.async(Dispatchers.Default) {
                        try {
                            SoftStill.prepareCopy(copy, face = true)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (failure: Throwable) {
                            null
                        }
                    }
                }
            }
        }
        onDispose { sink.onCover = null }
    }
    LaunchedEffect(covered) {
        if (covered) {
            // Only once the copy has been asked for, so it is of the sharp page.
            val coverAt = android.os.SystemClock.uptimeMillis()
            val everyLook = early[0] != null && !earlyLens[0]
            val entering = if (early[0] == null || everyLook) null else launch {
                if (SoftStill.panelRampOn && sink != null) {
                    withTimeoutOrNull(SoftStill.rampStart(coverAt, 0L) - android.os.SystemClock.uptimeMillis()) { snapshotFlow { sink.panelShownAt }.first { it > 0L } }
                }
                val rampAt = android.os.SystemClock.uptimeMillis()
                com.nuvio.tv.ui.v2.components.LiquidLens.trace { "ramp start +${rampAt - coverAt} ms panel=${sink?.panelShownAt?.let { if (it > 0L) it - coverAt else -1L }}" }
                var frames = 0
                val counting = launch { while (true) { withFrameNanos { }; frames++ } }
                live.animateTo(1f, tween(SoftStill.ENTRANCE_MS, easing = LinearOutSlowInEasing))
                counting.cancel()
                com.nuvio.tv.ui.v2.components.LiquidLens.trace { "ramp end +${android.os.SystemClock.uptimeMillis() - coverAt} ms frames=$frames" }
            }
            if (entering == null) withFrameNanos { }
            val made = make(face = lensNow.value)
            if (made == null) com.nuvio.tv.ui.v2.components.LiquidLens.trace { "page still not made" }
            if (made != null) {
                sink?.still = made
                entering?.join()
                still.value = made.soft
                com.nuvio.tv.ui.v2.components.LiquidLens.trace { "still swap +${android.os.SystemClock.uptimeMillis() - coverAt} ms" }
            }
            // The live blur was given up if the early copy failed.
            if (made != null && live.value > 0f) {
                // The still is as soft as the live blur, so it takes over at once.
                shown.snapTo(1f)
                live.snapTo(0f)
            } else {
                live.snapTo(0f)
                if (still.value != null && everyLook && sink != null) {
                    withTimeoutOrNull((SoftStill.rampStart(coverAt, 0L) - android.os.SystemClock.uptimeMillis()).coerceAtLeast(0L)) {
                        snapshotFlow { sink.panelShownAt }.first { it > 0L }
                    }
                    com.nuvio.tv.ui.v2.components.LiquidLens.trace { "still fade start +${android.os.SystemClock.uptimeMillis() - coverAt} ms" }
                    shown.animateTo(1f, tween(SoftStill.fadeMs(everyLook = true), easing = LinearOutSlowInEasing))
                    com.nuvio.tv.ui.v2.components.LiquidLens.trace { "still fade end +${android.os.SystemClock.uptimeMillis() - coverAt} ms" }
                } else if (still.value != null) shown.animateTo(1f, tween(SoftStill.fadeMs(everyLook = false)))
            }
            if (sink == null || made == null || made.face != null) return@LaunchedEffect
            snapshotFlow { sink.faceWanted > 0 }.first { it }
            repeat(SoftStill.FACE_SETTLE_FRAMES) { withFrameNanos { } }
            val face = makeFace()
            if (face == null) {
                com.nuvio.tv.ui.v2.components.LiquidLens.trace { "face not made: the page copy came back empty" }
                return@LaunchedEffect
            }
            if (coveredNow.value && sink.still === made) sink.still = made.withFace(face)
        } else {
            if (!peekNow.value) sink?.still = null
            launch { live.animateTo(0f, tween(SoftStill.OUT_MS)) }
            shown.animateTo(0f, tween(SoftStill.OUT_MS))
            still.value = null
        }
    }
    LaunchedEffect(peek && sink != null) {
        if (peekNow.value) {
            if (coveredNow.value || sink?.still != null) return@LaunchedEffect
            repeat(SoftStill.FACE_SETTLE_FRAMES) { withFrameNanos { } }
            val made = make(face = true) ?: return@LaunchedEffect
            if (peekNow.value && !coveredNow.value) sink?.still = made
        } else if (!coveredNow.value) {
            sink?.still = null
        }
    }
    // The still and its fade sit outside the content's own layer, so fading never records the page again.
    return drawWithContent {
        drawContent()
        val soft = still.value
        val amount = shown.value
        if (soft != null && amount > 0f) {
            drawImage(soft, dstSize = size.toIntSize(), alpha = amount, filterQuality = FilterQuality.Low)
        }
    }
        .onGloballyPositioned {
            val at = it.positionInWindow()
            bounds.set(at.x.toInt(), at.y.toInt(), at.x.toInt() + it.size.width, at.y.toInt() + it.size.height)
            val screen = it.positionOnScreen()
            onScreen[0] = screen.x
            onScreen[1] = screen.y
        }
        .graphicsLayer {
            alpha = if (hidden.value) 0f else 1f
            val radius = SoftStill.liveBlurRadius(size.width) * live.value
            renderEffect = if (radius >= 1f) BlurEffect(radius, radius, TileMode.Clamp) else null
        }
        .drawWithContent {
            content.record(this, layoutDirection, size.toIntSize()) { this@drawWithContent.drawContent() }
            drawLayer(content)
        }
}

internal object SoftStill {
    const val IN_MS = 190
    const val OUT_MS = 150
    /** Set once the window copy has had to stand in for an off-screen render, so that is not tried again. */
    @Volatile var offScreenBlank = false
    /** Set once this device's answer is known, stored or found, so the probe is not run again. */
    @Volatile var probed = false
    private const val PROBE_SIZE = 16
    private const val PROBE_FILL = 0xFF336699.toInt()

    fun deviceKey(): String = Integer.toHexString((android.os.Build.FINGERPRINT ?: "").hashCode())

    fun storedValue(blank: Boolean, device: String = deviceKey()) = "$device:" + if (blank) "blank" else "ok"

    /** Takes the answer stored for this device, if any; one stored on another box or system build is ignored. */
    fun applyStored(key: String?, device: String = deviceKey()) {
        if (key == null || !key.startsWith("$device:")) return
        probed = true
        if (key == storedValue(true, device)) offScreenBlank = true
    }

    /** Remembers for this device whether a layer renders off screen, so the first pop-up does not find out again. */
    suspend fun store(context: android.content.Context, blank: Boolean) {
        if (blank) offScreenBlank = true
        if (probed && !blank) return
        probed = true
        try {
            com.nuvio.tv.data.local.DeviceUiPreferenceStore.update(context.applicationContext) {
                it.copy(offscreenStillKey = storedValue(blank))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (failure: Throwable) {
            android.util.Log.w("SoftCover", "off-screen answer not stored", failure)
        }
    }

    /** A blank box hands back a transparent or empty picture instead of the solid square drawn into the layer. */
    fun probeBlank(pixels: IntArray): Boolean = !(pixels.size == PROBE_SIZE * PROBE_SIZE && isFlat(pixels) && pixels[0] == PROBE_FILL)

    /** Renders a small solid square off screen and checks it comes back; true when it comes out blank. */
    suspend fun probeOffScreen(layer: androidx.compose.ui.graphics.layer.GraphicsLayer, density: androidx.compose.ui.unit.Density): Boolean {
        val blank = try {
            layer.record(density, androidx.compose.ui.unit.LayoutDirection.Ltr, IntSize(PROBE_SIZE, PROBE_SIZE)) {
                drawRect(androidx.compose.ui.graphics.Color(PROBE_FILL))
            }
            val shot = layer.toImageBitmap().asAndroidBitmap()
            // Reading a picture back waits for the graphics thread, which a busy box can hold for seconds.
            withContext(Dispatchers.Default) { probeBlank(pixelsOf(shot)) }
        } catch (e: CancellationException) {
            throw e
        } catch (failure: Throwable) {
            true
        }
        android.util.Log.i("SoftCover", "off-screen probe=${if (blank) "blank" else "ok"}")
        return blank
    }

    private val copyHandler by lazy {
        android.os.Handler(android.os.HandlerThread("SoftStill").apply { start() }.looper)
    }
    /** About how long a pop-up takes to enter. */
    const val ENTRANCE_MS = 230
    /** The page waits at most this long for the pop-up's first frame before it starts to soften. */
    const val PANEL_WAIT_MS = 300L
    /** Off until the traced box run; `adb shell setprop debug.arc.popupramp 1` turns it on for measuring. */
    const val PANEL_RAMP = false
    val panelRampOn: Boolean by lazy {
        PANEL_RAMP || runCatching {
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                .invoke(null, "debug.arc.popupramp") as? String
        }.getOrNull() == "1"
    }
    /** Every look takes the early copy and fades it in with the panel, where the page will soften and the ramp is on. */
    fun everyLookCopy(softens: Boolean, rampOn: Boolean): Boolean = softens && rampOn

    /** The soft still fades in over the panel's entrance when it starts with the panel, else as before. */
    fun fadeMs(everyLook: Boolean): Int = if (everyLook) ENTRANCE_MS else IN_MS

    /** When the page starts to soften: at the pop-up's first frame, never before the cover, at most [capMs] after it. */
    fun rampStart(coverAt: Long, panelShownAt: Long, capMs: Long = PANEL_WAIT_MS): Long =
        if (panelShownAt <= 0L) coverAt + capMs else panelShownAt.coerceIn(coverAt, coverAt + capMs)
    /** The live blur that looks like the soft still: its three box passes come to 44 px on a 1920 px page. */
    fun liveBlurRadius(width: Float): Float = 44f * width / 1920f
    /** The soft page: a quarter of a 1080p page across, blurred about as much as the old 240 px still. */
    const val WIDTH = 480
    private const val RADIUS = 6
    private const val PASSES = 3
    /** The face a lens looks through: 720 px across, only lightly softened. */
    const val FACE_WIDTH = 720
    private const val FACE_RADIUS = 3
    private const val FACE_PASSES = 2
    /** The face is made this many frames after the pop-up's open fade, never on its first frames. */
    const val FACE_SETTLE_FRAMES = 3
    private const val WARM_W = 48
    private const val WARM_H = 27

    class Parts(val soft: ImageBitmap, val face: ImageBitmap?)

    fun targetSize(width: Int, height: Int, maxWidth: Int = WIDTH): IntSize =
        if (width <= maxWidth) IntSize(width, height)
        else IntSize(maxWidth, (height.toLong() * maxWidth / width).toInt().coerceAtLeast(1))

    /** The soft still's size from a copy of [width] x [height], which may be the larger face copy. */
    fun softSize(width: Int, height: Int): IntSize = targetSize(width, height, WIDTH)

    /** Runs the softening once on a tiny picture, so the first real pop-up does not pay for loading and compiling it. */
    @Volatile private var warmed = false
    fun warmUp() {
        if (warmed) return
        val pixels = IntArray(WARM_W * WARM_H) { i -> if (i % 7 == 0) 0xFFFFFFFF.toInt() else 0xFF203040.toInt() }
        softParts(pixels, WARM_W, WARM_H, face = true)?.let {
            it.soft.asAndroidBitmap().recycle()
            it.face?.asAndroidBitmap()?.recycle()
        }
        warmed = true
    }

    /** The soft still and, when [face] is asked for, the lens face, from one copy of the page. */
    fun prepare(shot: ImageBitmap, face: Boolean): Parts? {
        val shotBitmap = shot.asAndroidBitmap()
        val w = shotBitmap.width
        val h = shotBitmap.height
        return softParts(pixelsOf(shotBitmap), w, h, face)
    }

    /** The lens face alone, ready on the GPU before it is drawn. */
    fun prepareFace(shot: ImageBitmap): ImageBitmap? {
        val shotBitmap = shot.asAndroidBitmap()
        val w = shotBitmap.width
        val h = shotBitmap.height
        val pixels = pixelsOf(shotBitmap)
        if (isFlat(pixels)) return null
        return faceOf(premultiply(pixels), w, h)
    }

    private fun pixelsOf(shotBitmap: Bitmap): IntArray {
        val source = if (shotBitmap.config == Bitmap.Config.ARGB_8888) shotBitmap
            else checkNotNull(shotBitmap.copy(Bitmap.Config.ARGB_8888, false))
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)
        if (source !== shotBitmap) source.recycle()
        shotBitmap.recycle()
        return pixels
    }

    private fun faceOf(premultiplied: IntArray, w: Int, h: Int): ImageBitmap {
        var out = premultiplied
        repeat(FACE_PASSES) { out = boxBlur(out, w, h, FACE_RADIUS) }
        val bitmap = Bitmap.createBitmap(unpremultiply(out), w, h, Bitmap.Config.ARGB_8888)
        bitmap.prepareToDraw()
        return bitmap.asImageBitmap()
    }

    private fun softParts(pixels: IntArray, w: Int, h: Int, face: Boolean): Parts? {
        // A copy of one flat colour means the page could not be copied (a page always has something on it);
        // hiding the page behind it would show a black screen, so the page stays sharp.
        if (isFlat(pixels)) {
            android.util.Log.w("SoftCover", "page copy came back flat (${w}x$h, 0x${Integer.toHexString(pixels.firstOrNull() ?: 0)})")
            return null
        }
        val premultiplied = premultiply(pixels)
        val faceImage = if (face) faceOf(premultiplied, w, h) else null
        val small = softSize(w, h)
        val softSource = if (small.width == w && small.height == h) premultiplied
            else downscale(premultiplied, w, h, small.width, small.height)
        var out = softSource
        repeat(PASSES) { out = boxBlur(out, small.width, small.height, RADIUS) }
        return Parts(Bitmap.createBitmap(unpremultiply(out), small.width, small.height, Bitmap.Config.ARGB_8888).asImageBitmap(), faceImage)
    }

    /** Box-averages premultiplied pixels down to [tw] x [th]: every source pixel counts once, so nothing shimmers. */
    fun downscale(src: IntArray, w: Int, h: Int, tw: Int, th: Int): IntArray {
        val out = IntArray(tw * th)
        for (ty in 0 until th) {
            val y0 = (ty.toLong() * h / th).toInt()
            val y1 = (((ty + 1).toLong() * h / th).toInt()).coerceAtLeast(y0 + 1).coerceAtMost(h)
            for (tx in 0 until tw) {
                val x0 = (tx.toLong() * w / tw).toInt()
                val x1 = (((tx + 1).toLong() * w / tw).toInt()).coerceAtLeast(x0 + 1).coerceAtMost(w)
                var a = 0; var r = 0; var g = 0; var b = 0
                for (y in y0 until y1) for (x in x0 until x1) {
                    val c = src[y * w + x]
                    a += c ushr 24; r += (c shr 16) and 0xFF; g += (c shr 8) and 0xFF; b += c and 0xFF
                }
                val n = (y1 - y0) * (x1 - x0)
                out[ty * tw + tx] = ((a / n) shl 24) or ((r / n) shl 16) or ((g / n) shl 8) or (b / n)
            }
        }
        return out
    }

    /** The window the view draws into: a dialog's own window, else its activity's. */
    private fun windowOf(view: android.view.View): android.view.Window? {
        var parent: android.view.ViewParent? = view.parent
        while (parent != null) {
            if (parent is androidx.compose.ui.window.DialogWindowProvider) return parent.window
            parent = parent.parent
        }
        var context = view.context
        while (context is android.content.ContextWrapper) {
            if (context is android.app.Activity) return context.window
            context = context.baseContext
        }
        return null
    }

    /** Asks now for a copy of what the window shows inside [bounds], scaled down by the copy itself. */
    fun requestCopy(view: android.view.View, bounds: android.graphics.Rect, maxWidth: Int): Deferred<Bitmap?>? {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O) return null
        if (bounds.width() <= 0 || bounds.height() <= 0) return null
        val window = windowOf(view) ?: return null
        val target = targetSize(bounds.width(), bounds.height(), maxWidth)
        val bitmap = Bitmap.createBitmap(target.width, target.height, Bitmap.Config.ARGB_8888)
        val copy = CompletableDeferred<Bitmap?>()
        try {
            android.view.PixelCopy.request(window, android.graphics.Rect(bounds), bitmap, { code ->
                copy.complete(bitmap.takeIf { code == android.view.PixelCopy.SUCCESS })
            }, copyHandler)
        } catch (failure: IllegalArgumentException) {
            bitmap.recycle()
            return null
        }
        return copy
    }

    /** Softens a window copy once it lands, all off the main thread. */
    suspend fun prepareCopy(copy: Deferred<Bitmap?>, face: Boolean): Parts? = withContext(Dispatchers.Default) {
        copy.await()?.let { bitmap ->
            android.util.Log.i("SoftCover", "page copied from the window (${bitmap.width}x${bitmap.height})")
            prepare(bitmap.asImageBitmap(), face)
        }
    }

    suspend fun windowCopy(view: android.view.View, bounds: android.graphics.Rect, face: Boolean = false): Parts? {
        val copy = requestCopy(view, bounds, if (face) FACE_WIDTH else WIDTH) ?: return null
        return prepareCopy(copy, face)
    }

    fun isFlat(pixels: IntArray): Boolean {
        if (pixels.isEmpty()) return true
        val first = pixels[0]
        return pixels.all { it == first }
    }

    /** Blurring straight colours lets transparent pixels pull edges towards grey; blur weighted by alpha instead. */
    fun premultiply(src: IntArray): IntArray = IntArray(src.size) { i ->
        val c = src[i]
        val a = c ushr 24
        if (a == 255) c else (a shl 24) or ((((c shr 16) and 0xFF) * a / 255) shl 16) or
            ((((c shr 8) and 0xFF) * a / 255) shl 8) or ((c and 0xFF) * a / 255)
    }

    fun unpremultiply(src: IntArray): IntArray = IntArray(src.size) { i ->
        val c = src[i]
        val a = c ushr 24
        if (a == 255 || a == 0) c else (a shl 24) or ((((c shr 16) and 0xFF) * 255 / a).coerceAtMost(255) shl 16) or
            ((((c shr 8) and 0xFF) * 255 / a).coerceAtMost(255) shl 8) or ((c and 0xFF) * 255 / a).coerceAtMost(255)
    }

    /** One horizontal and one vertical running-sum pass; edges repeat the border pixel, so the outline stays put. */
    fun boxBlur(src: IntArray, w: Int, h: Int, r: Int): IntArray {
        if (r <= 0 || w == 0 || h == 0) return src.copyOf()
        val tmp = IntArray(src.size)
        val dst = IntArray(src.size)
        pass(src, tmp, w, h, r, horizontal = true)
        pass(tmp, dst, w, h, r, horizontal = false)
        return dst
    }

    private fun pass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
        val lines = if (horizontal) h else w
        val length = if (horizontal) w else h
        val span = 2 * r + 1
        for (line in 0 until lines) {
            fun at(i: Int): Int {
                val p = i.coerceIn(0, length - 1)
                return if (horizontal) src[line * w + p] else src[p * w + line]
            }
            var a = 0; var red = 0; var green = 0; var blue = 0
            for (i in -r..r) {
                val c = at(i)
                a += c ushr 24; red += (c shr 16) and 0xFF; green += (c shr 8) and 0xFF; blue += c and 0xFF
            }
            for (i in 0 until length) {
                val index = if (horizontal) line * w + i else i * w + line
                dst[index] = ((a / span) shl 24) or ((red / span) shl 16) or ((green / span) shl 8) or (blue / span)
                val add = at(i + r + 1)
                val drop = at(i - r)
                a += (add ushr 24) - (drop ushr 24)
                red += ((add shr 16) and 0xFF) - ((drop shr 16) and 0xFF)
                green += ((add shr 8) and 0xFF) - ((drop shr 8) and 0xFF)
                blue += (add and 0xFF) - (drop and 0xFF)
            }
        }
    }
}
