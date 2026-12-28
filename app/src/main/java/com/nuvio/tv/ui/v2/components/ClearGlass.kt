package com.nuvio.tv.ui.v2.components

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
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.tv.ui.v2.quality.VisualQualityTier
import kotlinx.coroutines.launch
import kotlin.math.min

/**
 * Liquid Glass panels in the pop-ups' own glass: the lens's dark shade in place of the grey body and its white sheen,
 * and the lens's light along the edge. On every box and level; at Maximum [PanelRim] also bends the page in the rim.
 */
internal object ClearGlass {
    val Shade = Color(.05f, .055f, .065f)
    /** As dark as the middle of the lens. */
    const val PANEL_ALPHA = LiquidLens.MIDDLE
    /** Over a film nothing blurs what shows through, so the glass stays darker there. */
    const val PLAYER_ALPHA = .78f
    /** Labels and pills are too small for the light line. */
    val EDGE_FROM = 48.dp

    /** `adb shell setprop debug.arc.clearpanels 0` brings the grey panels back, for comparing on a box. */
    val on: Boolean by lazy { property("debug.arc.clearpanels") != "0" }

    fun edge(): EdgeKind = if (on) EdgeKind.CLEAR_LINE else EdgeKind.LIGHT_LINE

    fun tints(role: GlassRole): Boolean = on && role != GlassRole.CONTROL && role != GlassRole.CARD_FOCUS

    fun property(name: String): String? = runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, name) as? String
    }.getOrNull()
}

/** The blurred picture of a page whose background stands still, for the rims of the panels on it. */
internal val LocalPageRimStill = staticCompositionLocalOf<MutableState<BackdropStill?>?> { null }

/**
 * At Maximum on Android 13: a panel's outer [BAND] bends the page behind it, as the pop-ups' lens does. It reads the
 * page's still, so nothing is copied while a list scrolls, and only the four strips along the edge are drawn.
 */
internal object PanelRim {
    /** Off until it has been measured on the boxes. */
    const val ENABLED = false
    val BAND = 30.dp
    /** Smaller cards would be all rim, with their text in it. */
    val SMALLEST: Dp = 96.dp
    const val RIM = .22f
    const val FADE_MS = 200
    private const val FRESH_MS = 400L
    private const val WARM_PX = 8

    private val switchedOn: Boolean by lazy { ENABLED || ClearGlass.property("debug.arc.panelrim") == "1" }

    @Volatile private var program: Any? = null
    @Volatile private var failed = false

    fun on(sdk: Int, look: ArcLook, liveBlur: Boolean, tier: VisualQualityTier, playback: Boolean, switched: Boolean = switchedOn): Boolean =
        switched && ClearGlass.on && !failed && look == ArcLook.LIQUID_GLASS && sdk >= Build.VERSION_CODES.TIRAMISU && liveBlur &&
            tier == VisualQualityTier.MAXIMUM && !playback

    fun fits(width: Float, height: Float, density: Float): Boolean = min(width, height) >= SMALLEST.value * density

    fun fresh(still: BackdropStill): Boolean = SystemClock.uptimeMillis() - still.madeAt < FRESH_MS

    /** Builds the drawing program; off the main thread. */
    fun prepare() {
        if (program != null || failed || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        try {
            program = RuntimeShader(SHADER)
        } catch (failure: Throwable) {
            failed = true
            android.util.Log.w("PanelRim", "rim not made, panels keep their light line", failure)
        }
    }

    /** One draw on a tiny picture, so the first panel does not wait for the graphics driver. */
    @Synchronized
    fun warmUp() {
        if (program != null || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        prepare()
        if (failed) return
        runCatching {
            val picture = android.graphics.Bitmap.createBitmap(WARM_PX, WARM_PX, android.graphics.Bitmap.Config.ARGB_8888)
            val shader = RuntimeShader(SHADER)
            shader.setInputShader("page", BitmapShader(picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP))
            set(shader, WARM_PX.toFloat(), WARM_PX.toFloat(), 2f, 1f, .5f, Color.Transparent, 1f)
            ShaderWarmDraw.draw(WARM_PX, listOf(Paint().apply { this.shader = shader }))
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun set(shader: RuntimeShader, w: Float, h: Float, radius: Float, density: Float, body: Float, tint: Color, shown: Float) {
        val band = band(w, h, density)
        shader.setFloatUniform("size", w, h)
        shader.setFloatUniform("radius", min(radius, min(w, h) / 2f))
        shader.setFloatUniform("band", band)
        shader.setFloatUniform("body", body)
        shader.setFloatUniform("over", tint.red, tint.green, tint.blue, tint.alpha)
        shader.setFloatUniform("shown", shown)
    }

    fun band(w: Float, h: Float, density: Float): Float = min(BAND.value * density, min(w, h) / 2f).coerceAtLeast(1f)

    /** The strips along the edge as left, top, right, bottom: together the whole band, none twice. */
    fun strips(w: Float, h: Float, band: Float): List<FloatArray> = listOf(
        floatArrayOf(0f, 0f, w, band),
        floatArrayOf(0f, h - band, w, h),
        floatArrayOf(0f, band, band, h - band),
        floatArrayOf(w - band, band, w, h - band)
    ).filter { it[2] > it[0] && it[3] > it[1] }

    /** The one program is set anew for each panel; what a panel recorded keeps the values it was drawn with. */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun draw(canvas: android.graphics.Canvas, page: BitmapShader, size: Size, radius: Float, density: Float, body: Float, tint: Color, shown: Float, paint: Paint) {
        val shader = program as? RuntimeShader ?: return
        set(shader, size.width, size.height, radius, density, body, tint, shown)
        shader.setInputShader("page", page)
        paint.shader = shader
        strips(size.width, size.height, band(size.width, size.height, density)).forEach { canvas.drawRect(it[0], it[1], it[2], it[3], paint) }
    }

    /** The lens's rim (LiquidLens.SHADER) without its light, which the edge line draws, fading into the panel's middle. */
    internal val SHADER = """
        uniform shader page;
        uniform float2 size;
        uniform float radius;
        uniform float band;
        uniform float body;
        uniform float4 over;
        uniform float shown;

        half4 main(float2 xy) {
            float2 b = size * 0.5;
            float2 p = xy - b;
            float2 q = abs(p) - b + radius;
            float e = radius - length(max(q, 0.0)) - min(max(q.x, q.y), 0.0);
            if (e <= -0.5 || e >= band) return half4(0.0);
            float u = clamp(e / band, 0.0, 1.0);
            float t = u * u * (3.0 - 2.0 * u);
            float s = max((exp(-u / 0.24) - 0.0155) / 0.9845, 0.0);
            float r = max(radius, band * 1.15);
            float2 k = abs(p) - b + r;
            float2 n = (k.x > 0.0 && k.y > 0.0) ? normalize(k) : (k.x > k.y ? float2(1.0, 0.0) : float2(0.0, 1.0));
            n *= float2(p.x < 0.0 ? -1.0 : 1.0, p.y < 0.0 ? -1.0 : 1.0);
            float2 off = -n * band * s;
            float d = 0.04 * s;
            float3 g = float3(float(page.eval(xy + off * (1.0 - d)).r),
                              float(page.eval(xy + off).g),
                              float(page.eval(xy + off * (1.0 + d)).b));
            float l = dot(g, float3(0.2126, 0.7152, 0.0722));
            g = mix(float3(l), g, mix(1.3, 1.0, t));
            g = mix(g, float3(0.05, 0.055, 0.065), mix($RIM, body, t));
            g = mix(g, over.rgb, over.a) + float3(0.9, 0.95, 1.0) * 0.07 * s;
            float a = clamp(e + 0.5, 0.0, 1.0) * shown * (1.0 - smoothstep(0.7, 1.0, u));
            return half4(half3(clamp(g, 0.0, 1.0) * a), half(a));
        }
    """.trimIndent()
}

/** Draws [PanelRim] over the panel's body and under its content, from [still]; [body] and [tint] are the panel's own. */
internal fun Modifier.panelRim(still: BackdropStill, shape: Shape, body: Float, tint: Color): Modifier =
    then(PanelRimElement(still, shape, body, tint))

private data class PanelRimElement(val still: BackdropStill, val shape: Shape, val body: Float, val tint: Color) : ModifierNodeElement<PanelRimNode>() {
    override fun create() = PanelRimNode(still, shape, body, tint)
    override fun update(node: PanelRimNode) = node.update(still, shape, body, tint)
}

private class PanelRimNode(private var still: BackdropStill, private var shape: Shape, private var body: Float, private var tint: Color) :
    Modifier.Node(), GlobalPositionAwareModifierNode, DrawModifierNode {
    private var x = Float.NaN
    private var y = Float.NaN
    private var page: BitmapShader? = null
    private val matrix = Matrix()
    private val paint = Paint()
    private val shown = Animatable(1f)

    override fun onAttach() = enter()

    private fun enter() {
        if (PanelRim.fresh(still)) coroutineScope.launch {
            shown.snapTo(0f)
            shown.animateTo(1f, tween(PanelRim.FADE_MS)) { invalidateDraw() }
        }
    }

    fun update(nextStill: BackdropStill, nextShape: Shape, nextBody: Float, nextTint: Color) {
        if (nextStill !== still) {
            still = nextStill
            page = null
        }
        shape = nextShape
        body = nextBody
        tint = nextTint
        invalidateDraw()
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        val p = coordinates.positionOnScreen()
        if (p.x == x && p.y == y) return
        x = p.x
        y = p.y
        invalidateDraw()
    }

    override fun ContentDrawScope.draw() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !x.isNaN() && shown.value > 0f && PanelRim.fits(size.width, size.height, density)) {
            val picture = page ?: BitmapShader(still.bitmap.asAndroidBitmap(), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                filterMode = BitmapShader.FILTER_MODE_LINEAR
            }.also { page = it }
            val m = StillBake.mapping(still.pxPerStillPx, still.originX, still.originY, x, y)
            matrix.setScale(m[0], m[0])
            matrix.postTranslate(m[1], m[2])
            picture.setLocalMatrix(matrix)
            val radius = (shape.createOutline(size, layoutDirection, this) as? Outline.Rounded)?.roundRect?.topLeftCornerRadius?.x ?: 0f
            drawIntoCanvas { PanelRim.draw(it.nativeCanvas, picture, size, radius, density, body, tint, shown.value, paint) }
        }
        drawContent()
    }
}
