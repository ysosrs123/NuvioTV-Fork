package com.nuvio.tv.ui.v2.components

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow

/**
 * The ready-made edges a pane carries, each baked into one 9-slice tile per corner radius (ObsidianGlass.edgeTile):
 * nothing is worked out per frame. Light falls from the upper left; how lit a pixel is depends only on the direction
 * its edge faces and how deep into the edge it sits, which is what lets one pixel of each straight run be stretched.
 */
internal enum class EdgeKind(val widthDp: Float) {
    /** Obsidian's old cut edge: blue hair, white core, amber hair. Kept for shapes the tile cannot take. */
    CUT(2f),
    /** Obsidian: a polished chamfer, a sharp highlight near the outer edge on the lit side, a faint cool rim opposite. */
    BEVEL(10f),
    /** The glass looks: a fine light line, bright on the lit and the far side, with a soft glow inside the lit side. */
    LIGHT_LINE(8f),
    /** Liquid Glass cards: a soft shaded bevel lit from the upper left, a thin inner light ring and a faint warm line along the top. */
    LIQUID_BEVEL(10f),
    /** Liquid Glass panels: the light along the edge of the pop-ups' lens. */
    CLEAR_LINE(12f)
}

internal object GlassLightLine {
    /** Off falls back to the plain 1 dp rim on the glass looks. */
    const val ENABLED = true

    private const val LX = -0.8660254f
    private const val LY = -0.5f

    /** One edge pixel: [alpha] over the pane and its colour, not premultiplied. */
    data class Pixel(val alpha: Float, val r: Float, val g: Float, val b: Float)

    private val NONE = Pixel(0f, 0f, 0f, 0f)

    private fun bell(x: Float, centre: Float, width: Float): Float = exp(-((x - centre) / width).pow(2))

    private fun light(r: Float, g: Float, b: Float): Pixel {
        val a = max(r, max(g, b)).coerceIn(0f, 1f)
        if (a <= 0.002f) return NONE
        val k = max(r, max(g, b))
        return Pixel(a, (r / k).coerceIn(0f, 1f), (g / k).coerceIn(0f, 1f), (b / k).coerceIn(0f, 1f))
    }

    /** [depth] in pixels in from the outline, [nx], [ny] the outward direction of the edge, [dp] pixels per dp. */
    fun bevel(depth: Float, nx: Float, ny: Float, dp: Float): Pixel {
        val f = nx * LX + ny * LY
        val lf = max(f, 0f)
        val lb = max(-f, 0f)
        val t = (depth / (EdgeKind.BEVEL.widthDp * dp)).coerceIn(0f, 1f)
        val face = lf.pow(1.2f) * 1.05f * bell(t, .14f, .10f) +
            (1f - t) * (1f - t) * .16f * (.4f + .6f * f) +
            lf * lf * .20f * bell(t, .55f, .25f)
        val rim = .16f * lb * lb * bell(depth, .6f * dp, .55f * dp)
        val hair = .06f * bell(depth, .4f * dp, .4f * dp)
        val faceLight = max(face, 0f)
        // The inner end of the chamfer falls back into the stone.
        val s = ((t - .55f) / .45f).coerceIn(0f, 1f)
        val dim = 1f - .25f * s * s * (3f - 2f * s)
        return light(
            (.92f * faceLight + .75f * rim + hair) * dim,
            (.95f * faceLight + .85f * rim + hair) * dim,
            (faceLight + rim + hair) * dim
        )
    }

    fun liquidBevel(depth: Float, nx: Float, ny: Float, dp: Float): Pixel {
        val f = nx * LX + ny * LY
        val lf = max(f, 0f)
        val lb = max(-f, 0f)
        val t = (depth / (EdgeKind.LIQUID_BEVEL.widthDp * dp)).coerceIn(0f, 1f)
        val fall = (1f - t) * (1f - t)
        val white = fall * (.05f + .13f * lf) + bell(depth, 1.2f * dp, .5f * dp) * (.06f + .22f * lf + .08f * lb)
        val warm = bell(depth, .6f * dp, .5f * dp) * max(-ny, 0f).pow(4) * .12f
        val shade = fall * .10f * lb
        val a = (white + warm + shade).coerceIn(0f, 1f)
        if (a <= 0.002f) return NONE
        return Pixel(a, ((white + warm) / a).coerceIn(0f, 1f), ((white + warm * .85f) / a).coerceIn(0f, 1f), ((white + warm * .62f) / a).coerceIn(0f, 1f))
    }

    /** The same light as in LiquidLens.SHADER. */
    fun clearLine(depth: Float, nx: Float, ny: Float, dp: Float): Pixel {
        val f = nx * LX + ny * LY
        val lit = max(f, 0f).pow(3)
        val far = max(-f, 0f).pow(3) * .7f
        val v = bell(depth, .9f * dp, .75f * dp) * (.16f + .72f * (lit + far)) + .12f * lit * exp(-depth / (5f * dp))
        return light(v, v, v)
    }

    fun lightLine(depth: Float, nx: Float, ny: Float, dp: Float): Pixel {
        val f = nx * LX + ny * LY
        val lit = max(f, 0f).pow(3)
        val far = max(-f, 0f).pow(3) * .6f
        val hair = bell(depth, .7f * dp, .6f * dp)
        val v = hair * (.10f + .62f * (lit + far)) + .06f * lit * exp(-depth / (4f * dp))
        return light(v, v, v)
    }
}
