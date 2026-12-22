package com.nuvio.tv.ui.v2.components

import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlinx.coroutines.launch

/**
 * The Obsidian accent's focus ring, "prism glint": a cut edge lit from the upper left (cool hair outside, white core,
 * warm hair inside) and two glints that split into blue and amber along the line. Each time focus lands the glints
 * sweep a third of the way round, bright and wide at first and settling to their resting size, then everything is still. Shapes and shaders are made once per
 * size; while drawing the canvas is moved to each glint, so no shader is ever rebuilt.
 */
internal object ObsidianPrismRing {
    internal const val ARRIVE_MS = 850
    internal const val TRAVEL = .34f
    /** Landings closer than this are a held key's repeats: the ring snaps instead of sweeping. */
    internal const val HELD_MS = 250L
    private const val SPLIT_DP = 22f
    private var lastArrival = 0L

    /** Where along the ring (0..1) the first glint sits: the item's own start, [TRAVEL] of the way back until it has arrived. */
    internal fun phase(start: Float, arrived: Float): Float = start + (1f - arrived) * TRAVEL

    /** Glint size: a quarter of the item's short side, kept between 18 and 52 dp. */
    internal fun glintRadius(width: Float, height: Float, dp: Float): Float =
        (min(width, height) * .27f).coerceIn(18f * dp, 52f * dp)

    /** The arrival flash: brighter at the start of the sweep. */
    internal fun flash(arrived: Float): Float = 1f + .9f * (1f - arrived)

    /** The white core is wider while it sweeps and narrows to its resting width as it settles. */
    internal fun grow(arrived: Float): Float = 1f + .8f * (1f - arrived)

    /** Sweep progress for [t] 0..1 of [ARRIVE_MS]: quick off the mark, a long soft settle. */
    internal fun ease(t: Float): Float = 1f - (1f - t) * (1f - t)

    /** Points along a rounded rectangle's outline, clockwise from the top of its top-right corner. */
    internal class Perimeter(left: Float, top: Float, right: Float, bottom: Float, radius: Float) {
        private val xs: FloatArray
        private val ys: FloatArray
        private val lengths: FloatArray
        val length: Float

        init {
            val r = radius.coerceIn(0f, max(0f, min(right - left, bottom - top) / 2f))
            val corners = arrayOf(
                floatArrayOf(right - r, top + r, (-PI / 2).toFloat()),
                floatArrayOf(right - r, bottom - r, 0f),
                floatArrayOf(left + r, bottom - r, (PI / 2).toFloat()),
                floatArrayOf(left + r, top + r, PI.toFloat())
            )
            val px = ArrayList<Float>()
            val py = ArrayList<Float>()
            for (c in corners) for (i in 0..8) {
                val a = c[2] + (PI / 2).toFloat() * i / 8f
                px += c[0] + r * cos(a); py += c[1] + r * sin(a)
            }
            px += px[0]; py += py[0]
            xs = px.toFloatArray(); ys = py.toFloatArray()
            lengths = FloatArray(xs.size)
            for (i in 1 until xs.size) lengths[i] = lengths[i - 1] + hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1])
            length = lengths.last()
        }

        private val leftMiddle by lazy(LazyThreadSafetyMode.NONE) { findSideMiddle(1) }
        private val rightMiddle by lazy(LazyThreadSafetyMode.NONE) { findSideMiddle(-1) }

        /** Where (0..1) the middle of the left side (+1) or of the right side (-1) sits. */
        fun sideMiddle(side: Int): Float = if (side >= 0) leftMiddle else rightMiddle

        private fun findSideMiddle(side: Int): Float {
            var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE; var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
            for (i in xs.indices) { minX = min(minX, xs[i]); maxX = max(maxX, xs[i]); minY = min(minY, ys[i]); maxY = max(maxY, ys[i]) }
            val tx = if (side >= 0) minX else maxX
            val ty = (minY + maxY) / 2f
            var best = 0
            var bestD = Float.MAX_VALUE
            for (i in 0 until xs.size - 1) {
                val d = hypot(xs[i] - tx, ys[i] - ty)
                if (d < bestD) { bestD = d; best = i }
            }
            val j = if (best + 1 < xs.size) best + 1 else best
            val span = hypot(xs[j] - xs[best], ys[j] - ys[best]).takeIf { it > 0f } ?: 1f
            val f = (((ty - ys[best]) * (ys[j] - ys[best]) + (tx - xs[best]) * (xs[j] - xs[best])) / (span * span)).coerceIn(0f, 1f)
            return (lengths[best] + (lengths[j] - lengths[best]) * f) / length
        }

        fun at(u: Float, out: FloatArray) {
            val d = (((u % 1f) + 1f) % 1f) * length
            var i = 1
            while (i < lengths.size - 1 && lengths[i] < d) i++
            val span = (lengths[i] - lengths[i - 1]).takeIf { it > 0f } ?: 1f
            val f = (d - lengths[i - 1]) / span
            out[0] = xs[i - 1] + (xs[i] - xs[i - 1]) * f
            out[1] = ys[i - 1] + (ys[i] - ys[i - 1]) * f
        }
    }

    /**
     * Arrival state for one item. Nothing runs while the item rests: the arrival is noticed while drawing, and only the
     * slide itself runs a short frame loop, so an unfocused item costs no coroutine and no state observer.
     */
    class Glint internal constructor(
        private val scope: kotlinx.coroutines.CoroutineScope,
        internal val slide: Boolean,
        private val totalMs: Int = ARRIVE_MS
    ) {
        internal val arrived = androidx.compose.runtime.mutableFloatStateOf(1f)
        /** Time since focus landed, the full length once settled: the other rings read their moment of light from it. */
        internal val elapsed = androidx.compose.runtime.mutableFloatStateOf(totalMs.toFloat())
        /** The side the move came from (FocusArrival), 0 when nothing recent says. */
        internal var side = 0
            private set
        /** Each item's glints start at their own place, so neighbouring rings never look stamped. */
        internal val start = kotlin.random.Random.nextFloat()
        private var wasFocused = false
        private var lastLanding = 0
        private var job: kotlinx.coroutines.Job? = null

        /**
         * Called while drawing with the item's focus; starts the sweep on arrival, snaps when a key is held. [landing] goes
         * up each time a ring shared by a whole row lands on another card while staying focused.
         */
        fun observe(focused: Boolean, landing: Int = 0) {
            val landed = focused && landing != lastLanding
            lastLanding = landing
            if (focused == wasFocused && !landed) return
            wasFocused = focused
            if (!focused) { job?.cancel(); return }
            val time = android.os.SystemClock.uptimeMillis()
            val held = time - lastArrival < HELD_MS
            lastArrival = time
            side = FocusArrival.recent(time)
            job?.cancel()
            if (!slide || held) { arrived.floatValue = 1f; elapsed.floatValue = totalMs.toFloat(); return }
            arrived.floatValue = 0f
            elapsed.floatValue = 0f
            job = scope.launch {
                val begin = androidx.compose.runtime.withFrameMillis { it }
                while (true) {
                    val ms = androidx.compose.runtime.withFrameMillis { (it - begin).toFloat() }.coerceAtMost(totalMs.toFloat())
                    arrived.floatValue = ease((ms / ARRIVE_MS).coerceIn(0f, 1f))
                    elapsed.floatValue = ms
                    if (ms >= totalMs) break
                }
            }
        }
    }

    /** Every focus style and item sweeps on landing; a box without the rich ring places plain glints and never sweeps. */
    internal fun sweeps(rich: Boolean): Boolean = rich

    /**
     * The full ring (coloured glints that sweep on landing) at every quality level; only a low-memory box keeps plain
     * white glints that stay put. The ring is drawn on the focused item alone and snaps when a key is held.
     */
    internal fun richRingFor(lowRamDevice: Boolean): Boolean = !lowRamDevice

    @androidx.compose.runtime.Composable
    fun rememberRichRing(): Boolean {
        val context = androidx.compose.ui.platform.LocalContext.current
        return androidx.compose.runtime.remember(context) {
            richRingFor(context.getSystemService(android.app.ActivityManager::class.java)?.isLowRamDevice == true)
        }
    }

    /** The glint state for an item. [slide] false (Performance level) places the glints without moving. */
    @Composable
    fun rememberGlint(slide: Boolean, totalMs: Int = ARRIVE_MS): Glint {
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        return remember(scope, slide, totalMs) { Glint(scope, slide, totalMs) }
    }

    /** Shapes and shaders for one item size: one shader per glint and spot, so a resting ring never rebuilds one. */
    class Drawing internal constructor(
        private val dark: Outline, private val darkStroke: Stroke,
        private val lines: List<Triple<Outline, Brush, Stroke>>,
        private val glintPaths: List<android.graphics.Path>,
        private val perimeter: Perimeter,
        private val split: Float,
        private val spots: Array<RadialGradient>,
        private val spotWidths: FloatArray,
        private val rich: Boolean
    ) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
        }
        private val point = FloatArray(2)
        private val placed = Array(spots.size) { android.graphics.Matrix() }

        /** [fade] follows the focus fade in and out (1 when settled). */
        fun DrawScope.draw(glint: Glint, fade: Float = 1f) {
            if (fade <= 0f) return
            drawOutline(dark, Color.Black, alpha = .40f * fade, style = darkStroke)
            lines.forEach { (outline, brush, stroke) -> drawOutline(outline, brush, alpha = fade, style = stroke) }
            val arrived = glint.arrived.floatValue
            // From the side the move came from: the glints enter there and travel a third of the way round.
            val phase = if (glint.side != 0) perimeter.sideMiddle(glint.side) + glint.side * TRAVEL * arrived
                else phase(glint.start, arrived)
            val flash = flash(arrived)
            val grow = grow(arrived)
            drawIntoCanvas { canvas ->
                val c = canvas.nativeCanvas
                for (g in 0..1) {
                    val u = phase + g * .43f
                    val strength = flash * (if (g == 0) 1f else .8f) * fade
                    val slot = g * 4
                    if (rich) {
                        spot(c, slot, 0, u - split, min(1f, strength), 1)
                        spot(c, slot + 1, 1, u + split, min(1f, .95f * strength), 2)
                        spot(c, slot + 2, 2, u, .22f * strength, 0, grow)
                    }
                    spot(c, slot + 3, 3, u, min(1f, strength), 0, grow)
                }
            }
        }

        private fun spot(c: android.graphics.Canvas, slot: Int, kind: Int, u: Float, alpha: Float, pathIndex: Int, widen: Float = 1f) {
            perimeter.at(u, point)
            val x = point[0]
            val y = point[1]
            paint.shader = spots[slot]
            paint.strokeWidth = spotWidths[kind] * widen
            paint.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
            // The spot's light moves to the glint; the path stays where it is, so nothing is copied per frame.
            placed[slot].setTranslate(x, y)
            spots[slot].setLocalMatrix(placed[slot])
            c.drawPath(glintPaths[pathIndex], paint)
        }
    }

    private fun grown(outline: Outline, by: Float): Outline = when (outline) {
        is Outline.Rounded -> Outline.Rounded(ObsidianGlass.inset(outline.roundRect, -by))
        else -> Outline.Rectangle(outline.bounds.inflate(by))
    }

    private fun lit(left: Float, top: Float, right: Float, bottom: Float, rgb: Int, near: Float, far: Float): Brush {
        val c = Color(0xFF000000.toInt() or rgb)
        return Brush.linearGradient(
            0f to c.copy(alpha = near), .5f to c.copy(alpha = (near + far) / 2f), 1f to c.copy(alpha = far),
            start = Offset(left, top), end = Offset(right, bottom)
        )
    }

    private fun spotShader(radius: Float, rgb: Int): RadialGradient {
        fun a(v: Float) = ((v * 255f).toInt() shl 24) or rgb
        return RadialGradient(0f, 0f, radius, intArrayOf(a(1f), a(.95f), a(.35f), a(0f)), floatArrayOf(0f, .16f, .5f, 1f), Shader.TileMode.CLAMP)
    }

    /** [rich] false (Performance level) keeps the lit lines and draws each glint as one white spot. */
    fun build(shape: Shape, size: androidx.compose.ui.geometry.Size, layoutDirection: androidx.compose.ui.unit.LayoutDirection,
              density: androidx.compose.ui.unit.Density, offsetDp: Float, rich: Boolean): Drawing {
        val dp = density.density
        val base = shape.createOutline(size, layoutDirection, density)
        val o = offsetDp * dp
        val ring = grown(base, o)
        val b = ring.bounds
        val radius = (ring as? Outline.Rounded)?.roundRect?.topLeftCornerRadius?.x ?: 0f
        val lines = listOf(
            Triple(grown(base, o + 1.3f * dp), lit(b.left, b.top, b.right, b.bottom, 0x84B6FF, .50f, .08f), Stroke(1f * dp)),
            Triple(ring, lit(b.left, b.top, b.right, b.bottom, 0xFFFFFF, .92f, .34f), Stroke(1.5f * dp)),
            Triple(grown(base, o - 1.3f * dp), lit(b.left, b.top, b.right, b.bottom, 0xFFBA74, .42f, .07f), Stroke(1f * dp))
        )
        fun path(by: Float) = Path().apply { addOutline(grown(base, o + by)) }.asAndroidPath()
        val glintPaths = listOf(path(0f), path(.5f * dp), path(-.5f * dp))
        val r = glintRadius(size.width, size.height, dp)
        val perimeter = Perimeter(b.left, b.top, b.right, b.bottom, radius)
        fun set() = arrayOf(spotShader(r * .95f, 0x468CFF), spotShader(r * .95f, 0xFF963C), spotShader(r * .8f, 0xFFFFFF), spotShader(r * .7f, 0xFFFFFF))
        return Drawing(
            dark = ring, darkStroke = Stroke(3.2f * dp), lines = lines, glintPaths = glintPaths,
            perimeter = perimeter,
            split = SPLIT_DP * dp / max(1f, perimeter.length),
            spots = set() + set(),
            spotWidths = floatArrayOf(2.8f * dp, 2.8f * dp, 5f * dp, 2.4f * dp),
            rich = rich
        )
    }

    fun CacheDrawScope.prismRing(shape: Shape, offsetDp: Float, rich: Boolean): Drawing =
        build(shape, size, layoutDirection, this, offsetDp, rich)
}
