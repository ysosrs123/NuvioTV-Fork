package com.nuvio.tv.ui.v2.components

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
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalView
import com.nuvio.tv.ui.components.PageStill
import com.nuvio.tv.ui.components.PageStillSink
import com.nuvio.tv.ui.components.SoftStill
import com.nuvio.tv.ui.v2.appearance.LiquidTint
import com.nuvio.tv.ui.v2.quality.VisualQualityTier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.min

/** Liquid Glass panels and menus: clear glass over a lightly blurred page, the two-sided light line and the tint. */
internal object LiquidGlass {
    /** Liquid Glass has no Frost row: the page is only lightly blurred, so the glass reads clear. */
    const val BLUR_PERCENT = 40

    /** The body's strength over a blurred page; without blur the body stays as solid as the other looks', for the text. */
    fun bodyAlpha(role: GlassRole, frosted: Boolean, solid: Float): Float = if (!frosted) solid else when (role) {
        GlassRole.MODAL -> if (ClearGlass.on) ClearGlass.PANEL_ALPHA else .50f
        GlassRole.NAVIGATION, GlassRole.CONTROL -> .40f
        GlassRole.HUD, GlassRole.TOOLTIP -> .70f
        else -> if (ClearGlass.on) ClearGlass.PANEL_ALPHA else .42f
    }
}

/**
 * A Liquid Glass pane drawn on its own, for surfaces that do not go through nuvioGlass: Nuvio Original's pop-ups and the
 * notice pill in both interfaces. A smoked body in the Glass colour and the light line on every box; on strong boxes the
 * lens over it, made once when the pane opens, only in a window of its own ([capsule] for the pill: all rim, looking
 * through a still of the page that is taken only while the pill is shown).
 */
@Composable
internal fun Modifier.liquidPane(shape: Shape, tint: Color?, bodyAlpha: Float, lensOn: Boolean, capsule: Boolean = false): Modifier {
    val lens = LiquidLens.rememberLens(lensOn, tint, capsule)
    val backdrop = LocalPopupGlassBackdrop.current
    val peeking = capsule && lens != null
    DisposableEffect(backdrop, peeking) {
        if (peeking) backdrop?.peek()
        onDispose { if (peeking) backdrop?.unpeek() }
    }
    if (!capsule) LaunchedEffect(lensOn) {
        if (!lensOn) LiquidLens.trace { "off for this pane: level, blur or playback, allowed=${LiquidLens.allowed()}" }
    }
    val body = LiquidTint.playerSmoke(tint, bodyAlpha)
    return (if (lens != null) then(lens.tracking) else this).drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val radius = (outline as? Outline.Rounded)?.roundRect?.topLeftCornerRadius?.x ?: 0f
        val edge = with(ObsidianGlass) { cutEdge(shape, ClearGlass.edge()) }
        onDrawWithContent {
            if (lens?.coversAll == true) {
                // Nothing under the finished lens shows.
            } else if (lens != null && !capsule && lens.standsIn) {
                // The page shows through from another window, where the tint cannot reach it; the shared still brings it in.
                val page = backdrop?.pageStill?.still
                if (page != null) with(lens) { drawPageUnder(page, outline) }
                with(LiquidLens) { drawStandIn(outline, tint, solid = page != null) }
            } else drawOutline(outline, body)
            if (lens != null) with(lens) { drawLens(radius) }
            drawContent()
            val edgeShown = 1f - (lens?.shown?.value ?: 0f)
            if (edgeShown > 0f) with(ObsidianGlass) { drawCutEdge(edge, edgeShown) }
        }
    }
}

/** Whether the lens may open for a pane right now, read from the box's level and playback. */
@Composable
internal fun liquidLensOn(): Boolean {
    val playback = com.nuvio.tv.ui.v2.appearance.LocalResolvedAppearance.current?.playbackActive == true || ObsidianGlass.inPlayer()
    return LiquidLens.on(Build.VERSION.SDK_INT, com.nuvio.tv.ui.v2.quality.LocalGlassTokens.current.liveBlur,
        com.nuvio.tv.ui.v2.quality.LocalVisualQuality.current.tier, GlassRole.MODAL, playback)
}

/**
 * Arc Lens: on Android 13 boxes at the Maximum level a Liquid Glass pop-up bends the page behind it like a thick piece
 * of clear glass. It looks through a sharper still of the page taken as the pop-up is asked for (PageStill), as a
 * paint shader that runs only when the pop-up redraws: one read in the middle, the bending and the colour split only in
 * the rim band. Nothing is copied from the screen and nothing is worked out while the screen is still. Until the still
 * is ready a pop-up has the darkening of the lens's middle, so only its rim changes; where the lens cannot run it keeps
 * the Liquid Glass panel with its light line.
 */
internal object LiquidLens {
    const val ENABLED = true
    private const val SLOW_MS = 8L
    private const val SLOW_FRAMES = 2
    private const val SLOW_LIMIT = 2
    private const val FAIL_LIMIT = 3
    private const val MAX_SCREEN_SHARE = .5f
    /** At Enhanced only small pop-ups on a screen no bigger than 1080p take the lens. */
    private const val ENHANCED_SCREEN_SHARE = .25f
    private const val ENHANCED_MAX_SCREEN = 1920L * 1080L
    /** Off until the first-open stall work and an AM9 1080p measurement; `adb shell setprop debug.arc.lensenhanced 1` turns it on. */
    internal const val ENHANCED_LENS = false
    private val enhancedOn: Boolean by lazy {
        ENHANCED_LENS || runCatching {
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                .invoke(null, "debug.arc.lensenhanced") as? String
        }.getOrNull() == "1"
    }
    private const val POSITION_FRAMES = 10
    private const val WATCH_FRAMES = 12
    internal const val FADE_MS = 220
    /** The pop-up's own entrance: the rim waits for it to end. */
    internal const val ENTRANCE_MS = 250L
    /** How long a pop-up stands in for a lens whose picture does not come. */
    private const val STILL_WAIT_MS = 1500L
    /** The live blur under a pop-up that is waiting for its lens, about as soft as the lens's own picture. */
    const val STAND_IN_BLUR_DP = 6f
    private const val WARM_PX = 16

    /** The bending band and its pull: rows start 24 dp in, so only their very ends sit on the bend. */
    const val BAND_DP = 30f
    const val REACH_DP = 30f
    /** The colour split at the outer edge of the band, growing from nothing at its inner edge: a hint on bright edges. */
    const val SPLIT = .04f
    /** The colour lift (saturation) of the picture seen through the glass. */
    const val LIFT = 1.3f
    /** The slight magnification of the middle. */
    const val ZOOM = 1.03f
    /** How far the glass darkens the picture: in the middle and at the rim. Bright art darkens the middle further. */
    const val MIDDLE = .52f
    const val RIM = .12f
    /** The notice pill: all rim, a little more magnified and clearer. */
    const val CAPSULE_ZOOM = 1.08f
    const val CAPSULE_REACH = 1.2f
    const val CAPSULE_MIDDLE = .30f
    const val CAPSULE_RIM = .06f
    /** What the glass darkens towards, in the shader and in the panel standing in for it. */
    private const val SHADE_R = .05f
    private const val SHADE_G = .055f
    private const val SHADE_B = .065f

    @Volatile private var slowOpens = 0
    @Volatile private var failures = 0
    @Volatile private var warmed = false

    fun gate(sdk: Int, liveBlur: Boolean, tier: VisualQualityTier, role: GlassRole, playback: Boolean, enhanced: Boolean = enhancedOn): Boolean =
        sdk >= Build.VERSION_CODES.TIRAMISU && liveBlur && role == GlassRole.MODAL && !playback &&
            (tier == VisualQualityTier.MAXIMUM || (enhanced && tier == VisualQualityTier.ENHANCED))

    fun on(sdk: Int, liveBlur: Boolean, tier: VisualQualityTier, role: GlassRole, playback: Boolean): Boolean =
        ENABLED && gate(sdk, liveBlur, tier, role, playback) && allowed()

    /** The lens stays off for the session after two slow openings or three failures; a pop-up never waits for it. */
    fun allowed(): Boolean = failures < FAIL_LIMIT && slowOpens < SLOW_LIMIT

    /** Panes over half the screen (full-screen synopsis, comments) keep the panel: their lens would cost too much. */
    fun fits(paneWidth: Int, paneHeight: Int, screenWidth: Int, screenHeight: Int, enhanced: Boolean = false): Boolean {
        val screen = screenWidth.toLong() * screenHeight
        if (paneWidth <= 0 || paneHeight <= 0 || (enhanced && screen > ENHANCED_MAX_SCREEN)) return false
        return paneWidth.toLong() * paneHeight <= (screen * if (enhanced) ENHANCED_SCREEN_SHARE else MAX_SCREEN_SHARE).toLong()
    }

    /** A frame that took more than 8 ms over its budget. */
    internal fun slowFrame(intervalNanos: Long, budgetNanos: Long): Boolean = intervalNanos - budgetNanos > SLOW_MS * 1_000_000L

    /** An opening counts as slow when two of the frames while the lens fades in run late. */
    internal fun slowOpen(intervals: List<Long>, budgetNanos: Long): Boolean = intervals.count { slowFrame(it, budgetNanos) } >= SLOW_FRAMES

    internal fun recordOpen(slow: Boolean) {
        if (slow) slowOpens++
    }

    internal fun recordFailure() {
        failures++
    }

    /** A program the device cannot compile will not compile next time either, so the first failure ends the lens. */
    internal fun <T> compiled(make: () -> T): T = try {
        make()
    } catch (failure: IllegalArgumentException) {
        failures = FAIL_LIMIT
        throw failure
    }

    /** The rim's entrance is counted from the pop-up's first frame when that is known, so it never lands with the page step. */
    internal fun entranceFrom(asked: Long, panelShownAt: Long, panelRamp: Boolean): Long =
        if (panelRamp && panelShownAt > asked) panelShownAt else asked

    /** Where the lens stops, for a box check: adb shell setprop log.tag.LiquidLens DEBUG */
    internal inline fun trace(message: () -> String) {
        if (android.util.Log.isLoggable("LiquidLens", android.util.Log.DEBUG)) android.util.Log.d("LiquidLens", message())
    }

    internal fun resetForTest() {
        slowOpens = 0
        failures = 0
    }

    /** The bending band in pixels for a pane whose shorter half side is [halfMin]: never past the middle. */
    internal fun band(halfMin: Float, dp: Float, capsule: Boolean): Float = if (capsule) halfMin else min(BAND_DP * dp, halfMin)

    internal fun reach(halfMin: Float, dp: Float, capsule: Boolean): Float =
        min(REACH_DP * dp * (if (capsule) CAPSULE_REACH else 1f), halfMin * .75f)

    /** The body of a pop-up waiting for its lens: the lens's darkening of its middle, so only the rim changes later. */
    internal fun standIn(tint: Color?): Color =
        if (castMode(tint) == 2f) Color.Black.copy(alpha = 1f - (1f - MIDDLE) * .30f) else Color(SHADE_R, SHADE_G, SHADE_B, MIDDLE)

    /** What a colour cast multiplies the lens's middle by, as in the shader; null for no cast. */
    internal fun standInCast(tint: Color?): Color? {
        if (tint == null || castMode(tint) != 1f) return null
        val hue = LiquidTint.hue(tint)
        fun part(value: Float) = ((1f + (value - 1f) * .44f) * .86f).coerceIn(0f, 1f)
        return Color(part(hue[0]), part(hue[1]), part(hue[2]))
    }

    /** [solid] where a blurred page lies under the fill: taking colour out of a see-through pane would add grey. */
    internal fun DrawScope.drawStandIn(outline: Outline, tint: Color?, solid: Boolean) {
        drawOutline(outline, standIn(tint))
        val cast = standInCast(tint) ?: return
        // Half the colour out, then the cast, in the shader's order.
        if (solid) drawOutline(outline, Color.Gray, alpha = .5f, blendMode = BlendMode.Saturation)
        drawOutline(outline, cast, blendMode = BlendMode.Modulate)
    }

    /** The tint's part in the shader: 0 none, 1 a colour cast, 2 smoked black. */
    internal fun castMode(tint: Color?): Float = when {
        tint == null -> 0f
        LiquidTint.isBlack(tint) -> 2f
        else -> 1f
    }

    class Lens internal constructor(
        internal val capsule: Boolean, private val screenWidth: Int, private val screenHeight: Int, internal val enhanced: Boolean = false
    ) {
        internal val shown = Animatable(0f)
        /** False once the pane is known to get no lens, so it goes back to the usual panel. */
        internal var standsIn by mutableStateOf(true)
        /** The lens and its middle have finished fading in: from here the pane is opaque and stands still. */
        internal var settled by mutableStateOf(false)
        /** Nothing under the pane can be seen any more, so the stand-in and the live blur aren't drawn. */
        internal val coversAll: Boolean get() = !capsule && settled
        internal var screenX = Float.NaN
        internal var screenY = 0f
        internal var width = 0
        internal var height = 0
        private var shader: Any? = null
        private var face: Any? = null
        private var page: PageStill? = null
        private var tint: Color? = null
        private var ready by mutableStateOf(false)
        private val paint = Paint()
        private val matrix = Matrix()
        private val shape = FloatArray(6) { Float.NaN }
        /** The middle's darkening read from the art under the pane (GlassDensity); unset keeps [MIDDLE]. */
        internal var middle = Float.NaN
            private set
        /** The middle as drawn: from the stand-in's [MIDDLE] to [middle], so the lens never lands with a step. */
        internal val middleShown = Animatable(Float.NaN)

        /** Original's see-through stand-in: the soft page still inside the pane, so its tint has a page to act on. */
        internal fun DrawScope.drawPageUnder(page: PageStill, outline: Outline) {
            if (screenX.isNaN()) return
            val clip = androidx.compose.ui.graphics.Path().apply { addOutline(outline) }
            clipPath(clip) {
                drawImage(page.soft, dstOffset = androidx.compose.ui.unit.IntOffset(
                    kotlin.math.round(page.left - screenX).toInt(), kotlin.math.round(page.top - screenY).toInt()),
                    dstSize = androidx.compose.ui.unit.IntSize(page.width, page.height),
                    filterQuality = androidx.compose.ui.graphics.FilterQuality.Low)
            }
        }

        internal val tracking: Modifier = Modifier.onGloballyPositioned {
            val p = it.positionOnScreen()
            screenX = p.x
            screenY = p.y
            width = it.size.width
            height = it.size.height
            // Known before the first draw, so a pane too big for the lens never shows the stand-in.
            if (!fits(width, height, screenWidth, screenHeight, enhanced)) standsIn = false
        }

        @RequiresApi(Build.VERSION_CODES.TIRAMISU)
        internal fun attach(made: RuntimeShader, still: PageStill, tint: Color?) {
            val faceImage = still.face ?: return
            val faceShader = BitmapShader(faceImage.asAndroidBitmap(), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                filterMode = BitmapShader.FILTER_MODE_LINEAR
            }
            setCast(made, tint)
            if (!capsule && GlassDensity.on && width > 0 && !screenX.isNaN()) {
                middle = GlassDensity.bodyFor(GlassDensity.sample(faceImage.asAndroidBitmap(),
                    GlassDensity.points(screenX, screenY, width.toFloat(), height.toFloat()), still.left, still.top, still.width, still.height),
                    GlassDensity.LENS_SHADE)
            }
            this.tint = tint
            face = faceShader
            page = still
            shader = made
            paint.shader = made
            ready = true
        }

        fun DrawScope.drawLens(radius: Float) {
            if (!ready || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
            val s = shader as? RuntimeShader ?: return
            val f = face as? BitmapShader ?: return
            val still = page ?: return
            val faceImage = still.face ?: return
            val w = size.width
            val h = size.height
            if (shape[0] != w || shape[1] != h || shape[2] != radius || shape[3] != screenX || shape[4] != screenY || shape[5] != density) {
                shape[0] = w; shape[1] = h; shape[2] = radius; shape[3] = screenX; shape[4] = screenY; shape[5] = density
                matrix.setScale(still.width / faceImage.width.toFloat(), still.height / faceImage.height.toFloat())
                matrix.postTranslate(still.left - screenX, still.top - screenY)
                f.setLocalMatrix(matrix)
                s.setInputShader("face", f)
                setShape(s, w, h, radius, density, capsule)
            }
            val m = middleShown.value
            if (!m.isNaN()) s.setFloatUniform("middle", m)
            s.setFloatUniform("reveal", shown.value)
            drawIntoCanvas { it.nativeCanvas.drawRect(0f, 0f, w, h, paint) }
        }
    }

    /**
     * The lens for a pop-up pane (or, with [capsule], the notice pill). Decided once, when the pane opens: a later drop in
     * the quality level leaves this pane as it is and turns the lens off for the next one, so nothing flashes.
     */
    @Composable
    fun rememberLens(on: Boolean, tint: Color?, capsule: Boolean = false): Lens? {
        val backdrop = LocalPopupGlassBackdrop.current
        // The pill looks through the bare page, so it takes no lens while a pop-up covers the page.
        // A pop-up takes none while a trailer plays, as there is no still of a moving page.
        val openedTier = com.nuvio.tv.ui.v2.quality.LocalVisualQuality.current.tier
        // At Enhanced only pop-ups take the lens; the notice pill keeps it for Maximum.
        val opened = remember { on && (!capsule || openedTier == VisualQualityTier.MAXIMUM) &&
            if (capsule) (backdrop?.covers ?: 0) == 0 else (backdrop?.liveTrailers ?: 0) == 0 }
        if (!opened || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        val view = LocalView.current
        if (!remember(view) { inOwnWindow(view).also { own -> if (!own) trace { "off: the pane is in the page's window" } } }) return null
        val sink = backdrop?.pageStill
        if (sink == null) {
            remember { trace { "off: no page to look through" } }
            return null
        }
        val lens = remember {
            val screen = view.resources.displayMetrics
            Lens(capsule, screen.widthPixels, screen.heightPixels, enhanced = !capsule && openedTier == VisualQualityTier.ENHANCED)
        }
        val openedTint = remember { tint }
        LaunchedEffect(lens) {
            trace { "opening: covers=${backdrop?.covers} trailers=${backdrop?.liveTrailers}" }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) openLens(lens, sink, openedTint, view, this) { backdrop?.covers ?: 0 }
        }
        return lens
    }

    /**
     * Makes the program, waits for the pane's place and the page still, and only then asks for the face (when the
     * pane fits). The slow-opening watch covers just the lens's own fade-in.
     */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private suspend fun openLens(
        lens: Lens, sink: PageStillSink, tint: Color?, view: android.view.View, scope: kotlinx.coroutines.CoroutineScope, covers: () -> Int
    ) {
        val asked = android.os.SystemClock.uptimeMillis()
        var attached = false
        try {
            val made = try {
                withContext(Dispatchers.Default) { program() }
            } catch (e: CancellationException) {
                throw e
            } catch (failure: Throwable) {
                android.util.Log.w("LiquidLens", "lens not made, panel kept", failure)
                recordFailure()
                return
            }
            var waited = 0
            while (waited < POSITION_FRAMES && (lens.screenX.isNaN() || lens.width <= 0 || lens.height <= 0)) {
                withFrameNanos { }
                waited++
            }
            if (lens.screenX.isNaN()) {
                trace { "stopped: the pane was never placed" }
                return
            }
            val screen = view.resources.displayMetrics
            if (!fits(lens.width, lens.height, screen.widthPixels, screen.heightPixels, lens.enhanced)) {
                trace { "stopped: pane ${lens.width}x${lens.height} too big for the screen" }
                return
            }
            if (!lens.capsule) {
                withFrameNanos { }
                if (covers() == 0) {
                    trace { "stopped: the pane covers no page" }
                    return
                }
            }
            trace { "waiting for the page still" }
            val page = withTimeoutOrNull(STILL_WAIT_MS) { snapshotFlow { sink.still }.filterNotNull().first() } ?: return
            if (!fits(lens.width, lens.height, page.width, page.height, lens.enhanced)) {
                trace { "stopped: pane ${lens.width}x${lens.height} too big for page ${page.width}x${page.height}" }
                return
            }
            trace { "waiting for the face" }
            sink.wantFace()
            try {
                val still = withTimeoutOrNull(STILL_WAIT_MS) {
                    snapshotFlow { sink.still?.takeIf { it.face != null } }.filterNotNull().first()
                } ?: return
                try {
                    lens.attach(made, still, tint)
                } catch (e: CancellationException) {
                    throw e
                } catch (failure: Throwable) {
                    android.util.Log.w("LiquidLens", "lens not attached, panel kept", failure)
                    recordFailure()
                    return
                }
                attached = true
                val easing = if (lens.middle.isNaN()) null else scope.launch {
                    lens.middleShown.snapTo(MIDDLE)
                    lens.middleShown.animateTo(lens.middle, tween(GlassDensity.EASE_MS))
                }
                val from = entranceFrom(asked, sink.panelShownAt, SoftStill.panelRampOn)
                delay(ENTRANCE_MS - (android.os.SystemClock.uptimeMillis() - from))
                trace { "shown" }
                val budget = (1_000_000_000.0 / (view.display?.refreshRate?.takeIf { it > 1f } ?: 60f)).toLong()
                coroutineScope {
                    launch {
                        val intervals = ArrayList<Long>(WATCH_FRAMES)
                        var last = 0L
                        repeat(WATCH_FRAMES) {
                            withFrameNanos { now ->
                                if (last != 0L) intervals.add(now - last)
                                last = now
                            }
                        }
                        recordOpen(slowOpen(intervals, budget))
                    }
                    lens.shown.animateTo(1f, tween(FADE_MS))
                }
                easing?.join()
                lens.settled = true
            } finally {
                sink.unwantFace()
            }
        } finally {
            if (!attached) lens.standsIn = false
        }
    }

    /** Builds the drawing program on a tiny picture, so the first real pop-up finds it ready. Once per process. */
    suspend fun warmUp() {
        if (warmed || !allowed()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) warmOnce()
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private suspend fun warmOnce() {
        withContext(Dispatchers.Default) {
            val face = Bitmap.createBitmap(WARM_PX, WARM_PX, Bitmap.Config.ARGB_8888)
            try {
                warmDraw(face)
                warmed = true
            } catch (e: CancellationException) {
                throw e
            } catch (failure: Throwable) {
                android.util.Log.w("LiquidLens", "warm-up skipped", failure)
            } finally {
                face.recycle()
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun program(): RuntimeShader = compiled { RuntimeShader(SHADER) }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun warmDraw(face: Bitmap) {
        val shader = program()
        shader.setInputShader("face", BitmapShader(face, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            filterMode = BitmapShader.FILTER_MODE_LINEAR
        })
        setShape(shader, WARM_PX.toFloat(), WARM_PX.toFloat(), WARM_PX / 4f, 1f, false)
        setCast(shader, null)
        shader.setFloatUniform("reveal", 1f)
        val reader = ImageReader.newInstance(WARM_PX, WARM_PX, PixelFormat.RGBA_8888, 1,
            HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT)
        val node = RenderNode("LiquidLens").apply { setPosition(0, 0, WARM_PX, WARM_PX) }
        val renderer = HardwareRenderer().apply { isOpaque = false }
        try {
            val canvas = node.beginRecording()
            // Both the fading and the settled lens, so neither variant of the program is built during a real opening.
            canvas.drawRect(0f, 0f, WARM_PX.toFloat(), WARM_PX.toFloat(), Paint().apply { this.shader = shader; alpha = 128 })
            canvas.drawRect(0f, 0f, WARM_PX.toFloat(), WARM_PX.toFloat(), Paint().apply { this.shader = shader })
            node.endRecording()
            renderer.setSurface(reader.surface)
            renderer.setContentRoot(node)
            renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
            reader.acquireNextImage()?.close()
        } finally {
            renderer.destroy()
            node.discardDisplayList()
            reader.close()
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun setShape(shader: RuntimeShader, w: Float, h: Float, radius: Float, dp: Float, capsule: Boolean) {
        val halfMin = min(w, h) / 2f
        shader.setFloatUniform("size", w, h)
        shader.setFloatUniform("radius", min(radius, halfMin))
        shader.setFloatUniform("dp", dp)
        shader.setFloatUniform("band", band(halfMin, dp, capsule).coerceAtLeast(1f))
        shader.setFloatUniform("reach", reach(halfMin, dp, capsule))
        shader.setFloatUniform("split", SPLIT)
        shader.setFloatUniform("lift", LIFT)
        shader.setFloatUniform("zoom", if (capsule) CAPSULE_ZOOM else ZOOM)
        shader.setFloatUniform("middle", if (capsule) CAPSULE_MIDDLE else MIDDLE)
        shader.setFloatUniform("rim", if (capsule) CAPSULE_RIM else RIM)
        // A pop-up's middle shows at once and its rim fades in; the pill fades as a whole.
        shader.setFloatUniform("rimOnly", if (capsule) 0f else 1f)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun setCast(shader: RuntimeShader, tint: Color?) {
        val hue = if (tint != null) LiquidTint.hue(tint) else floatArrayOf(1f, 1f, 1f)
        shader.setFloatUniform("hue", hue[0], hue[1], hue[2])
        shader.setFloatUniform("tintMode", castMode(tint))
    }

    /**
     * True when [view] draws in a window of its own (a dialog or popup), so the page still behind it does not hold the
     * pane itself. A pane inside the page would see a magnified ghost of its own content.
     */
    internal fun inOwnWindow(view: android.view.View): Boolean {
        var parent: android.view.ViewParent? = view.parent
        while (parent != null) {
            if (parent is androidx.compose.ui.window.DialogWindowProvider) return true
            parent = parent.parent
        }
        var context = view.context
        while (context is android.content.ContextWrapper) {
            if (context is android.app.Activity) return context.window?.decorView?.let { it !== view.rootView } == true
            context = context.baseContext
        }
        return false
    }

    /** The light falls from the upper left, as on the light line tile, so the two match when the lens fades in. */
    internal val SHADER = """
        uniform shader face;
        uniform float2 size;
        uniform float radius;
        uniform float dp;
        uniform float band;
        uniform float reach;
        uniform float split;
        uniform float lift;
        uniform float zoom;
        uniform float middle;
        uniform float rim;
        uniform float3 hue;
        uniform float tintMode;
        uniform float reveal;
        uniform float rimOnly;

        float boxDistance(float2 p, float2 b, float r) {
            float2 q = abs(p) - b + r;
            return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
        }
        float2 outward(float2 p, float2 b, float r) {
            float2 q = abs(p) - b + r;
            float2 n = (q.x > 0.0 && q.y > 0.0) ? normalize(q) : (q.x > q.y ? float2(1.0, 0.0) : float2(0.0, 1.0));
            return n * float2(p.x < 0.0 ? -1.0 : 1.0, p.y < 0.0 ? -1.0 : 1.0);
        }
        float luma(float3 c) {
            return dot(c, float3(0.2126, 0.7152, 0.0722));
        }
        float slope(float e) {
            float t = clamp(e / band, 0.0, 1.0);
            float z = exp(-1.0 / 0.24);
            return max((exp(-t / 0.24) - z) / (1.0 - z), 0.0);
        }
        float bell(float x, float c, float w) {
            float d = (x - c) / w;
            return exp(-d * d);
        }

        half4 main(float2 xy) {
            float2 b = size * 0.5;
            float2 p = xy - b;
            float e = -boxDistance(p, b, radius);
            float cover = clamp(e + 0.5, 0.0, 1.0);
            if (cover <= 0.0) return half4(0.0);
            float t = smoothstep(0.0, 1.0, clamp(e / band, 0.0, 1.0));
            float inward = rimOnly * t;
            float2 at = b + p / mix(zoom, 1.0, inward);
            float s = 0.0;
            float3 g;
            if (e >= band) {
                g = float3(face.eval(at).rgb);
            } else {
                s = slope(e);
                float2 off = -outward(p, b, max(radius, band * 1.15)) * reach * s;
                float d = split * s;
                g = float3(float(face.eval(at + off * (1.0 - d)).r),
                           float(face.eval(at + off).g),
                           float(face.eval(at + off * (1.0 + d)).b));
            }
            float l = luma(g);
            g = mix(float3(l), g, mix(lift, 1.0, inward));
            float a = mix(rim, middle, t);
            a = min(0.86, a + (1.0 - a) * 0.45 * smoothstep(0.3, 0.75, l) * t * (1.0 - rimOnly));
            g = mix(g, float3($SHADE_R, $SHADE_G, $SHADE_B), a);
            if (tintMode > 1.5) {
                float c = luma(g);
                g = mix(g * 0.30, float3(c * 0.30), 0.55) * (1.0 - 0.35 * s);
            } else if (tintMode > 0.5) {
                float c = luma(g);
                float3 k = mix(float3(c), g, 0.50) * mix(float3(1.0), hue, 0.44) * 0.86;
                g = mix(k, k * hue, 0.14 * s);
            }
            g += float3(0.9, 0.95, 1.0) * 0.07 * s;
            // Further in, it adds less than a tenth of one colour step.
            if (e < 30.0 * dp) {
                float f = dot(outward(p, b, radius), float2(-0.8660254, -0.5));
                float lit = pow(max(f, 0.0), 3.0);
                float far = pow(max(-f, 0.0), 3.0) * 0.7;
                g += bell(e, 0.9 * dp, 0.75 * dp) * (0.16 + 0.72 * (lit + far)) + 0.12 * lit * exp(-e / (5.0 * dp));
            }
            g = clamp(g, 0.0, 1.0);
            float opacity = cover * mix(reveal, 1.0, inward);
            return half4(half3(g * opacity), half(opacity));
        }
    """.trimIndent()
}
