package com.nuvio.tv.ui.v2.components

import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.KeyEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.nuvio.tv.domain.model.GlintRing
import com.nuvio.tv.domain.model.VisualStyle
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** The ring Glint draws: the look's own unless one was picked by hand. */
internal fun glintRingFor(style: VisualStyle, picked: GlintRing?): GlintRing = picked ?: when (style) {
    VisualStyle.CINEMATIC_GLASS -> GlintRing.FROST
    VisualStyle.PURE_BLACK -> GlintRing.STREAK
    VisualStyle.OBSIDIAN -> GlintRing.PRISM
    // The liquid look (Liquid Glass, which takes over from Pure Liquid Dark).
    else -> GlintRing.LIQUID
}

/** How long each ring's moment of light lasts: the travel, then the fade of the rings whose light goes out. */
internal fun glintTravelMs(ring: GlintRing): Int = when (ring) {
    GlintRing.FROST, GlintRing.LIQUID -> 650
    GlintRing.STREAK -> 480
    GlintRing.PRISM -> ObsidianPrismRing.ARRIVE_MS
}

internal fun glintFadeMs(ring: GlintRing): Int = when (ring) {
    GlintRing.FROST -> 200
    GlintRing.STREAK -> 220
    else -> 0
}

/** The ring a focused item carries: the Glint ring with Glint, and Obsidian's prism with every focus style. */
internal fun focusRingFor(style: VisualStyle, focusStyle: com.nuvio.tv.domain.model.FocusStyle, picked: GlintRing?, accentOverride: Boolean): GlintRing? = when {
    accentOverride -> null
    focusStyle == com.nuvio.tv.domain.model.FocusStyle.GLINT -> glintRingFor(style, picked)
    style == VisualStyle.OBSIDIAN -> GlintRing.PRISM
    else -> null
}

/**
 * The side the last move came from, so a glint can enter from it: +1 when focus moved right (light enters from the
 * left), -1 when it moved left, 0 when nothing recent says (the light then starts where the ring would rest).
 */
internal object FocusArrival {
    private const val RECENT_MS = 400L
    @Volatile private var side = 0
    @Volatile private var at = 0L

    /** When a key that acts on the page last went down, before the page sees it. A held OK counts once. */
    @Volatile var pressedAt = 0L
        private set

    /** Screen sides, so right-to-left needs no flip: the light enters from the edge the move came from. */
    fun onKey(event: KeyEvent) {
        if (event.action != KeyEvent.ACTION_DOWN) return
        val now = android.os.SystemClock.uptimeMillis()
        val moved = sideFor(event.keyCode)
        if (countsAsPress(event.keyCode, event.repeatCount)) pressedAt = now
        if (moved == 0) return
        side = moved
        at = now
    }

    fun recent(now: Long = android.os.SystemClock.uptimeMillis()): Int = if (now - at <= RECENT_MS) side else 0

    /** Volume, mute and the media keys leave the page as it is. */
    internal fun countsAsPress(keyCode: Int, repeatCount: Int): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_MUTE,
        KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE,
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP, KeyEvent.KEYCODE_MEDIA_NEXT,
        KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
        KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD, KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD,
        KeyEvent.KEYCODE_MEDIA_STEP_FORWARD, KeyEvent.KEYCODE_MEDIA_STEP_BACKWARD, KeyEvent.KEYCODE_MEDIA_RECORD,
        KeyEvent.KEYCODE_MEDIA_EJECT, KeyEvent.KEYCODE_MEDIA_CLOSE, KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK -> false
        else -> repeatCount == 0 || sideFor(keyCode) != 0
    }

    internal fun sideFor(keyCode: Int): Int = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_RIGHT -> 1
        KeyEvent.KEYCODE_DPAD_LEFT -> -1
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> 1
        else -> 0
    }
}

/**
 * The Frost glint, the Liquid rim and the Accent streak (the Prism is ObsidianPrismRing). Shapes and shaders are made
 * once per item size; while the light moves only shader positions change, and at rest only the still ring is drawn.
 */
internal class GlintDrawing private constructor(
    private val ring: GlintRing,
    private val rest: List<Triple<Outline, Brush, Stroke>>,
    /** The Liquid rim: rim, colour hairs and inner glow, each lit by one sweep turned towards the light. */
    private val sweeps: List<Sweep>,
    private val path: android.graphics.Path,
    private val track: Track,
    private val spots: Array<RadialGradient>,
    private val spotWidths: FloatArray,
    private val rich: Boolean
) {
    /** Points along the ring by arc length, from the end of the top-left corner, clockwise. */
    internal class Track(left: Float, top: Float, right: Float, bottom: Float, radius: Float) {
        private val r = radius.coerceIn(0f, max(0f, min(right - left, bottom - top) / 2f))
        private val sw = (right - left) - 2 * r
        private val sh = (bottom - top) - 2 * r
        private val q = (PI * r / 2).toFloat()
        private val x = left
        private val y = top
        private val w = right - left
        private val h = bottom - top
        val length = 2 * sw + 2 * sh + 4 * q
        private val segments = floatArrayOf(sw, q, sh, q, sw, q, sh, q)

        /** The middle of the top-left corner, where the light rests. */
        val upperLeft: Float get() = length - q / 2f

        /** The middle of the left side (+1) or of the right side (-1). */
        fun start(side: Int): Float = if (side >= 0) length - q - sh / 2f else sw + q + sh / 2f

        fun at(s0: Float, out: FloatArray) {
            var s = ((s0 % length) + length) % length
            for (i in 0 until 8) {
                val len = segments[i]
                if (s <= len || i == 7) {
                    val f = if (len > 0f) (s / len).coerceIn(0f, 1f) else 0f
                    when (i) {
                        0 -> { out[0] = x + r + s; out[1] = y }
                        2 -> { out[0] = x + w; out[1] = y + r + s }
                        4 -> { out[0] = x + w - r - s; out[1] = y + h }
                        6 -> { out[0] = x; out[1] = y + h - r - s }
                        else -> {
                            val a0 = when (i) { 1 -> -PI / 2; 3 -> 0.0; 5 -> PI / 2; else -> PI }
                            val a = a0 + f * PI / 2
                            val cx = if (i == 1 || i == 3) x + w - r else x + r
                            val cy = if (i == 1 || i == 7) y + r else y + h - r
                            out[0] = (cx + kotlin.math.cos(a) * r).toFloat(); out[1] = (cy + kotlin.math.sin(a) * r).toFloat()
                        }
                    }
                    return
                }
                s -= len
            }
        }
    }

    /**
     * One ring stroked with a sweep gradient round the card's centre, its two lit lobes baked into the colour stops with
     * the light at 0 degrees; turning the light only turns the shader's matrix.
     */
    internal class Sweep(private val path: android.graphics.Path, cx: Float, cy: Float, width: Float, rgb: Int, light: (Float) -> Float) {
        private val centreX = cx
        private val centreY = cy
        private val matrix = android.graphics.Matrix()
        private val shader: android.graphics.SweepGradient
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = width }

        init {
            val n = STOPS
            val colors = IntArray(n + 1) { i ->
                val f = kotlin.math.cos(2.0 * PI * i / n).toFloat()
                ((light(f).coerceIn(0f, 1f) * 255f).toInt() shl 24) or rgb
            }
            shader = android.graphics.SweepGradient(cx, cy, colors, FloatArray(n + 1) { it / n.toFloat() })
            paint.shader = shader
        }

        fun draw(c: android.graphics.Canvas, lightDegrees: Float, alpha: Float) {
            if (alpha <= .004f) return
            matrix.setRotate(lightDegrees, centreX, centreY)
            shader.setLocalMatrix(matrix)
            paint.alpha = (alpha.coerceIn(0f, 1f) * 255f).toInt()
            c.drawPath(path, paint)
        }

        companion object {
            private const val STOPS = 48
        }
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
    }
    private val matrices = Array(spots.size) { android.graphics.Matrix() }
    private val point = FloatArray(2)

    /** [fade] follows the focus fade; [elapsedMs] is the time since focus landed (the full length once settled). */
    fun DrawScope.draw(elapsedMs: Float, side: Int, fade: Float = 1f) {
        if (fade <= 0f) return
        rest.forEach { (o, brush, stroke) -> drawOutline(o, brush, alpha = fade, style = stroke) }
        val travel = glintTravelMs(ring).toFloat()
        val fadeMs = glintFadeMs(ring).toFloat()
        // Without the moving glints (low-memory boxes) the light is placed where it would settle and stays.
        val t = if (rich) ease(elapsedMs / travel) else 1f
        val out = if (!rich || elapsedMs < travel) 1f else if (fadeMs > 0f) max(0f, 1f - (elapsedMs - travel) / fadeMs) else 1f
        val dir = if (side == 0) 1 else side
        val start = track.start(dir)
        val l = track.length
        drawIntoCanvas { canvas ->
            val c = canvas.nativeCanvas
            when (ring) {
                GlintRing.FROST -> if (out > 0f) {
                    val s = start + dir * l * .26f * t
                    spot(c, 0, s, .95f * out * fade)
                    spot(c, 1, s, .16f * out * fade)
                    spot(c, 2, s + l * .5f, .42f * out * fade)
                }
                GlintRing.STREAK -> if (out > 0f) {
                    val s = start + dir * l * .4f * t
                    spot(c, 0, s - dir * l * .03f, out * fade)
                }
                GlintRing.LIQUID -> {
                    // The light rolls round from the side the move came from and settles at the upper left, brighter as it rolls.
                    val flash = 1f + .5f * (1f - t)
                    val angle = liquidLight(dir, t)
                    sweeps.forEachIndexed { i, sweep -> sweep.draw(c, angle, (if (i == 0) .9f else 1f) * flash * fade) }
                }
                GlintRing.PRISM -> Unit
            }
        }
    }

    private fun spot(c: android.graphics.Canvas, slot: Int, s: Float, alpha: Float) {
        if (alpha <= .004f) return
        track.at(s, point)
        matrices[slot].setTranslate(point[0], point[1])
        spots[slot].setLocalMatrix(matrices[slot])
        paint.shader = spots[slot]
        paint.strokeWidth = spotWidths[slot]
        paint.alpha = (alpha.coerceIn(0f, 1f) * 255f).toInt()
        c.drawPath(path, paint)
    }

    companion object {
        internal fun ease(t: Float): Float = 1f - (1f - t.coerceIn(0f, 1f)).let { it * it }

        /** Where the light comes from, as a screen angle in degrees: the upper left at rest. */
        internal const val LIGHT_AT_REST = -150f

        /** The Liquid rim's light at [t] of its roll: from the side the move came from, round to the upper left. */
        internal fun liquidLight(dir: Int, t: Float): Float {
            val from = if (dir > 0) 180f else 0f
            var turn = LIGHT_AT_REST - from
            if (dir < 0 && turn < 0f) turn += 360f
            if (dir > 0 && turn > 0f) turn -= 360f
            return from + turn * t.coerceIn(0f, 1f)
        }

        /** The Liquid rim's swell on landing: about 2 % that settles back, riding on the focus lift. */
        internal fun swell(elapsedMs: Float): Float {
            val t = (elapsedMs / 420f).coerceIn(0f, 1f)
            return .02f * sin(PI.toFloat() * t) * (1f - t * .3f)
        }

        private fun grown(outline: Outline, by: Float): Outline = when (outline) {
            is Outline.Rounded -> Outline.Rounded(ObsidianGlass.inset(outline.roundRect, -by))
            else -> Outline.Rectangle(outline.bounds.inflate(by))
        }

        private fun shader(radius: Float, rgb: Int): RadialGradient {
            fun a(v: Float) = ((v * 255f).toInt() shl 24) or rgb
            return RadialGradient(0f, 0f, max(radius, 1f), intArrayOf(a(1f), a(.7f), a(0f)), floatArrayOf(0f, .45f, 1f), Shader.TileMode.CLAMP)
        }


        fun build(ring: GlintRing, shape: Shape, size: Size, layoutDirection: LayoutDirection, density: Density,
                  accent: Color, rich: Boolean, offsetDp: Float? = null): GlintDrawing {
            val dp = density.density
            val base = shape.createOutline(size, layoutDirection, density)
            val o = (offsetDp ?: if (ring == GlintRing.LIQUID) 1.5f else 2f) * dp
            val outline = grown(base, o)
            val b = outline.bounds
            val radius = (outline as? Outline.Rounded)?.roundRect?.topLeftCornerRadius?.x ?: 0f
            val track = Track(b.left, b.top, b.right, b.bottom, radius)
            val dark = Triple(outline, androidx.compose.ui.graphics.SolidColor(Color.Black.copy(alpha = .42f)) as Brush, Stroke(3.2f * dp))
            val rest = when (ring) {
                GlintRing.FROST -> listOf(dark, Triple(outline, androidx.compose.ui.graphics.SolidColor(Color.White.copy(alpha = .62f)) as Brush, Stroke(1.2f * dp)))
                GlintRing.STREAK -> listOf(dark, Triple(outline, androidx.compose.ui.graphics.SolidColor(accent.copy(alpha = .95f)) as Brush, Stroke(2f * dp)))
                GlintRing.LIQUID, GlintRing.PRISM -> listOf(dark)
            }
            val l = track.length
            val spots = when (ring) {
                GlintRing.FROST -> arrayOf(shader(l * .08f, 0xFFFFFF), shader(l * .08f, 0xFFFFFF), shader(l * .055f, 0xFFFFFF))
                GlintRing.STREAK -> arrayOf(shader(l * .045f, 0xFFFFFF))
                else -> arrayOf(shader(l * .07f, 0xFFFFFF))
            }
            val widths = when (ring) {
                GlintRing.FROST -> floatArrayOf(2.2f * dp, 6f * dp, 1.8f * dp)
                GlintRing.STREAK -> floatArrayOf(2.6f * dp)
                else -> floatArrayOf(2.6f * dp)
            }
            val path = Path().apply { addOutline(outline) }.asAndroidPath()
            val sweeps = if (ring == GlintRing.LIQUID) {
                val cx = b.center.x
                val cy = b.center.y
                fun ringPath(by: Float) = Path().apply { addOutline(grown(base, o + by)) }.asAndroidPath()
                fun lobes(f: Float) = max(f, 0f).let { it * it * it } + .65f * max(-f, 0f).let { it * it * it }
                fun hair(f: Float) = .5f * kotlin.math.abs(f).let { it * it * it }.let { it * it }
                listOf(
                    Sweep(path, cx, cy, 2f * dp, 0xFFFFFF) { f -> .22f + .78f * lobes(f) },
                    Sweep(ringPath(1.3f * dp), cx, cy, 1f * dp, 0xFF5A6E, ::hair),
                    Sweep(ringPath(-1.3f * dp), cx, cy, 1f * dp, 0x4FD8FF, ::hair),
                    Sweep(ringPath(-1f * dp), cx, cy, 5f * dp, 0xFFFFFF) { f -> .10f * max(f, 0f).let { it * it }.let { it * it } }
                )
            } else emptyList()
            return GlintDrawing(ring, rest, sweeps, path, track, spots, widths, rich)
        }
    }
}
