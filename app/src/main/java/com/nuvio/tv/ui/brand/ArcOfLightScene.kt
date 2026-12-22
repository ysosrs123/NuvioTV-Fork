package com.nuvio.tv.ui.brand

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.PorterDuff
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.PathParser
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The Arc of light entrance: a glow rises from below, a point of light runs under the name and lifts to the tip of
 * the A, and each letter lights as it passes. Only paths, two gradients and two small glow pictures; [draw] allocates nothing
 * and never uses an offscreen layer.
 */
class ArcOfLightScene private constructor(
    colours: ArcOfLightColours,
    private val lowGlow: Bitmap?,
    private val sideGlow: Bitmap?
) : IntroScene {
    /** 2 = with the soft halo along the arc, below that the fine line alone. */
    override var detail = 2
    override var skip = 0
    override var calm = false
    override val settledClock: Float get() = ArcOfLightTimeline.Settled

    private val backdrop = if (lowGlow != null) GlowBackdrop else PlainBackdrop
    private val stageRect = RectF(0f, 0f, StageW, StageH)
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val letterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = -1 }
    private val letters: Array<Path> = run {
        val place = Matrix().apply {
            val scale = NameWidth / ArcLetteringOutlines.Width
            setScale(scale, scale)
            postTranslate((StageW - NameWidth) / 2f, NameCentreY - ArcLetteringOutlines.Height * scale / 2f)
        }
        Array(ArcLetteringOutlines.Letters.size) { i ->
            PathParser.createPathFromPathData(ArcLetteringOutlines.Letters[i]).apply {
                fillType = Path.FillType.EVEN_ODD
                transform(place)
            }
        }
    }

    private val arcMeasure: PathMeasure
    private val arcLength: Float
    private val arcPart = Path()
    private val headAt = FloatArray(2)
    private val arcShader = LinearGradient(
        ArcStartX, ArcStartY, ArcEndX, ArcStartY,
        intArrayOf(opaque(colours.arcTail), opaque(colours.arcMiddle), opaque(colours.arcHead)), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
    )
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        shader = arcShader
    }
    private val headPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = spot(HeadRadius, 0.25f, 0.55f, colours) }
    private val glintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = spot(GlintRadius, 0.3f, 0.7f, colours) }

    init {
        val arc = Path().apply {
            moveTo(ArcStartX, ArcStartY)
            cubicTo(760f, 676f, 1010f, 668f, ArcEndX, ArcEndY)
        }
        arcMeasure = PathMeasure(arc, false)
        arcLength = arcMeasure.length
    }

    override fun draw(canvas: Canvas, width: Int, height: Int, clock: Float, alpha: Float, content: Float, handoff: Boolean) {
        canvas.drawColor(0, PorterDuff.Mode.CLEAR)
        val stage = alpha.coerceIn(0f, 1f)
        if (stage <= 0f) return
        canvas.drawColor(((stage * 255f).toInt() shl 24) or backdrop)
        val scale = min(width / StageW, height / StageH)
        val saved = canvas.save()
        canvas.translate((width - StageW * scale) / 2f, (height - StageH * scale) / 2f)
        canvas.scale(scale, scale)
        val t = clock.coerceAtLeast(0f)

        lowGlow?.let { glow(canvas, it, ArcOfLightTimeline.lowGlow(t) * stage) }
        sideGlow?.let { glow(canvas, it, ArcOfLightTimeline.sideGlow(t) * stage) }

        val light = stage * content.coerceIn(0f, 1f)
        if (light > 0f) {
            val progress = ArcOfLightTimeline.arcProgress(t)
            if (progress > 0f) {
                arcPart.rewind()
                arcMeasure.getSegment(0f, arcLength * progress, arcPart, true)
                val arcAlpha = ArcOfLightTimeline.arcAlpha(t) * light
                if (detail >= 2) {
                    arcPaint.strokeWidth = SoftWidth
                    arcPaint.alpha = (arcAlpha * SoftAlpha * 255f).toInt()
                    canvas.drawPath(arcPart, arcPaint)
                }
                arcPaint.strokeWidth = LineWidth
                arcPaint.alpha = (arcAlpha * 255f).toInt()
                canvas.drawPath(arcPart, arcPaint)
            }
            for (i in letters.indices) {
                val a = ArcOfLightTimeline.letterAlpha(i, t) * light
                if (a <= 0f) continue
                letterPaint.alpha = (a * 255f).toInt()
                val drop = ArcOfLightTimeline.letterDrop(i, t)
                if (drop != 0f) { canvas.translate(0f, drop); canvas.drawPath(letters[i], letterPaint); canvas.translate(0f, -drop) }
                else canvas.drawPath(letters[i], letterPaint)
            }
            val head = ArcOfLightTimeline.headAlpha(t) * light
            if (head > 0f) {
                arcMeasure.getPosTan(arcLength * progress, headAt, null)
                headPaint.alpha = (head * 255f).toInt()
                val inner = canvas.save()
                canvas.translate(headAt[0], headAt[1])
                canvas.drawCircle(0f, 0f, HeadRadius, headPaint)
                canvas.restoreToCount(inner)
            }
            val glint = ArcOfLightTimeline.glintScale(t)
            if (glint > 0f) {
                glintPaint.alpha = (light * 255f).toInt()
                val inner = canvas.save()
                canvas.translate(ArcEndX, ArcEndY)
                canvas.scale(glint, glint)
                ray(canvas, GlintReach, GlintThin)
                ray(canvas, GlintCore, GlintCore)
                canvas.restoreToCount(inner)
            }
        }
        canvas.restoreToCount(saved)
    }

    private fun glow(canvas: Canvas, picture: Bitmap, strength: Float) {
        if (strength <= 0f) return
        bitmapPaint.alpha = (strength.coerceAtMost(1f) * 255f).toInt()
        canvas.drawBitmap(picture, null, stageRect, bitmapPaint)
    }

    private fun ray(canvas: Canvas, scaleX: Float, scaleY: Float) {
        val saved = canvas.save()
        canvas.scale(scaleX, scaleY)
        canvas.drawCircle(0f, 0f, GlintRadius, glintPaint)
        canvas.restoreToCount(saved)
    }

    companion object {
        private const val StageW = 1920f
        private const val StageH = 1080f
        private const val NameWidth = 900f
        private const val NameCentreY = 560f
        private const val ArcStartX = 372f
        private const val ArcStartY = 640f
        /** The tip of the A. */
        private const val ArcEndX = 1195f
        private const val ArcEndY = 505f
        private const val LineWidth = 5f
        private const val SoftWidth = 22f
        private const val SoftAlpha = 0.16f
        private const val HeadRadius = 45f
        private const val GlintRadius = 75f
        private const val GlintReach = 1.7f
        private const val GlintThin = 5f / 150f
        private const val GlintCore = 44f / 150f
        private const val GlowBackdrop = 0x03050A
        private const val PlainBackdrop = 0x000000

        /**
         * [accents] are the theme's highlight, main and deep colour. With [glow] off the stage is plain black.
         * [light] boxes get glow pictures a quarter the size.
         */
        fun prepare(accents: IntArray, glow: Boolean, light: Boolean): ArcOfLightScene {
            val highlight = accents.getOrElse(0) { 0xFFFFFF }
            val main = accents.getOrElse(1) { highlight }
            val deep = accents.getOrElse(2) { main }
            val colours = ArcOfLightColours.from(highlight, main, deep)
            val shrink = if (light) 4 else 2
            return ArcOfLightScene(
                colours,
                if (glow) glowPicture(colours.lowGlow, 760f, 1330f, 1250f, shrink) else null,
                if (glow) glowPicture(colours.sideGlow, 420f, 1240f, 900f, shrink) else null
            )
        }

        /** A soft pool of [colour] round a point below the stage, with a little noise so it shows no bands. */
        private fun glowPicture(colour: Int, centreX: Float, centreY: Float, radius: Float, shrink: Int): Bitmap {
            val w = (StageW / shrink).toInt()
            val h = (StageH / shrink).toInt()
            val pixels = IntArray(w * h)
            val rgb = colour and 0xFFFFFF
            var seed = 0x2F6E2B1
            for (y in 0 until h) {
                val dy = (y + 0.5f) * shrink - centreY
                for (x in 0 until w) {
                    val dx = (x + 0.5f) * shrink - centreX
                    val d = sqrt(dx * dx + dy * dy) / radius
                    val a = when {
                        d >= 1f -> 0f
                        d < 0.45f -> 1f - (1f - 0.38f) * (d / 0.45f)
                        else -> 0.38f * (1f - (d - 0.45f) / 0.55f)
                    }
                    seed = seed * 1103515245 + 12345
                    val noise = ((seed ushr 16) and 0xFF) / 255f - 0.5f
                    val level = (a * 255f + noise).toInt().coerceIn(0, 255)
                    pixels[y * w + x] = (level shl 24) or rgb
                }
            }
            return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        }

        private fun opaque(rgb: Int) = rgb or (0xFF shl 24)

        /** A round light: [colours]' glint core in the middle, its halo colour fading out to the edge. */
        private fun spot(radius: Float, kneeAt: Float, kneeAlpha: Float, colours: ArcOfLightColours): Shader = RadialGradient(
            0f, 0f, radius,
            intArrayOf(
                opaque(colours.glintCore),
                ((kneeAlpha * 255f).toInt() shl 24) or ArcOfLightColours.mix(colours.glintCore, colours.glintHalo, kneeAt),
                colours.glintHalo
            ),
            floatArrayOf(0f, kneeAt, 1f), Shader.TileMode.CLAMP
        )
    }
}
