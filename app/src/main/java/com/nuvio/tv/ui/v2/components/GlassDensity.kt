package com.nuvio.tv.ui.v2.components

import kotlin.math.pow

/**
 * Glass that is only as thick as the text needs: when the still under a surface is made, read it at five points and
 * pick the clearest body that still gives white text 4.5 : 1 against the brightest of them.
 */
object GlassDensity {
    const val ENABLED = true
    const val FLOOR = .36f
    const val CEILING = .88f
    const val CONTRAST = 4.5f
    const val EASE_MS = 300
    /** A new reading this close to the last one is left alone, so a card scrolling over a still does not keep easing. */
    const val STEP = .02f
    /** What the glass bodies are, roughly, for the reading: the dark glass body and the lens's shade. */
    const val BODY = 0xFF16181B.toInt()
    const val LENS_SHADE = 0xFF0D0E11.toInt()
    internal val Underlay = androidx.compose.ui.graphics.SolidColor(androidx.compose.ui.graphics.Color(BODY))

    /** `adb shell setprop debug.arc.glassdensity 0` keeps the fixed bodies, for comparing on a box. */
    val on: Boolean by lazy {
        ENABLED && runCatching {
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                .invoke(null, "debug.arc.glassdensity") as? String
        }.getOrNull() != "0"
    }

    private fun linear(c: Int): Float {
        val s = c / 255f
        return if (s <= .04045f) s / 12.92f else ((s + .055f) / 1.055f).pow(2.4f)
    }

    fun luminance(argb: Int): Float =
        .2126f * linear((argb shr 16) and 0xFF) + .7152f * linear((argb shr 8) and 0xFF) + .0722f * linear(argb and 0xFF)

    fun whiteContrast(argb: Int): Float = 1.05f / (luminance(argb) + .05f)

    /** [body] laid over [under] at [alpha], as the screen blends them. */
    fun mix(body: Int, under: Int, alpha: Float): Int {
        fun ch(shift: Int) = (((body shr shift) and 0xFF) * alpha + ((under shr shift) and 0xFF) * (1f - alpha)).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** The clearest body between [FLOOR] and [CEILING] that keeps white text readable over every sample. */
    fun bodyFor(samples: IntArray, body: Int = BODY): Float {
        if (samples.isEmpty()) return FLOOR
        val brightest = samples.maxBy { luminance(it) }
        var alpha = FLOOR
        while (alpha < CEILING && whiteContrast(mix(body, brightest, alpha)) < CONTRAST) alpha += .01f
        return alpha.coerceAtMost(CEILING)
    }

    /**
     * How to draw a body made at strength [drawn] so it reads as [wanted]: the body's own alpha scale, and the strength
     * of a body-coloured layer laid under it first.
     */
    fun drawPlan(drawn: Float, wanted: Float): FloatArray = when {
        wanted.isNaN() || drawn <= 0f || drawn >= 1f -> floatArrayOf(1f, 0f)
        wanted < drawn -> floatArrayOf(wanted / drawn, 0f)
        else -> floatArrayOf(1f, (1f - (1f - wanted) / (1f - drawn)).coerceIn(0f, 1f))
    }

    /** Samples a still at [pts] (screen pixels), the still covering [width] x [height] screen pixels from [left], [top]. */
    fun sample(bitmap: android.graphics.Bitmap, pts: FloatArray, left: Float, top: Float, width: Int, height: Int): IntArray =
        IntArray(pts.size / 2) { i ->
            val x = ((pts[i * 2] - left) * bitmap.width / width).toInt().coerceIn(0, bitmap.width - 1)
            val y = ((pts[i * 2 + 1] - top) * bitmap.height / height).toInt().coerceIn(0, bitmap.height - 1)
            bitmap.getPixel(x, y)
        }

    /** The middle and the four quarter points of a [w] x [h] surface at [x], [y], as fractions to read the still at. */
    fun points(x: Float, y: Float, w: Float, h: Float): FloatArray = floatArrayOf(
        x + w * .5f, y + h * .5f,
        x + w * .25f, y + h * .25f,
        x + w * .75f, y + h * .25f,
        x + w * .25f, y + h * .75f,
        x + w * .75f, y + h * .75f
    )

    /**
     * A body of [drawn] strength made to read as [wanted] by changing only the picture under it: each channel scaled by
     * 1 + k and shifted by -k times the body, k = (drawn - wanted) / (1 - drawn). As a 4x5 colour matrix.
     */
    fun underMatrix(drawn: Float, wanted: Float, body: Int = BODY): FloatArray {
        val k = if (drawn >= 1f) 0f else (drawn - wanted) / (1f - drawn)
        val s = 1f + k
        return floatArrayOf(
            s, 0f, 0f, 0f, -k * ((body shr 16) and 0xFF),
            0f, s, 0f, 0f, -k * ((body shr 8) and 0xFF),
            0f, 0f, s, 0f, -k * (body and 0xFF),
            0f, 0f, 0f, 1f, 0f
        )
    }
}
