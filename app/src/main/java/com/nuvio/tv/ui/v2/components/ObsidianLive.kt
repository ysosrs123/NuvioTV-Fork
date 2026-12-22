package com.nuvio.tv.ui.v2.components

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.LayoutDirection
import com.nuvio.tv.ui.components.PageStill
import com.nuvio.tv.ui.v2.quality.VisualQualityTier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/**
 * Obsidian Live: on strong boxes the border of a pop-up bends the page behind it, thins to a smoky see-through and
 * mirrors what is beside it. It looks through the page still the covered page already shares with the glass on top,
 * so nothing is copied or rendered off screen while a pop-up opens; the drawing program is built ahead, once Home has
 * settled. Until the still is there, or if there is none, the pop-up shows the every-box cut edge.
 */
internal object ObsidianLive {
    private const val SLOW_LIMIT = 2
    private const val FAIL_LIMIT = 3
    private const val MAX_SCREEN_SHARE = .5f
    private const val POSITION_FRAMES = 10
    private const val STILL_WAIT_MS = 1500L
    private const val FRAME_SAMPLES = 12
    private const val SLOW_FLOOR_MS = 33L
    private const val SLOW_MARGIN_MS = 8L
    private const val SLOW_FRAMES = 2
    /** The pop-up's own opening (scale, fade, glint) is over by then, so the edge fades in at rest. */
    internal const val SETTLE_MS = 420L
    internal const val FADE_MS = 160
    private const val WARM_PX = 8

    @Volatile private var slowOpens = 0
    @Volatile private var failures = 0
    @Volatile private var warmed = false

    /**
     * Off until the box run passes. `adb shell setprop debug.arc.obsidianlive 1` turns it on for measuring.
     */
    internal const val ENABLED = false

    private val debugOn: Boolean by lazy {
        runCatching {
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                .invoke(null, "debug.arc.obsidianlive") as? String
        }.getOrNull() == "1"
    }

    fun on(
        sdk: Int, liveBlur: Boolean, tier: VisualQualityTier, role: GlassRole, playback: Boolean, debug: Boolean = debugOn
    ): Boolean = (ENABLED || debug) && gate(sdk, liveBlur, tier, role, playback)

    fun gate(sdk: Int, liveBlur: Boolean, tier: VisualQualityTier, role: GlassRole, playback: Boolean): Boolean =
        sdk >= Build.VERSION_CODES.TIRAMISU && liveBlur && tier == VisualQualityTier.MAXIMUM &&
            role == GlassRole.MODAL && !playback

    /** Live stays off for the session after two slow fades or three failures; a pop-up never waits for it. */
    fun allowed(): Boolean = failures < FAIL_LIMIT && slowOpens < SLOW_LIMIT

    /** Large panes (a full-screen synopsis or comments) keep the every-box edge. */
    fun fits(paneWidth: Int, paneHeight: Int, screenWidth: Int, screenHeight: Int): Boolean =
        paneWidth > 0 && paneHeight > 0 &&
            paneWidth.toLong() * paneHeight <= (screenWidth.toLong() * screenHeight * MAX_SCREEN_SHARE).toLong()

    /** A pane drawn in the page's own window is part of the still and would bend its own text. */
    fun canAttach(hasStill: Boolean, paneWidth: Int, paneHeight: Int, screenWidth: Int, screenHeight: Int, ownWindow: Boolean): Boolean =
        hasStill && ownWindow && fits(paneWidth, paneHeight, screenWidth, screenHeight)

    /**
     * Maps the soft still onto the pane: scale x, scale y, then the shift from the pane's corner to the page's corner.
     */
    internal fun stillMatrix(
        stillLeft: Float, stillTop: Float, stillWidth: Int, stillHeight: Int, softWidth: Int, softHeight: Int,
        paneX: Float, paneY: Float
    ): FloatArray = floatArrayOf(
        stillWidth / softWidth.toFloat(), stillHeight / softHeight.toFloat(), stillLeft - paneX, stillTop - paneY
    )

    /** The fade was slow when at least two of its frames ran well over the frames just before it (never under 33 ms). */
    internal fun slowFade(before: List<Long>, fade: List<Long>): Boolean {
        val limit = maxOf(SLOW_FLOOR_MS, (before.maxOrNull() ?: 0L) + SLOW_MARGIN_MS)
        return fade.count { it > limit } >= SLOW_FRAMES
    }

    internal fun recordOpen(slow: Boolean) {
        if (slow) slowOpens++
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
        slowOpens = 0
        failures = 0
    }

    private const val TAG = "ObsidianLiveTime"

    /** Times each step, as a log line and as trace sections, so a stall can be pinned to one step. */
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

    class Border internal constructor() {
        internal val shown = Animatable(0f)
        internal var screenX = Float.NaN
        internal var screenY = 0f
        internal var width = 0
        internal var height = 0
        /** The pane's corner radius in pixels, set from its outline when it is first drawn. */
        internal var radius = -1f
        /** The view the pane is attached to, read where the pane sits (inside its dialog), not where the modifier was built. */
        @Volatile internal var view: android.view.View? = null
        internal var attached = false
            private set
        private var shader: Any? = null
        private var sharp: Any? = null
        private var soft: Any? = null
        private var still: PageStill? = null
        private val paint = Paint()
        private val matrix = Matrix()
        private val shape = FloatArray(5) { Float.NaN }

        internal val tracking: Modifier = Modifier.then(PaneViewElement(this)).onGloballyPositioned {
            val p = it.positionOnScreen()
            screenX = p.x
            screenY = p.y
            width = it.size.width
            height = it.size.height
        }

        @RequiresApi(Build.VERSION_CODES.TIRAMISU)
        internal fun attach(made: RuntimeShader, still: PageStill, density: Float, edgeDp: Float, rtl: Boolean) {
            val bitmap = still.soft.asAndroidBitmap()
            fun input() = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                filterMode = BitmapShader.FILTER_MODE_LINEAR
            }
            sharp = input()
            soft = input()
            made.setFloatUniform("origin", 0f, 0f)
            made.setFloatUniform("dp", density)
            made.setFloatUniform("edgeDp", edgeDp)
            made.setFloatUniform("rtl", if (rtl) -1f else 1f)
            this.still = still
            shader = made
            paint.shader = made
            shape.fill(Float.NaN)
            attached = true
        }

        @RequiresApi(Build.VERSION_CODES.TIRAMISU)
        internal fun DrawScope.drawShader(radius: Float) {
            val s = shader as? RuntimeShader ?: return
            val page = sharp as? BitmapShader ?: return
            val pageSoft = soft as? BitmapShader ?: return
            val st = still ?: return
            val w = size.width
            val h = size.height
            if (shape[0] != w || shape[1] != h || shape[2] != radius || shape[3] != screenX || shape[4] != screenY) {
                shape[0] = w; shape[1] = h; shape[2] = radius; shape[3] = screenX; shape[4] = screenY
                android.os.Trace.beginSection("ObsidianLive:uniforms")
                val m = stillMatrix(st.left, st.top, st.width, st.height, st.soft.width, st.soft.height, screenX, screenY)
                matrix.setScale(m[0], m[1])
                matrix.postTranslate(m[2], m[3])
                page.setLocalMatrix(matrix)
                pageSoft.setLocalMatrix(matrix)
                s.setInputShader("page", page)
                s.setInputShader("pageSoft", pageSoft)
                s.setFloatUniform("size", w, h)
                s.setFloatUniform("radius", radius)
                android.os.Trace.endSection()
            }
            paint.alpha = (shown.value.coerceIn(0f, 1f) * 255).roundToInt()
            drawIntoCanvas { it.nativeCanvas.drawRect(0f, 0f, w, h, paint) }
        }
    }

    /** The live edge over the pane, faded in by [Border.shown]; nothing until the border is attached. */
    fun DrawScope.drawLive(border: Border, radius: Float) {
        if (!border.attached || border.shown.value <= 0f || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        android.os.Trace.beginSection("ObsidianLive:draw")
        try {
            with(border) { drawShader(radius) }
        } finally {
            android.os.Trace.endSection()
        }
    }

    @Composable
    fun rememberBorder(on: Boolean, edgeDp: Float = 2f): Border? {
        if (!on || !allowed() || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        val sink = LocalPopupGlassBackdrop.current?.pageStill ?: return null
        val border = remember { Border() }
        val density = LocalDensity.current.density
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        val screen = LocalView.current.resources.displayMetrics
        LaunchedEffect(border) {
            val started = SystemClock.uptimeMillis()
            val steps = Steps("attach")
            var waited = 0
            while (waited < POSITION_FRAMES && (border.view == null || border.screenX.isNaN() || border.width <= 0 || border.height <= 0 || border.radius < 0f)) {
                withFrameNanos { }
                waited++
            }
            steps.mark("waitPlace")
            if (border.screenX.isNaN() || border.width <= 0 || border.height <= 0 || border.radius < 0f) return@LaunchedEffect
            val still = withTimeoutOrNull(STILL_WAIT_MS) { snapshotFlow { sink.still }.filterNotNull().first() }
            steps.mark("waitStill")
            val view = border.view
            val ownWindow = view != null && LiquidLens.inOwnWindow(view)
            if (still == null || !canAttach(true, border.width, border.height, screen.widthPixels, screen.heightPixels, ownWindow)) {
                steps.log(" attached=false still=${still != null} ownWindow=$ownWindow pane=${border.width}x${border.height}")
                return@LaunchedEffect
            }
            try {
                val shader = steps.step("shader") { compiled { RuntimeShader(SHADER) } }
                steps.step("uniforms") { border.attach(shader, still, density, edgeDp, rtl) }
            } catch (e: CancellationException) {
                throw e
            } catch (failure: Throwable) {
                android.util.Log.w("ObsidianLive", "edge not attached, every-box edge kept", failure)
                recordFailure()
                return@LaunchedEffect
            }
            steps.log(" pane=${border.width}x${border.height} soft=${still.soft.width}x${still.soft.height} warmed=$warmed")
            val before = ArrayDeque<Long>()
            var last = withFrameNanos { it }
            while (SystemClock.uptimeMillis() - started < SETTLE_MS) {
                val now = withFrameNanos { it }
                before.addLast((now - last) / 1_000_000L)
                if (before.size > FRAME_SAMPLES) before.removeFirst()
                last = now
            }
            border.shown.snapTo(0f)
            val fading = launch { border.shown.animateTo(1f, tween(FADE_MS)) }
            val fade = ArrayList<Long>(FRAME_SAMPLES)
            while (fading.isActive && fade.size < FRAME_SAMPLES) {
                val now = withFrameNanos { it }
                fade.add((now - last) / 1_000_000L)
                last = now
            }
            val slow = slowFade(before, fade)
            recordOpen(slow)
            val p90 = before.sorted().let { if (it.isEmpty()) 0L else it[((it.size - 1) * 9) / 10] }
            android.util.Log.i(TAG, "shown before p90=$p90 fade max=${fade.maxOrNull() ?: 0} slow=$slow slowOpens=$slowOpens")
        }
        return border
    }

    /** Builds the drawing program on a tiny picture, fading and settled, so the first real pop-up finds it ready. Once per process. */
    suspend fun warmUp() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || warmed || !allowed()) return
        withContext(Dispatchers.Default) {
            val page = Bitmap.createBitmap(WARM_PX, WARM_PX, Bitmap.Config.ARGB_8888)
            val steps = Steps("warm-up")
            try {
                warmDraw(page)
                warmed = true
                steps.log()
            } catch (e: CancellationException) {
                throw e
            } catch (failure: Throwable) {
                android.util.Log.w("ObsidianLive", "warm-up skipped", failure)
            } finally {
                page.recycle()
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun warmDraw(page: Bitmap) {
        val shader = compiled { RuntimeShader(SHADER) }
        val input = { BitmapShader(page, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { filterMode = BitmapShader.FILTER_MODE_LINEAR } }
        shader.setInputShader("page", input())
        shader.setInputShader("pageSoft", input())
        shader.setFloatUniform("size", WARM_PX.toFloat(), WARM_PX.toFloat())
        shader.setFloatUniform("origin", 0f, 0f)
        shader.setFloatUniform("radius", WARM_PX / 4f)
        shader.setFloatUniform("dp", 1f)
        shader.setFloatUniform("edgeDp", 2f)
        shader.setFloatUniform("rtl", 1f)
        ShaderWarmDraw.draw(WARM_PX, listOf(Paint().apply { this.shader = shader; alpha = 128 }, Paint().apply { this.shader = shader }))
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
