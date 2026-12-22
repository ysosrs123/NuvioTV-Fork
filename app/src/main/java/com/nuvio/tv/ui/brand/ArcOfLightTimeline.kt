package com.nuvio.tv.ui.brand

/**
 * When each part of the Arc of light entrance moves, in seconds on a 60-per-second frame grid: the glow rises, the
 * light runs under the name from [ArcStart] and rises to the tip of the A at [ArcLand] without slowing, each letter
 * lights as the light passes it, and the glint marks the landing.
 */
internal object ArcOfLightTimeline {
    const val Settled = 4.8f
    const val ArcStart = 54 / 60f
    const val ArcLand = 204 / 60f
    const val LetterCount = 8
    const val DimLetter = 0.11f
    const val SettledArc = 0.42f

    /** The frame at which the light reaches each letter of NUVIO Arc; r and c follow the landing. */
    private val LetterFrames = intArrayOf(121, 143, 161, 173, 185, 196, 203, 210)

    fun arcProgress(t: Float): Float = carry(span(t, 54f, 204f))

    fun arcAlpha(t: Float): Float = 1f - (1f - SettledArc) * soft(span(t, 214f, 274f))

    fun headAlpha(t: Float): Float = soft(span(t, 48f, 64f)) * (1f - soft(span(t, 204f, 214f)))

    fun letterAlpha(index: Int, t: Float): Float {
        val lit = LetterFrames[index].toFloat()
        val dim = DimLetter * soft(span(t, 24f, 60f))
        return dim + (1f - dim) * out(span(t, lit - 4f, lit + 26f))
    }

    /** How far below its place a letter still sits, in stage units. */
    fun letterDrop(index: Int, t: Float): Float {
        val lit = LetterFrames[index].toFloat()
        return 8f * (1f - out(span(t, lit - 4f, lit + 34f)))
    }

    fun lowGlow(t: Float): Float = 0.62f * soft(span(t, 0f, 170f)) - 0.12f * soft(span(t, 170f, 288f))

    fun sideGlow(t: Float): Float = 0.34f * soft(span(t, 10f, 150f)) - 0.08f * soft(span(t, 150f, 288f))

    fun glintScale(t: Float): Float = out(span(t, 200f, 216f)) * (1f - soft(span(t, 216f, 262f)))

    private fun span(t: Float, fromFrame: Float, toFrame: Float): Float = ((t * 60f - fromFrame) / (toFrame - fromFrame)).coerceIn(0f, 1f)
    private fun soft(x: Float) = bezier(0.4f, 0f, 0.2f, 1f, x)
    private fun carry(x: Float) = bezier(0.45f, 0f, 0.9f, 0.85f, x)
    private fun out(x: Float) = bezier(0.16f, 1f, 0.3f, 1f, x)

    /** The value of the CSS-style easing curve through (x1, y1) and (x2, y2) at [x]. */
    internal fun bezier(x1: Float, y1: Float, x2: Float, y2: Float, x: Float): Float {
        if (x <= 0f) return 0f
        if (x >= 1f) return 1f
        var low = 0f
        var high = 1f
        repeat(24) {
            val t = (low + high) / 2f
            val at = 3f * (1f - t) * (1f - t) * t * x1 + 3f * (1f - t) * t * t * x2 + t * t * t
            if (at < x) low = t else high = t
        }
        val t = (low + high) / 2f
        return 3f * (1f - t) * (1f - t) * t * y1 + 3f * (1f - t) * t * t * y2 + t * t * t
    }
}

/** The entrance's colours for a theme, all from its highlight, main and deep accent (0xRRGGBB). */
internal data class ArcOfLightColours(
    val lowGlow: Int,
    val sideGlow: Int,
    val arcTail: Int,
    val arcMiddle: Int,
    val arcHead: Int,
    val glintCore: Int,
    val glintHalo: Int
) {
    companion object {
        private const val White = 0xFFFFFF
        private const val Black = 0x000000

        fun from(highlight: Int, main: Int, deep: Int): ArcOfLightColours {
            // A pale accent glows in its darkest tone, so the stage never turns to fog.
            val pale = saturation(main) < 0.3f
            return ArcOfLightColours(
                lowGlow = if (pale) mix(deep, Black, 0.15f) else main,
                sideGlow = if (pale) mix(deep, Black, 0.4f) else deep,
                arcTail = if (pale) deep else main,
                arcMiddle = highlight,
                arcHead = mix(highlight, White, 0.75f),
                glintCore = mix(highlight, White, 0.85f),
                glintHalo = highlight
            )
        }

        internal fun saturation(rgb: Int): Float {
            val r = (rgb shr 16) and 0xFF
            val g = (rgb shr 8) and 0xFF
            val b = rgb and 0xFF
            val high = maxOf(r, g, b)
            return if (high == 0) 0f else (high - minOf(r, g, b)) / high.toFloat()
        }

        internal fun mix(from: Int, to: Int, amount: Float): Int {
            fun channel(shift: Int): Int {
                val a = (from shr shift) and 0xFF
                return (a + (((to shr shift) and 0xFF) - a) * amount + 0.5f).toInt().coerceIn(0, 255)
            }
            return (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
        }
    }
}
