package com.nuvio.tv.ui.v2.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.ColorSpace
import android.graphics.HardwareRenderer
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.hardware.HardwareBuffer
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.nuvio.tv.ui.v2.quality.VisualQualityTier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * Obsidian Live: on strong boxes the border of a pop-up bends the page behind it, thins to a smoky see-through and
 * mirrors what is beside it. Made once the pop-up has finished opening, into one picture that fades in and is drawn
 * from then on; until it is ready, or if it cannot be made, the pop-up shows the every-box cut edge. The drawing
 * program is built ahead, once Home has settled, so the first pop-up does not pay for it.
 */
internal object ObsidianLive {
    private const val MARGIN_DP = 60f
    private const val SOFT_STEP = 4
    private const val SLOW_MS = 8L
    private const val SLOW_LIMIT = 2
    private const val FAIL_LIMIT = 3
    private const val MAX_SCREEN_SHARE = .5f
    private const val POSITION_FRAMES = 10
    /** The pop-up's own opening (scale, fade, glint) is over by then, so the page copy and the draw land at rest. */
    internal const val SETTLE_MS = 420L
    internal const val FADE_MS = 160
    private const val WARM_PX = 8

    @Volatile private var slowMakes = 0
    @Volatile private var failures = 0
    @Volatile private var warmed = false
    private var cachedShader: RuntimeShader? = null
    private val drawLock = Any()

    /**
     * Off while the first pop-up after start still stalls for about 300 ms. Obsidian's edge is always on now, so the
     * gate alone would start Live for everyone at Maximum.
     */
    internal const val ENABLED = false

    fun on(sdk: Int, liveBlur: Boolean, tier: VisualQualityTier, role: GlassRole, playback: Boolean): Boolean =
        ENABLED && gate(sdk, liveBlur, tier, role, playback)

    fun gate(sdk: Int, liveBlur: Boolean, tier: VisualQualityTier, role: GlassRole, playback: Boolean): Boolean =
        sdk >= Build.VERSION_CODES.TIRAMISU && liveBlur && tier == VisualQualityTier.MAXIMUM &&
            role == GlassRole.MODAL && !playback

    /** Live stays off for the session after two slow makes or three failures; a pop-up never waits for it. */
    fun allowed(): Boolean = failures < FAIL_LIMIT && slowMakes < SLOW_LIMIT

    /** Large panes (a full-screen synopsis or comments) keep the every-box edge: their picture would cost too much memory. */
    fun fits(paneWidth: Int, paneHeight: Int, screenWidth: Int, screenHeight: Int): Boolean =
        paneWidth > 0 && paneHeight > 0 &&
            paneWidth.toLong() * paneHeight <= (screenWidth.toLong() * screenHeight * MAX_SCREEN_SHARE).toLong()

    internal fun recordMake(ms: Long) {
        if (ms > SLOW_MS) slowMakes++
    }

    private const val TAG = "ObsidianLiveTime"

    /** Times each step of a make, as a log line and as trace sections, so a stall can be pinned to one step. */
    internal class Steps(private val what: String) {
        private val start = SystemClock.elapsedRealtimeNanos()
        private var last = start
        private val line = StringBuilder()

        inline fun <T> step(name: String, block: () -> T): T {
            android.os.Trace.beginSection("ObsidianLive:$name")
            try {
                return block()
            } finally {
                android.os.Trace.endSection()
                mark(name)
            }
        }

        fun mark(name: String) {
            val now = SystemClock.elapsedRealtimeNanos()
            line.append(' ').append(name).append('=').append(ms(now - last))
            last = now
        }

        fun log(extra: String = "") {
            android.util.Log.i(TAG, "$what total=${ms(SystemClock.elapsedRealtimeNanos() - start)}$line$extra")
        }

        private fun ms(nanos: Long) = "%.1f".format(java.util.Locale.ROOT, nanos / 1e6)
    }

    internal fun recordFailure() {
        failures++
    }

    /** A program the device cannot compile will not compile next time either, so the first failure ends the effect. */
    internal fun <T> compiled(make: () -> T): T = try {
        make()
    } catch (failure: IllegalArgumentException) {
        failures = FAIL_LIMIT
        throw failure
    }

    internal fun resetForTest() {
        slowMakes = 0
        failures = 0
    }

    class Border internal constructor() {
        internal val picture = mutableStateOf<ImageBitmap?>(null)
        internal val shown = Animatable(0f)
        internal var screenX = Float.NaN
        internal var screenY = 0f
        internal var width = 0
        internal var height = 0
        /** The pane's corner radius in pixels, set from its outline when it is first drawn. */
        internal var radius = -1f
        /** Changes when the pane is resized, so the picture is made again for the new size. */
        internal val sizeKey = mutableStateOf(0L)
        /** The view the pane is attached to, read where the pane sits (inside its dialog), not where the modifier was built. */
        @Volatile internal var view: android.view.View? = null
        internal val tracking: Modifier = Modifier.then(PaneViewElement(this)).onGloballyPositioned {
            val p = it.positionOnScreen()
            screenX = p.x
            screenY = p.y
            width = it.size.width
            height = it.size.height
            val key = (width.toLong() shl 32) or height.toLong()
            if (sizeKey.value != key) sizeKey.value = key
        }

        /** The picture, only when it was made for a pane of [w] x [h]: a stale one is never stretched over a new size. */
        internal fun pictureFor(w: Int, h: Int): ImageBitmap? = picture.value?.takeIf { it.width == w && it.height == h }

        internal fun replace(next: ImageBitmap?) {
            val old = picture.value
            picture.value = next
            if (old != null && old !== next) old.asAndroidBitmap().recycle()
        }
    }

    @Composable
    fun rememberBorder(on: Boolean, edgeDp: Float = 2f): Border? {
        if (!on || !allowed()) return null
        val border = remember { Border() }
        val context = LocalContext.current
        val density = LocalDensity.current.density
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        androidx.compose.runtime.DisposableEffect(border) { onDispose { border.replace(null) } }
        LaunchedEffect(border, border.sizeKey.value) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return@LaunchedEffect
            var waited = 0
            while (waited < POSITION_FRAMES && (border.view == null || border.screenX.isNaN() || border.width <= 0 || border.height <= 0 || border.radius < 0f)) {
                androidx.compose.runtime.withFrameNanos { }
                waited++
            }
            delay(SETTLE_MS)
            if (border.screenX.isNaN() || border.width <= 0 || border.height <= 0 || border.radius < 0f) return@LaunchedEffect
            val made = try {
                make(context, border.view ?: return@LaunchedEffect, border, border.radius, density, edgeDp, rtl)
            } catch (e: CancellationException) {
                throw e
            } catch (failure: Throwable) {
                android.util.Log.w("ObsidianLive", "border not made, every-box edge kept", failure)
                recordFailure()
                null
            }
            if (made != null) {
                border.shown.snapTo(0f)
                border.replace(made)
                border.shown.animateTo(1f, tween(FADE_MS))
            }
        }
        return border
    }

    /** Builds the drawing program on a tiny picture, so the first real pop-up finds it ready. Once per process. */
    suspend fun warmUp() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || warmed || !allowed()) return
        withContext(Dispatchers.Default) {
            val page = Bitmap.createBitmap(WARM_PX * 2, WARM_PX * 2, Bitmap.Config.ARGB_8888)
            val soft = Bitmap.createBitmap(WARM_PX / 2, WARM_PX / 2, Bitmap.Config.ARGB_8888)
            val steps = Steps("warm-up")
            try {
                render(page, soft, android.graphics.Rect(0, 0, WARM_PX * 2, WARM_PX * 2), WARM_PX, WARM_PX,
                    WARM_PX / 2f, WARM_PX / 2f, 2f, 1f, 2f, false, steps).asAndroidBitmap().recycle()
                warmed = true
                steps.log()
            } catch (e: CancellationException) {
                throw e
            } catch (failure: Throwable) {
                android.util.Log.w("ObsidianLive", "warm-up skipped", failure)
            } finally {
                soft.recycle()
                page.recycle()
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private suspend fun make(
        context: Context, view: android.view.View, border: Border, radius: Float, density: Float, edgeDp: Float, rtl: Boolean
    ): ImageBitmap? {
        val steps = Steps("make")
        val activity = context.findActivity() ?: return null
        val window = activity.window ?: return null
        // A pane drawn in the activity window itself would be copied along with the page and bend its own text.
        if (view.rootView === window.decorView) return null
        if (!fits(border.width, border.height, window.decorView.width, window.decorView.height)) return null
        val root = IntArray(2).also { window.decorView.getLocationOnScreen(it) }
        val margin = (MARGIN_DP * density).toInt()
        val paneX = border.screenX - root[0]
        val paneY = border.screenY - root[1]
        val left = paneX.toInt() - margin
        val top = paneY.toInt() - margin
        val area = android.graphics.Rect(left, top, left + border.width + margin * 2, top + border.height + margin * 2)
        area.intersect(0, 0, window.decorView.width, window.decorView.height)
        if (area.isEmpty) return null
        val page = steps.step("alloc") { Bitmap.createBitmap(area.width(), area.height(), Bitmap.Config.ARGB_8888) }
        val copied = suspendCancellableCoroutine { cont ->
            PixelCopy.request(window, area, page, { result -> cont.resume(result == PixelCopy.SUCCESS) }, Handler(Looper.getMainLooper()))
        }
        steps.mark("copy")
        if (!copied) {
            page.recycle()
            steps.log(" copied=false")
            return null
        }
        // The copy itself waits for the next frame on the render thread; the guard times the work after it.
        return withContext(Dispatchers.Default) {
            steps.mark("toWorker")
            val started = SystemClock.uptimeMillis()
            val soft = steps.step("soften") { soften(page) }
            try {
                render(page, soft, area, border.width, border.height, paneX, paneY, radius, density, edgeDp, rtl, steps)
                    .also {
                        val ms = SystemClock.uptimeMillis() - started
                        recordMake(ms)
                        steps.log(" area=${area.width()}x${area.height()} pane=${border.width}x${border.height} guard=$ms warmed=$warmed slow=$slowMakes")
                    }
            } finally {
                soft.recycle()
                page.recycle()
            }
        }
    }

    /** A cheap soft copy: scaled down twice and back up with filtering. */
    private fun soften(page: Bitmap): Bitmap {
        val w = (page.width / SOFT_STEP).coerceAtLeast(1)
        val h = (page.height / SOFT_STEP).coerceAtLeast(1)
        val small = Bitmap.createScaledBitmap(page, w, h, true)
        val smaller = Bitmap.createScaledBitmap(small, (w / 2).coerceAtLeast(1), (h / 2).coerceAtLeast(1), true)
        small.recycle()
        val soft = Bitmap.createScaledBitmap(smaller, w, h, true)
        smaller.recycle()
        return soft
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun render(
        page: Bitmap, soft: Bitmap, area: android.graphics.Rect, w: Int, h: Int, paneX: Float, paneY: Float,
        radius: Float, density: Float, edgeDp: Float, rtl: Boolean, steps: Steps
    ): ImageBitmap = synchronized(drawLock) {
        steps.mark("lock")
        val shader = steps.step("shader") { cachedShader ?: compiled { RuntimeShader(SHADER) }.also { cachedShader = it } }
        val sharp = BitmapShader(page, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply { setTranslate(area.left.toFloat(), area.top.toFloat()) })
        }
        val blurred = BitmapShader(soft, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply {
                setScale(page.width / soft.width.toFloat(), page.height / soft.height.toFloat())
                postTranslate(area.left.toFloat(), area.top.toFloat())
            })
        }
        shader.setInputShader("page", sharp)
        shader.setInputShader("pageSoft", blurred)
        shader.setFloatUniform("size", w.toFloat(), h.toFloat())
        shader.setFloatUniform("origin", paneX, paneY)
        shader.setFloatUniform("radius", radius)
        shader.setFloatUniform("dp", density)
        shader.setFloatUniform("edgeDp", edgeDp)
        shader.setFloatUniform("rtl", if (rtl) -1f else 1f)

        steps.mark("inputs")
        val reader = steps.step("reader") {
            ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 1,
                HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT)
        }
        val node = RenderNode("ObsidianLive").apply { setPosition(0, 0, w, h) }
        val renderer = steps.step("renderer") { HardwareRenderer().apply { isOpaque = false } }
        try {
            steps.step("record") {
                val canvas = node.beginRecording()
                canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { this.shader = shader })
                node.endRecording()
            }
            steps.step("surface") {
                renderer.setSurface(reader.surface)
                renderer.setContentRoot(node)
            }
            steps.step("draw") { renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw() }
            val image = steps.step("acquire") { checkNotNull(reader.acquireNextImage()) }
            try {
                val buffer = checkNotNull(image.hardwareBuffer)
                val bitmap = checkNotNull(Bitmap.wrapHardwareBuffer(buffer, ColorSpace.get(ColorSpace.Named.SRGB)))
                buffer.close()
                bitmap.asImageBitmap().also { steps.mark("wrap") }
            } finally {
                image.close()
            }
        } finally {
            steps.step("teardown") {
                renderer.destroy()
                node.discardDisplayList()
                reader.close()
            }
        }
    }

    private class PaneViewElement(val border: Border) : androidx.compose.ui.node.ModifierNodeElement<PaneViewNode>() {
        override fun create() = PaneViewNode(border)
        override fun update(node: PaneViewNode) {
            node.border = border
            node.capture()
        }
        override fun hashCode() = border.hashCode()
        override fun equals(other: Any?) = other is PaneViewElement && other.border === border
    }

    private class PaneViewNode(var border: Border) : Modifier.Node(),
        androidx.compose.ui.node.CompositionLocalConsumerModifierNode {
        override fun onAttach() = capture()
        override fun onDetach() {
            border.view = null
        }
        fun capture() {
            if (isAttached) border.view = currentValueOf(androidx.compose.ui.platform.LocalView)
        }
    }

    private fun Context.findActivity(): Activity? {
        var c: Context? = this
        while (c is ContextWrapper) {
            if (c is Activity) return c
            c = c.baseContext
        }
        return null
    }

    internal val SHADER = """
        uniform shader page;
        uniform shader pageSoft;
        uniform float2 size;
        uniform float2 origin;
        uniform float radius;
        uniform float dp;
        uniform float edgeDp;
        uniform float rtl;

        float sdRoundRect(float2 p, float2 hs, float r) {
            float2 q = abs(p) - hs + r;
            return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
        }
        float2 outward(float2 p, float2 hs, float r) {
            float2 q = abs(p) - hs + r;
            float2 n = (q.x > 0.0 && q.y > 0.0) ? normalize(max(q, 0.0)) : (q.x > q.y ? float2(1.0, 0.0) : float2(0.0, 1.0));
            return n * sign(p);
        }
        float bell(float x, float c, float w) {
            float d = (x - c) / w;
            return exp(-d * d);
        }

        half4 main(float2 xy) {
            float2 hs = size * 0.5;
            float2 p = xy - hs;
            float e = -sdRoundRect(p, hs, radius);
            if (e < -0.5) return half4(0.0);
            float cover = clamp(e + 0.5, 0.0, 1.0);
            float c = edgeDp * dp;
            float zs = 22.0 * dp;
            float zr = 56.0 * dp;
            if (e >= zr) return half4(0.0);
            float2 n = outward(p, hs, radius);
            float2 n2 = outward(p, hs, min(min(hs.x, hs.y), 76.0 * dp));
            float2 g = origin + xy;
            float3 col = float3(0.0);
            float a = 0.0;
            if (e < zs) {
                float t = 1.0 - e / zs;
                float k = t * t * 0.5;
                col += float3(pageSoft.eval(g).rgb) * float3(0.62, 0.52, 0.44) * k;
                a = k;
            }
            {
                float t = 1.0 - e / zr;
                float k = t * t * t * 0.34;
                float m = e * 2.4 + 4.0 * dp;
                col += float3(pageSoft.eval(g + n2 * m).rgb) * k;
                a = max(a, k);
            }
            if (e < c + 0.5) {
                float u = max(e, 0.0) / c;
                float w = 0.8 * (1.0 - 0.35 * u);
                float s = 1.0 - 0.3 * u;
                float3 bent = float3(page.eval(g - n * 9.0 * dp * s).r,
                                     page.eval(g - n * 10.6 * dp * s).g,
                                     page.eval(g - n * 12.4 * dp * s).b) * 0.5;
                col = mix(col, bent, w);
                a = max(a, w);
                float ndl = dot(n, normalize(float2(-0.45 * rtl, -0.89)));
                float lit = 0.07 + 0.5 * pow(max(ndl, 0.0), 2.2) + 0.07 * pow(max(-ndl, 0.0), 3.0);
                float core = bell(u, 0.45, 0.26) * 0.92;
                float blue = bell(u, 0.08, 0.20) * 0.59;
                float amb = bell(u, 0.90, 0.18) * 0.37;
                float warm = ndl < 0.0 ? 1.0 : 0.0;
                col += lit * (core * float3(1.0 - 0.1 * warm, 1.0 - 0.22 * warm, 1.0 - 0.4 * warm)
                    + blue * float3(0.30, 0.52, 1.0) + amb * float3(1.0, 0.60, 0.22));
                a = 1.0;
            }
            return half4(half3(col * cover), half(a * cover));
        }
    """.trimIndent()
}
