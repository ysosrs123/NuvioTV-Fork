package com.nuvio.tv.ui.brand

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.PathParser
import com.nuvio.tv.R
import java.nio.ByteBuffer
import java.util.Random
import java.util.concurrent.CancellationException
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The Convergence / Ignition entrance, drawn with plain Canvas calls on a 1920 x 1080 stage: four currents spiral
 * onto one point of the dark mark, the charge strikes, and the mark is lit.
 * Geometry, recoloured plates and the greyscale light sprites are prepared once; [draw] allocates nothing.
 */
class ArcIgnitionScene private constructor(
    private val logoPlate: Bitmap,
    private val litPlate: Bitmap,
    private val lettering: Bitmap,
    private val letterGlow: Bitmap,
    private val ring: Bitmap,
    private val bolts: Array<ArcIgnitionTimeline.Bolt>,
    private val palette: ArcPalette,
    /** Glass art carries its own transparency, so it is laid over the backdrop rather than screened. */
    private val glassPlate: Boolean,
    /** Device pixels per stage unit the art was prepared for; at that scale plates and lettering are drawn 1:1. */
    private val pixelScale: Float,
    /** Prepared for the light tier: fewer strands exist and the soft sprites are smaller. */
    private val light: Boolean,
    /** The black stone mark: the lightning in its slit stays grey whatever the accent. */
    private val stone: Boolean = false
) : IntroScene {
    /** 2 = full detail, 1 = fewer strands and sparks, 0 = also plainer bolts. */
    override var detail = 2

    /** Parts left out for a measuring run, a mask of [SkipStrands] and [SkipSprites]; 0 draws everything. */
    override var skip = 0

    /** Less flashing: the strike swells in softly, without the jolt, the white burst or the flicker. */
    override var calm = false

    /** The settled mark, without the breathing. */
    override val settledClock: Float get() = 5.4f

    private val stageToLogo = Matrix().apply { setScale(LogoSize / 1254f, LogoSize / 1254f); postTranslate(LogoX, LogoY) }
    private val cut = path(CutPath).apply { transform(stageToLogo) }
    private val shape = path(ShapePath).apply { transform(stageToLogo) }
    private val outside = Path().apply {
        fillType = Path.FillType.EVEN_ODD
        addRect(-200f, -200f, StageW + 200f, StageH + 200f, Path.Direction.CW)
        addPath(shape)
        addPath(cut)
    }

    // [stream][strand] -> x, y, depth per sample; strands the light tier never draws are left out.
    private val samples: Array<Array<FloatArray?>> = Array(Streams.size) { si ->
        val s = Streams[si]
        val strands = if (s.main) Strands else WispStrands
        Array(strands) { k ->
            val wanted = if (s.main) abs(k - strands / 2) <= (if (light) 1 else 3) else k == strands / 2
            if (!wanted) null else FloatArray(SampleCount * 3).also { out ->
                for (i in 0 until SampleCount) {
                    streamPoint(i / (SampleCount - 1f), s, k - strands / 2, if (s.main) 1f else 1.12f, out, i * 3)
                }
            }
        }
    }
    private val strandWidth = Array(Streams.size) { si -> FloatArray(Strands) { k -> 0.35f + 0.9f * hash(Streams[si].seed * 1.7 + k) } }
    private val strandLevel = Array(Streams.size) { si -> FloatArray(Strands) { k -> 0.35f + 0.65f * hash(Streams[si].seed * 2.3 + k * 3) } }
    // phase along the ribbon, strand, twinkle
    private val sparkles = Array(MainStreams) { si -> FloatArray(SparkleCount * 2) { hash(Streams[si].seed * (if (it % 2 == 0) 3.1 else 1.0) + it / 2 * (if (it % 2 == 0) 1.0 else 2.9)) } }

    private val embers = Random(77).let { r ->
        FloatArray(EmberCount * 5) { i ->
            when (i % 5) {
                0 -> r.nextFloat() * 2f * PI.toFloat()
                1 -> (120f + 780f * r.nextFloat()) * (0.3f + 0.7f * r.nextFloat())
                2 -> 0.35f + 0.5f * r.nextFloat()
                3 -> 0.05f * r.nextFloat()
                else -> r.nextInt(3).toFloat()
            }
        }
    }
    // Small arcs for the charge, from (0,0) to (1,0); picked and turned at draw time.
    private val arcs = Random(31).let { r -> Array(ArcPool) { jagged(r, 4, 0.3f) } }

    private val tones = IntArray(48)
    private val toneKeys = IntArray(48)
    private var toneCount = 0
    private var greySlit = false
    private fun tone(rgb: Int): Int {
        val key = if (greySlit) rgb or 0x1000000 else rgb
        for (i in 0 until toneCount) if (toneKeys[i] == key) return tones[i]
        val mapped = (if (greySlit) ArcPalette.Obsidian else palette).map(0xFF000000.toInt() or rgb)
        if (toneCount < tones.size) { toneKeys[toneCount] = key; tones[toneCount] = mapped; toneCount++ }
        return mapped
    }

    private val gradients = arrayOfNulls<LinearGradient>(48)
    private val gradientKeys = IntArray(48)
    private var gradientCount = 0
    private val tints = HashMap<Long, PorterDuffColorFilter>()

    private val scratch = FloatArray(512 * 3)
    private val strokePath = Path()
    private val gradientMatrix = Matrix()
    private val src = Rect()
    private val dst = RectF()

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
    // Greyscale sprites take their colour from this paint.
    private val spritePaint = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
    private val shapePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val platePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val screenPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN) }
    private val addPlatePaint = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
    private val layerPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN) }
    private val plainPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val glowSprite = buildGlowSprite()
    private val softGlow = softSprite(if (light) 128 else 256, if (light) 128 else 256) { x, y -> softGlowAt(x, y) }
    private val dot = softSprite(if (light) 96 else 192, if (light) 96 else 192) { x, y -> dotAt(x, y) }
    private val streak = softSprite(if (light) 512 else 1024, if (light) 64 else 128) { x, y -> streakAt(x, y) }
    // The backdrop never changes: its two wide glows are painted once, dithered, at the buffer's own size, so the fine
    // dither is never enlarged into grain (it also shows through the screened plates).
    private val backdrop = Bitmap.createBitmap(
        max(1, (StageW * pixelScale).roundToInt()), max(1, (StageH * pixelScale).roundToInt()), Bitmap.Config.ARGB_8888
    ).also {
        val c = Canvas(it)
        c.scale(it.width / StageW, it.height / StageH)
        c.drawColor(Backdrop)
        c.drawRect(0f, 0f, StageW, StageH, backdropGlow(960f, 470f, 700f, 0.18f, 0x192F65))
        c.drawRect(0f, 0f, StageW, StageH, backdropGlow(760f, 670f, 360f, 0.045f, 0x782CDF))
        it.prepareToDraw()
    }
    private val stageRect = RectF(0f, 0f, StageW, StageH)
    private val igniteBounds = RectF(LogoX - LightMargin, LogoY - LightMargin, LogoX + LogoSize + LightMargin, LogoY + LogoSize + LightMargin)
    // Before the strike the light layer only holds the near side of the currents and the charge.
    private val nearBounds = RectF(SourceX - ChargeReachX, SourceY - ChargeReachY, SourceX + ChargeReachX, SourceY + ChargeReachY).also { r ->
        for (stream in samples) for (pts in stream) {
            if (pts == null) continue
            for (i in pts.indices step 3) {
                if (pts[i + 2] > 0f) r.union(pts[i] - NearMargin, pts[i + 1] - NearMargin, pts[i] + NearMargin, pts[i + 1] + NearMargin)
            }
        }
        r.intersect(-1f, -1f, StageW + 1f, StageH + 1f)
    }
    private var originX = 0f
    private var originY = 0f
    private var drawScale = 1f

    /**
     * Draws the frame at [clock] seconds onto a canvas of [width] x [height] pixels. Past
     * the settle point the mark stays in its settled live-arc state. [alpha] fades the whole frame, [content] only the
     * mark, lettering and light, leaving the stage.
     */
    override fun draw(canvas: Canvas, width: Int, height: Int, clock: Float, alpha: Float, content: Float, handoff: Boolean) {
        val scale = min(width / StageW, height / StageH)
        val post = clock - Ignite
        val shaking = !calm && post >= 0f && post < ShakeSeconds && content > 0.003f
        val backdropFits = backdrop.width == width && backdrop.height == height
        // A fitting backdrop is opaque and covers every pixel, so an opaque frame needs no clear underneath it.
        if (!backdropFits || alpha < 0.997f || content <= 0.003f) canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        if (alpha <= 0.003f) return
        if (content <= 0.003f) {
            // Only the stage is left: fade it without an offscreen layer.
            drawStage(canvas, width, height, scale, (alpha * 255).toInt())
            return
        }
        val fading = alpha < 0.997f
        val outer = canvas.save()
        if (!backdropFits || shaking) canvas.drawColor(Backdrop)
        originX = (width - StageW * scale) / 2f
        originY = (height - StageH * scale) / 2f
        drawScale = scale
        plainPaint.alpha = 255
        if (shaking) {
            // The strike jolts the picture by a few pixels for a quarter second.
            val k = (1f - post / ShakeSeconds).let { it * it } * 7f * scale
            canvas.translate(k * sin(post * 95f), k * cos(post * 123f))
        }
        if (backdropFits) canvas.drawBitmap(backdrop, 0f, 0f, plainPaint)
        canvas.translate(originX, originY)
        canvas.scale(scale, scale)
        if (!backdropFits) canvas.drawBitmap(backdrop, null, stageRect, plainPaint)

        val charge = ArcIgnitionTimeline.charge(clock)
        val hush = if (post < 0f) smooth((clock - 3.56f) / 0.11f) else 0f
        val flash = flashLevel(post, calm)
        val burst = if (calm) CalmBurst else 1f
        val lit = smooth(post / 0.06f)
        var land = 0f
        for (i in 0 until MainStreams) land += exp(-((clock - Streams[i].end) / 0.07f).pow(2))
        val breath = 0.5f + 0.5f * sin(clock * 2.1f)
        val present = ArcStartHandoff.plateFade(clock)

        canvas.save()
        canvas.clipPath(outside)
        currents(canvas, clock, near = false)
        canvas.restore()

        if (post >= 0f && post < 0.7f) {
            val e = 1f - (1f - post / 0.7f).pow(3)
            val size = 120f + 3800f * e
            img(canvas, ring, SourceX, SourceY, size, size, 0.55f * burst * (1f - post / 0.7f).pow(1.6f) * content, tone(0x8FC4FF), 0f, 0.5f)
        }
        val halo = lit * (0.30f + 0.05f * breath + 0.5f * flash) * content
        img(canvas, softGlow, LogoX + LogoSize / 2f, LogoY + LogoSize / 2f, 1500f, 1500f, halo, tone(0x3D74F0))
        img(canvas, softGlow, LogoX + LogoSize * 0.62f, LogoY + LogoSize * 0.72f, 900f, 900f, halo * 0.6f, tone(0xA040E8))

        // The mark stays dark until the strike, then overshoots and settles.
        shapePaint.color = Backdrop
        shapePaint.alpha = (present * content * 255).toInt()
        canvas.drawPath(shape, shapePaint)
        val waiting = 0.26f + 0.10f * charge + 0.10f * land
        val level = mix(waiting, 1f, lit)
        val plateAlpha = (clamp(present * level * content) * 255).toInt()
        if (glassPlate) {
            platePaint.alpha = plateAlpha
            drawPlate(canvas, logoPlate, platePaint)
        } else {
            screenPaint.alpha = plateAlpha
            drawPlate(canvas, logoPlate, screenPaint)
        }
        if (post >= 0f) {
            val over = 0.6f * burst * exp(-post / 0.22f) * content
            if (over > 0.004f) {
                addPlatePaint.alpha = (over * 255).toInt()
                drawPlate(canvas, logoPlate, addPlatePaint)
            }
            val reveal = clamp(post / 0.31f)
            val glow = 0.88f + 0.08f * sin(clock * 2.1f)
            canvas.save()
            canvas.clipPath(cut)
            canvas.clipRect(0f, 0f, StageW, LogoY + (177f + reveal * 530f) / 1254f * LogoSize)
            platePaint.alpha = (glow * smooth(post / 0.055f) * content * 255).toInt()
            drawPlate(canvas, litPlate, platePaint)
            canvas.restore()
        } else {
            val spill = (0.25f * charge + 0.35f * land) * (1f - hush) * content
            if (spill > 0.004f) {
                canvas.save()
                canvas.clipPath(shape)
                img(canvas, softGlow, SourceX, SourceY, 700f, 700f, spill, tone(0x6FB6FF))
                canvas.restore()
            }
        }

        layerPaint.alpha = (content * 255).toInt()
        canvas.saveLayer(if (post < 0f) nearBounds else if (post > 1.3f) igniteBounds else stageRect, layerPaint)
        currents(canvas, clock, near = true)
        if (post < 0f) charge(canvas, clock, charge, hush, land) else {
            ignition(canvas, clock)
            strike(canvas, clock, post, flash, breath)
        }
        canvas.restore()

        val lh = LetterWidth * lettering.height / lettering.width
        img(canvas, letterGlow, LetterLeft + LetterWidth / 2f, LetterTop + lh / 2f, LetterWidth + 2f * LetterGlowPad, lh + 2f * LetterGlowPad,
            (0.16f + 0.55f * flash) * lit * content, tone(0x78B8FF))
        plainPaint.alpha = (smooth((clock - 0.8f) / 1.3f) * mix(0.42f, 1f, lit) * content * 255).toInt()
        placeArt(lettering, LetterLeft, LetterTop, LetterWidth, lh)
        canvas.drawBitmap(lettering, null, dst, plainPaint)
        canvas.restoreToCount(outer)
        if (fading) fadeDrawn(canvas, (alpha * 255).toInt())
    }

    /**
     * Scales everything drawn this frame by [frameAlpha], the same result as drawing it in a layer of that alpha over
     * the cleared buffer, without a full-screen offscreen layer.
     */
    private fun fadeDrawn(canvas: Canvas, frameAlpha: Int) {
        canvas.drawColor(frameAlpha shl 24, PorterDuff.Mode.DST_IN)
    }

    private fun drawStage(canvas: Canvas, width: Int, height: Int, scale: Float, stageAlpha: Int) {
        if (backdrop.width == width && backdrop.height == height) {
            // The backdrop is opaque and covers the whole buffer, so one translucent draw is the whole stage.
            plainPaint.alpha = stageAlpha
            canvas.drawBitmap(backdrop, 0f, 0f, plainPaint)
            return
        }
        val saved = canvas.save()
        canvas.drawColor(Backdrop)
        canvas.translate((width - StageW * scale) / 2f, (height - StageH * scale) / 2f)
        canvas.scale(scale, scale)
        plainPaint.alpha = 255
        canvas.drawBitmap(backdrop, null, stageRect, plainPaint)
        canvas.restoreToCount(saved)
        fadeDrawn(canvas, stageAlpha)
    }

    private fun drawPlate(canvas: Canvas, plate: Bitmap, paint: Paint) {
        placeArt(plate, LogoX, LogoY, LogoSize, LogoSize)
        canvas.drawBitmap(plate, null, dst, paint)
    }

    /**
     * Sets [dst] for art meant for the stage box at [x], [y] of [w] x [h]. Art prepared for this scale lands on whole
     * device pixels at its own size, so it is not resampled again; anything else fills the box.
     */
    private fun placeArt(art: Bitmap, x: Float, y: Float, w: Float, h: Float) {
        if (abs(art.width - w * drawScale) <= 1.5f && abs(art.height - h * drawScale) <= 1.5f) {
            val left = ((originX + x * drawScale).roundToInt() - originX) / drawScale
            val top = ((originY + y * drawScale).roundToInt() - originY) / drawScale
            dst.set(left, top, left + art.width / drawScale, top + art.height / drawScale)
        } else {
            dst.set(x, y, x + w, y + h)
        }
    }

    /** The currents on one side of the mark: the far side is drawn behind it, the near side in front. */
    private fun currents(canvas: Canvas, clock: Float, near: Boolean) {
        if (clock > 3.74f) return
        val bodySteps = if (detail >= 2) 46 else if (detail == 1) 30 else 20
        val white = tone(0xE6F6FF)
        val hot = tone(0xECFCFF)
        for (si in Streams.indices) {
            val s = Streams[si]
            if (!s.main && detail == 0 && si >= MainStreams + 3) continue
            val strands = samples[si]
            val mid = strands.size / 2
            val centre = strands[mid] ?: continue
            val dur = s.end - s.start
            var u = smooth((clock - s.start) / dur)
            if (!s.main) u *= 0.93f
            val tail = smooth((clock - s.start - 1.25f) / (dur - 0.55f))
            val envelope = smooth((clock - s.start) / 0.5f) * (1f - smooth((clock - s.end + 0.02f) / (if (s.main) 0.22f else 0.5f)))
            if (envelope < 0.002f || u <= tail) continue
            val from = floor(tail * (SampleCount - 1)).toInt()
            val to = min(SampleCount, ceil(u * (SampleCount - 1)).toInt() + 1)
            if (to - from < 3) continue
            val span = to - 1 - from
            val color = tone(s.hue)
            if (s.main && skip and SkipSprites == 0) {
                // The body: soft sprites stretched along the path, wider and fainter toward the tail.
                for (j in 0 until bodySteps) {
                    val q = (j + 0.5f) / bodySteps
                    val i = from + (span * q).toInt()
                    val z = centre[i * 3 + 2]
                    if ((z > 0f) != near) continue
                    val n = min(SampleCount - 1, i + 2)
                    val depth = 0.55f + 0.6f * (z + 1f) / 2f
                    val angle = Math.toDegrees(atan2((centre[n * 3 + 1] - centre[i * 3 + 1]).toDouble(), (centre[n * 3] - centre[i * 3]).toDouble())).toFloat()
                    img(canvas, dot, centre[i * 3], centre[i * 3 + 1], (70f + 150f * (1f - q)) * depth, (10f + 34f * (1f - q).pow(1.3f)) * depth,
                        envelope * (0.05f + 0.26f * q.pow(1.6f)) * depth, color, angle)
                }
            }
            val reach = if (skip and SkipStrands != 0) -1 else if (!s.main) 0 else if (light || detail == 0) 1 else if (detail == 1) 2 else 3
            for (k in mid - reach..mid + reach) {
                val pts = strands[k] ?: continue
                val core = k == mid
                var runFrom = -1
                for (i in from..to) {
                    val ok = i < to && (pts[i * 3 + 2] > 0f) == near
                    if (ok) {
                        if (runFrom < 0) runFrom = i
                    } else if (runFrom >= 0) {
                        val z = pts[((runFrom + i) / 2) * 3 + 2]
                        val d = (0.5f + 0.65f * (z + 1f) / 2f) * (0.7f + 0.3f * s.depth)
                        if (s.main) {
                            val w = (if (core) 1.5f else 0.45f + 0.5f * strandWidth[si][k]) * (0.8f + 0.5f * (z + 1f) / 2f)
                            lightStroke(canvas, pts, runFrom, i, w, envelope * d * (if (core) 1f else 0.30f + 0.35f * strandLevel[si][k]), s.hue, hot = core, bloom = false, every = if (core) 1 else 2)
                        } else {
                            lightStroke(canvas, pts, runFrom, i, 0.55f, envelope * d * 0.84f * s.depth, s.hue, hot = false, bloom = false)
                        }
                        runFrom = -1
                    }
                }
            }
            if (!s.main) continue
            if (detail >= 2 && !light && skip and SkipSprites == 0) {
                val list = sparkles[si]
                for (j in 0 until SparkleCount) {
                    val tw = list[j * 2 + 1]
                    val q = fract(list[j * 2] + clock * 0.3f)
                    val pts = strands[mid - 3 + (tw * 7f).toInt() % 7] ?: continue
                    val i = from + (span * q).toInt()
                    if ((pts[i * 3 + 2] > 0f) != near) continue
                    val a = envelope * sin(PI.toFloat() * fract(clock * 2.3f + tw * 9f)).pow(6) * (0.3f + 0.7f * q)
                    img(canvas, softGlow, pts[i * 3], pts[i * 3 + 1], 16f, 16f, a, white)
                }
            }
            // The head rides the middle strand.
            val at = u * (SampleCount - 1)
            val i0 = min(SampleCount - 2, floor(at).toInt())
            val f = at - i0
            val hz = mix(centre[i0 * 3 + 2], centre[i0 * 3 + 5], f)
            if ((hz > 0f) == near) {
                val hx = mix(centre[i0 * 3], centre[i0 * 3 + 3], f)
                val hy = mix(centre[i0 * 3 + 1], centre[i0 * 3 + 4], f)
                val d = 0.6f + 0.6f * (hz + 1f) / 2f
                img(canvas, softGlow, hx, hy, 170f * d, 170f * d, envelope * 0.7f, color)
                img(canvas, softGlow, hx, hy, 30f * d, 30f * d, envelope, hot)
                img(canvas, streak, hx, hy, 240f * d, 22f * d, envelope * 0.5f, color)
            }
        }
    }

    /** The charge gathering on the mark: it grows with every current that lands and draws in just before the strike. */
    private fun charge(canvas: Canvas, clock: Float, charge: Float, hush: Float, land: Float) {
        val power = (charge * 0.8f + 0.5f * land) * (1f - hush)
        val r = (60f + 190f * charge) * (1f - 0.8f * hush)
        img(canvas, softGlow, SourceX, SourceY, r * 2.4f, r * 2.4f, power * 0.8f, tone(0x589EFF))
        img(canvas, softGlow, SourceX, SourceY, r, r, power + hush, tone(0xCFF3FF))
        img(canvas, streak, SourceX, SourceY, 200f + 500f * charge, 30f + 30f * charge, power * 0.7f + hush, tone(0xA9DBFF))
        if (power >= 0.05f) {
            val tick = floor(clock * 30f).toInt()
            for (j in 0 until (2f + power * 7f).toInt()) {
                val angle = hash(tick * 1.7 + j * 5.3) * 2f * PI.toFloat()
                val length = (18f + 70f * power) * (0.4f + hash(tick + j * 3.1))
                val arc = arcs[(tick * 7 + j * 13).mod(ArcPool)]
                val co = cos(angle); val si = sin(angle)
                val n = arc.size / 2
                for (i in 0 until n) {
                    scratch[i * 3] = SourceX + (arc[i * 2] * co - arc[i * 2 + 1] * si) * length
                    scratch[i * 3 + 1] = SourceY + (arc[i * 2] * si + arc[i * 2 + 1] * co) * length * 0.75f
                }
                lightStroke(canvas, scratch, 0, n, 0.8f, 0.5f + 0.5f * power, 0x9ADAFF, hot = true, bloom = false)
            }
        }
        val pulse = tone(0xBFE6FF)
        for (i in 0 until MainStreams) {
            val d = clock - Streams[i].end
            if (d < 0f || d >= 0.35f) continue
            val size = 40f + 520f * d / 0.35f
            img(canvas, ring, SourceX, SourceY, size, size, 0.38f * (1f - d / 0.35f), pulse, 0f, 0.5f)
        }
    }

    /** The strike around the mark: bolts, the flash, the flare it leaves on the mark, and the sparks. */
    private fun strike(canvas: Canvas, clock: Float, post: Float, flash: Float, breath: Float) {
        val air = tone(0x6FA8FF)
        for (bolt in bolts) {
            val tau = post - bolt.delay
            val level = ArcIgnitionTimeline.boltLevel(tau)
            if (level <= 0f) continue
            val grow = clamp(tau / 0.05f)
            val flicker = if (calm) CalmBolt else 0.82f + 0.18f * sin(tau * 400f + bolt.delay * 90f)
            val first = tau < 0.15f
            for (branch in bolt.branches) {
                if (branch.level >= 2 && detail == 0) continue
                val b = if (branch.level > 0 && !first) level * 0.35f * exp(-(tau - 0.15f) / 0.04f) else level
                if (b < 0.02f) continue
                val part = (grow - branch.startAt) / max(1e-3f, 1f - branch.startAt)
                if (part <= 0.02f) continue
                val count = max(2, (branch.count * min(1f, part)).toInt())
                taper(canvas, branch.points, count, 3.4f * branch.width, 0.9f * branch.width,
                    b * flicker * (if (branch.level == 0) 1f else 0.75f - 0.2f * branch.level))
            }
            if (detail >= 1) {
                val main = bolt.branches[0]
                for (step in 1..3) {
                    if (grow <= step * 0.25f) continue
                    val i = (main.count * step * 0.25f).toInt()
                    img(canvas, softGlow, main.points[i * 2], main.points[i * 2 + 1], 520f, 520f, 0.16f * level, air)
                }
            }
        }
        // The glow the strike leaves at the top of the slit belongs to the lightning: grey with the stone mark.
        greySlit = stone
        try {
            val flare = tone(0xBFE0FF)
            img(canvas, softGlow, SourceX, SourceY, 3600f, 3600f, 0.95f * flash, tone(0x9CCBFF))
            img(canvas, softGlow, SourceX, SourceY, 900f, 900f, flash, tone(0xFFFFFF))
            img(canvas, streak, SourceX, SourceY, 3400f, 150f, (if (calm) CalmBurst else 1f) * exp(-post / 0.3f), flare)
            img(canvas, streak, SourceX, SourceY, 520f, 34f, 0.35f + 0.1f * breath, flare)
            img(canvas, softGlow, SourceX, SourceY, 120f, 120f, 0.55f + 0.1f * breath, tone(0xCFF3FF))
        } finally { greySlit = false }
        if (post < 0.95f) {
            val count = if (detail >= 2) EmberCount else if (detail == 1) 100 else 50
            for (j in 0 until count) {
                val life = embers[j * 5 + 2]
                val a = post - embers[j * 5 + 3]
                if (a <= 0f || a >= life) continue
                val co = cos(embers[j * 5]); val si = sin(embers[j * 5])
                val speed = embers[j * 5 + 1]
                val slow = exp(-a * 3.2f)
                val travelled = (1f - slow) / 3.2f
                val x = SourceX + co * speed * travelled
                val y = SourceY + si * speed * travelled * 0.8f + 90f * a * a
                val vx = co * speed * slow
                val vy = si * speed * slow * 0.8f + 180f * a
                val v = hypot(vx, vy).takeIf { it > 0f } ?: 1f
                val trail = min(46f, 2f + v * 0.03f)
                scratch[0] = x - vx / v * trail; scratch[1] = y - vy / v * trail
                scratch[3] = x; scratch[4] = y
                val blue = embers[j * 5 + 4] != 0f
                lightStroke(canvas, scratch, 0, 2, if (blue) 1.1f else 1.6f, (1f - a / life).pow(1.5f), if (blue) 0xBFE6FF else 0xD9B8FF, hot = true, bloom = false)
            }
        }
    }

    /** One bolt channel, thick at the root and thin at the tip, with a tight glow around a white core. */
    private fun taper(canvas: Canvas, pts: FloatArray, count: Int, rootWidth: Float, tipWidth: Float, power: Float) {
        val step = max(2, count / 7)
        val glow = tone(0x86C2FF)
        val inner = tone(0xBFE2FF)
        val white = tone(0xFFFFFF)
        strokePaint.shader = null
        var i = 0
        while (i < count - 1) {
            val end = min(count - 1, i + step)
            strokePath.rewind()
            strokePath.moveTo(pts[i * 2], pts[i * 2 + 1])
            for (k in i + 1..end) strokePath.lineTo(pts[k * 2], pts[k * 2 + 1])
            val w = mix(rootWidth, tipWidth, i.toFloat() / count)
            if (detail >= 1) {
                boltStroke(canvas, glow, 0.035f * power, w * 22f)
                boltStroke(canvas, glow, 0.09f * power, w * 9f)
            }
            boltStroke(canvas, glow, 0.30f * power, w * 3.6f)
            boltStroke(canvas, inner, 0.75f * power, w * 1.7f)
            boltStroke(canvas, white, power, w * 0.8f)
            i += step
        }
    }

    private fun boltStroke(canvas: Canvas, color: Int, alpha: Float, width: Float) {
        strokePaint.color = color
        strokePaint.alpha = (clamp(alpha) * 255).toInt()
        strokePaint.strokeWidth = max(0.6f, width)
        canvas.drawPath(strokePath, strokePaint)
    }

    private fun ignition(canvas: Canvas, clock: Float) {
        if (clock < Ignite) return
        greySlit = stone
        try { ignite(canvas, clock) } finally { greySlit = false }
    }

    private fun ignite(canvas: Canvas, clock: Float) {
        val elapsed = clock - Ignite
        val lead = clamp(elapsed / 0.31f)
        val breath = 0.85f + 0.065f * sin(clock * 2.2f) + 0.035f * sin(clock * 7.1f)
        val settle = mix(0.8f, 0.20f, smooth((elapsed - 0.3f) / 0.7f))
        canvas.save()
        canvas.clipPath(cut)
        var n = boltPoints(Trunk, 0, Trunk.size / 2, lead, clock, 9)
        lightStroke(canvas, scratch, 0, n, 1.7f, breath * settle, 0x5AABFF, hot = true, bloom = true)
        for (j in Branches.indices) {
            val b = Branches[j]
            val p = clamp((elapsed - b.at * 0.26f - 0.07f) / 0.23f)
            n = boltPoints(b.points, 0, b.points.size / 2, p, clock, 20 + j)
            lightStroke(canvas, scratch, 0, n, b.width * LogoSize / 1254f, settle * (0.7f + 0.12f * sin(clock * 2f + j)), 0x7ABAFF, hot = j % 2 == 0, bloom = false)
        }
        if (elapsed > 0.4f) {
            val travelling = fract((clock - Ignite) * 0.37f)
            val from = floor(travelling * (Trunk.size / 2 - 2)).toInt()
            n = boltPoints(Trunk, from, min(from + 4, Trunk.size / 2), 1f, clock, 9)
            lightStroke(canvas, scratch, 0, n, 1.9f, 0.30f, 0xADEBFF, hot = true, bloom = detail >= 1)
        }
        for (j in 0 until 13) {
            val k = 2 + floor(j * 1.5f).toInt()
            val life = fract(clock * 0.23f + j * 0.179f)
            val a = sin(life * PI.toFloat()).pow(6) * 0.6f
            val x = LogoX + (Trunk[k * 2] + noise(j.toFloat(), 18) * 15f) / 1254f * LogoSize
            val y = LogoY + (Trunk[k * 2 + 1] - life * 14f) / 1254f * LogoSize
            pinpoint(canvas, x, y, a, 0.55f, 0xC8EDFF)
        }
        canvas.restore()
        glow(canvas, SourceX, SourceY, 17f, 0.48f * settle, 0x7BCAFF, fillPaint)
        pinpoint(canvas, SourceX, SourceY, 0.9f, 1.6f, 0xECFCFF)
    }

    /** Fills [scratch] with the jittered bolt between source points [from] and [to]; returns the point count. */
    private fun boltPoints(src: FloatArray, from: Int, to: Int, progress: Float, clock: Float, seed: Int): Int {
        val segments = to - from - 1
        val count = segments * 5
        val limit = clamp(progress) * count
        var n = 0
        for (i in 0..floor(limit).toInt()) {
            val v = i / 5f
            val k = min(segments - 1, floor(v).toInt())
            val f = v - k
            val edge = i == 0 || i == count
            val ax = src[(from + k) * 2]; val ay = src[(from + k) * 2 + 1]
            val bx = src[(from + k + 1) * 2]; val by = src[(from + k + 1) * 2 + 1]
            val x = mix(ax, bx, f) + if (edge) 0f else fbm(i * 0.71f + clock * 0.9f, seed) * 1.3f
            val y = mix(ay, by, f) + if (edge) 0f else noise(i * 0.87f - clock * 0.6f, seed + 5) * 0.9f
            scratch[n * 3] = LogoX + x / 1254f * LogoSize
            scratch[n * 3 + 1] = LogoY + y / 1254f * LogoSize
            n++
        }
        return n
    }

    private fun lightStroke(
        canvas: Canvas, pts: FloatArray, from: Int, to: Int, width: Float, power: Float, rgb: Int,
        hot: Boolean, bloom: Boolean, every: Int = 1
    ) {
        if (to - from < 2 || power < 0.005f) return
        val color = tone(rgb)
        strokePath.rewind()
        strokePath.moveTo(pts[from * 3], pts[from * 3 + 1])
        var at = from + every
        while (at < to - 1) { strokePath.lineTo(pts[at * 3], pts[at * 3 + 1]); at += every }
        strokePath.lineTo(pts[(to - 1) * 3], pts[(to - 1) * 3 + 1])
        val ax = pts[from * 3]; val ay = pts[from * 3 + 1]
        val bx = pts[(to - 1) * 3] + 0.001f; val by = pts[(to - 1) * 3 + 1] + 0.001f
        val shader = gradient(color)
        val len = hypot(bx - ax, by - ay)
        gradientMatrix.setScale(len, len)
        gradientMatrix.postRotate(Math.toDegrees(atan2((by - ay).toDouble(), (bx - ax).toDouble())).toFloat())
        gradientMatrix.postTranslate(ax, ay)
        shader.setLocalMatrix(gradientMatrix)
        strokePaint.shader = shader
        strokePaint.color = Color.WHITE
        if (bloom && detail >= 1) {
            strokePaint.alpha = (clamp(power * 0.68f * if (hot) 0.3f else 0.2f) * 255).toInt()
            strokePaint.strokeWidth = width * 16f
            canvas.drawPath(strokePath, strokePaint)
            if (detail >= 2) {
                strokePaint.alpha = (clamp(power * 0.68f * 0.055f) * 255).toInt()
                strokePaint.strokeWidth = width * 34f
                canvas.drawPath(strokePath, strokePaint)
            }
        }
        strokePaint.alpha = (clamp(power * 0.68f) * 255).toInt()
        strokePaint.strokeWidth = width * 5.2f
        canvas.drawPath(strokePath, strokePaint)
        strokePaint.shader = null
        strokePaint.color = if (hot) tone(0xE9FBFF) else color
        strokePaint.alpha = (clamp(power) * 255).toInt()
        strokePaint.strokeWidth = width
        canvas.drawPath(strokePath, strokePaint)
    }

    private fun gradient(color: Int): LinearGradient {
        for (i in 0 until gradientCount) if (gradientKeys[i] == color) return gradients[i]!!
        val made = LinearGradient(0f, 0f, 1f, 0f, intArrayOf(
            color and 0xFFFFFF, withAlpha(color, 0x65), withAlpha(color, 0xE0), withAlpha(color, 0xFF), withAlpha(color, 0xA0)
        ), floatArrayOf(0f, 0.13f, 0.5f, 0.88f, 1f), Shader.TileMode.CLAMP)
        val slot = if (gradientCount < gradients.size) gradientCount++ else gradients.size - 1
        gradientKeys[slot] = color
        gradients[slot] = made
        return made
    }

    private fun backdropGlow(x: Float, y: Float, r: Float, alpha: Float, rgb: Int) = Paint().apply {
        val color = tone(rgb)
        shader = RadialGradient(x, y, r, intArrayOf(
            withAlpha(color, (0xD0 * alpha).toInt()), withAlpha(color, (0x50 * alpha).toInt()),
            withAlpha(color, (0x18 * alpha).toInt()), color and 0xFFFFFF
        ), floatArrayOf(0f, 0.16f, 0.48f, 1f), Shader.TileMode.CLAMP)
        isDither = true
    }

    /** A greyscale sprite centred on [x], [y], added in [color]; [turn] in degrees, [squash] flattens it into the orbit plane. */
    private fun img(canvas: Canvas, sprite: Bitmap, x: Float, y: Float, w: Float, h: Float, alpha: Float, color: Int, turn: Float = 0f, squash: Float = 1f) {
        if (alpha < 0.004f) return
        spritePaint.color = withAlpha(color, (clamp(alpha) * 255).toInt())
        if (turn == 0f && squash == 1f) {
            dst.set(x - w / 2f, y - h / 2f, x + w / 2f, y + h / 2f)
            canvas.drawBitmap(sprite, null, dst, spritePaint)
            return
        }
        canvas.save()
        canvas.translate(x, y)
        if (squash != 1f) canvas.scale(1f, squash)
        if (turn != 0f) canvas.rotate(turn)
        dst.set(-w / 2f, -h / 2f, w / 2f, h / 2f)
        canvas.drawBitmap(sprite, null, dst, spritePaint)
        canvas.restore()
    }

    /** Light-layer glows also get a wide faint halo, standing in for a blurred light pass. */
    private fun glow(canvas: Canvas, x: Float, y: Float, r: Float, alpha: Float, rgb: Int, paint: Paint) {
        if (alpha < 0.001f) return
        if (paint === fillPaint && detail >= 1) sprite(canvas, x, y, r * 2f, alpha * 0.3f, rgb, paint)
        sprite(canvas, x, y, r, alpha, rgb, paint)
    }

    private fun sprite(canvas: Canvas, x: Float, y: Float, r: Float, alpha: Float, rgb: Int, paint: Paint) {
        val color = tone(rgb)
        val previous = paint.colorFilter
        paint.colorFilter = tints.getOrPut(color.toLong() and 0xFFFFFFFFL) { PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN) }
        paint.alpha = (clamp(alpha) * 255).toInt()
        paint.isFilterBitmap = true
        src.set(0, 0, glowSprite.width, glowSprite.height)
        dst.set(x - r, y - r, x + r, y + r)
        canvas.drawBitmap(glowSprite, src, dst, paint)
        paint.colorFilter = previous
    }

    private fun pinpoint(canvas: Canvas, x: Float, y: Float, strength: Float, size: Float, rgb: Int) {
        if (strength < 0.002f) return
        fillPaint.color = tone(rgb)
        fillPaint.alpha = (clamp(strength) * 255).toInt()
        canvas.save()
        canvas.rotate(Math.toDegrees(0.1).toFloat(), x, y)
        dst.set(x - size * 1.9f, y - size, x + size * 1.9f, y + size)
        canvas.drawOval(dst, fillPaint)
        canvas.restore()
    }

    private class Stream(val phase: Float, val start: Float, val end: Float, val seed: Int, val hue: Int, val depth: Float, val main: Boolean = true)

    private class Branch(val at: Float, val width: Float, val points: FloatArray)

    companion object {
        const val StageW = 1920f
        const val StageH = 1080f
        const val Ignite = ArcIgnitionTimeline.Ignite
        const val SkipStrands = 2
        const val SkipSprites = 4
        private const val ShakeSeconds = 0.25f
        /** Less flashing: the burst parts at a third, the bolts steady and dimmer, the flash a slow low swell. */
        internal const val CalmBurst = 0.35f
        internal const val CalmBolt = 0.7f
        internal const val CalmFlashPeak = 0.3f
        private const val CalmFlashRise = 0.18f
        private const val CalmFlashFade = 0.45f

        /** The strike's flash at [post] seconds after ignition: a sharp burst, or with [calm] a slow, low swell. */
        internal fun flashLevel(post: Float, calm: Boolean): Float = when {
            post < 0f -> 0f
            !calm -> exp(-post / 0.16f)
            post < CalmFlashRise -> CalmFlashPeak * smooth(post / CalmFlashRise)
            else -> CalmFlashPeak * exp(-(post - CalmFlashRise) / CalmFlashFade)
        }
        private const val LogoX = 700f
        private const val LogoY = 180f
        private const val LogoSize = 520f
        private const val SourceX = LogoX + 787f / 1254f * LogoSize
        private const val SourceY = LogoY + 186f / 1254f * LogoSize
        private const val LetterLeft = 616f
        private const val LightMargin = 280f
        private const val LetterTop = 720f
        private const val LetterWidth = 686f
        private const val LetterGlowPad = 60f
        private const val NearMargin = 140f
        private const val ChargeReachX = 370f
        private const val ChargeReachY = 310f
        private const val SampleCount = 481
        private const val Strands = 13
        private const val WispStrands = 3
        private const val MainStreams = 4
        private const val SparkleCount = 70
        private const val EmberCount = 170
        private const val ArcPool = 64
        private val Backdrop = Color.rgb(3, 5, 10)

        private const val CutPath = "M 650 50 C 725 135 742 360 800 465 C 854 590 948 690 1040 690 Q 1085 695 1104 672 C 1044 708 1001 629 969 553 C 910 443 868 320 815 220 Q 745 123 650 50 Z"
        private const val ShapePath = "M 496 73 Q 587 -8 657 59 L 1085 442 Q 1192 538 1148 629 Q 1140 655 1105 674 L 706 1052 Q 604 1151 516 1059 L 120 685 Q 11 586 73 488 Z"

        // The four currents that land on the mark, then fainter wisps that fade before they reach it.
        private val Streams = arrayOf(
            Stream(0.16f, 0.04f, 2.68f, 11, 0x78DFFF, 1f),
            Stream(2.05f, 0.21f, 2.92f, 24, 0xA694FF, 0.62f),
            Stream(3.96f, 0.49f, 3.13f, 38, 0x66CAFF, 0.86f),
            Stream(5.28f, 0.76f, 3.30f, 51, 0xB0BFFF, 0.5f),
            Stream(1.1f, 0.10f, 2.50f, 61, 0x6FA8FF, 0.5f, main = false),
            Stream(3.0f, 0.30f, 2.75f, 67, 0x9C8CFF, 0.45f, main = false),
            Stream(4.6f, 0.55f, 3.00f, 73, 0x7FD0FF, 0.5f, main = false),
            Stream(0.7f, 0.85f, 3.15f, 79, 0x8FA6FF, 0.4f, main = false),
            Stream(2.6f, 1.05f, 3.25f, 83, 0x74C4FF, 0.45f, main = false),
            Stream(5.9f, 0.00f, 2.30f, 89, 0xA89CFF, 0.4f, main = false)
        )

        private val Trunk = floatArrayOf(
            787f, 186f, 778f, 205f, 781f, 224f, 771f, 242f, 787f, 264f, 781f, 286f, 803f, 309f, 800f, 337f,
            830f, 358f, 840f, 382f, 824f, 404f, 839f, 425f, 835f, 449f, 872f, 474f, 876f, 497f, 900f, 514f,
            901f, 541f, 925f, 555f, 930f, 581f, 956f, 596f, 963f, 620f, 991f, 641f, 1000f, 668f
        )

        private val Branches = arrayOf(
            Branch(0.06f, 1.5f, floatArrayOf(779f, 213f, 764f, 219f, 762f, 231f, 744f, 237f, 735f, 257f)),
            Branch(0.19f, 2.3f, floatArrayOf(788f, 291f, 778f, 312f, 763f, 322f, 762f, 345f, 750f, 362f)),
            Branch(0.30f, 1.1f, floatArrayOf(800f, 337f, 819f, 340f, 825f, 354f, 843f, 360f, 845f, 378f)),
            Branch(0.42f, 2.0f, floatArrayOf(831f, 401f, 817f, 427f, 822f, 450f, 808f, 470f, 811f, 489f)),
            Branch(0.51f, 1.15f, floatArrayOf(842f, 454f, 865f, 450f, 879f, 469f, 891f, 471f, 905f, 493f)),
            Branch(0.62f, 1.8f, floatArrayOf(894f, 515f, 876f, 536f, 882f, 558f, 867f, 579f, 874f, 606f)),
            Branch(0.77f, 1.55f, floatArrayOf(932f, 585f, 920f, 608f, 926f, 623f, 919f, 650f)),
            Branch(0.81f, 0.95f, floatArrayOf(947f, 598f, 974f, 596f, 985f, 613f, 1003f, 622f, 1010f, 641f))
        )

        /**
         * Decodes, recolours and sizes the art for [pixelScale] device pixels per stage unit (1 for a 1080p buffer), so
         * the mark and the lettering are drawn pixel for pixel. [light] is the light tier: half-size light sprites and
         * only the strands that tier draws. Blocking; call off the main thread. Stops with a
         * [CancellationException] between images once [keepGoing] turns false.
         */
        fun prepare(
            resources: Resources,
            palette: ArcPalette,
            pixelScale: Float = 1f,
            light: Boolean = false,
            keepGoing: () -> Boolean = { true },
            stone: Boolean = palette == ArcPalette.Obsidian,
            markCache: java.io.File? = null
        ): ArcIgnitionScene {
            val options = BitmapFactory.Options().apply { inScaled = false; inPreferredConfig = Bitmap.Config.ARGB_8888 }
            fun art(id: Int, recolor: Boolean, stageWidth: Float, sharpen: Boolean): Bitmap {
                if (!keepGoing()) throw CancellationException("no longer wanted")
                val decoded = BitmapFactory.decodeResource(resources, id, options)
                val sw = decoded.width
                val sh = decoded.height
                var pixels = IntArray(sw * sh)
                decoded.getPixels(pixels, 0, sw, 0, 0, sw, sh)
                decoded.recycle()
                val tw = (stageWidth * pixelScale).roundToInt()
                var w = sw
                var h = sh
                if (tw in 1 until sw) {
                    w = tw
                    h = max(1, (sh * tw.toFloat() / sw).roundToInt())
                    pixels = ArcPixels.areaResample(pixels, sw, sh, w, h)
                }
                if (recolor && id == R.drawable.arc_intro_logo_plate && stone) {
                    pixels = ObsidianMark.cachedOrMade(markCache, pixels, w, h) {
                        runCatching { BitmapFactory.decodeResource(resources, R.drawable.obsidian_stone, options) }.getOrNull()
                    }
                } else if (recolor && stone && id == R.drawable.arc_intro_lit_plate) {
                    // The lit mark's slit holds the strike: grey with the stone mark, whatever the accent.
                    ArcPalette.Obsidian.mapPixels(pixels)
                } else if (recolor && !palette.isOriginal) palette.mapPixels(pixels)
                if (sharpen) ArcPixels.sharpen(pixels, w, h)
                return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888).also { it.prepareToDraw() }
            }
            // Greyscale art becomes an alpha-only sprite, a quarter of the memory, coloured when it is drawn.
            val greyToAlpha = Paint().apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC)
                colorFilter = ColorMatrixColorFilter(floatArrayOf(
                    0f, 0f, 0f, 0f, 0f,
                    0f, 0f, 0f, 0f, 0f,
                    0f, 0f, 0f, 0f, 0f,
                    1f, 0f, 0f, 0f, 0f
                ))
            }
            fun lightArt(id: Int, sample: Int): Bitmap {
                if (!keepGoing()) throw CancellationException("no longer wanted")
                val decoded = BitmapFactory.decodeResource(resources, id, BitmapFactory.Options().apply {
                    inScaled = false; inPreferredConfig = Bitmap.Config.ARGB_8888; inSampleSize = sample
                })
                try {
                    return Bitmap.createBitmap(decoded.width, decoded.height, Bitmap.Config.ALPHA_8).also {
                        Canvas(it).drawBitmap(decoded, 0f, 0f, greyToAlpha)
                        it.prepareToDraw()
                    }
                } finally {
                    decoded.recycle()
                }
            }
            val glass = palette == ArcPalette.Glass
            val sample = if (light) 2 else 1
            return ArcIgnitionScene(
                logoPlate = if (glass) art(R.drawable.arc_intro_logo_plate_glass, recolor = false, LogoSize, sharpen = false)
                    else art(R.drawable.arc_intro_logo_plate, recolor = true, LogoSize, sharpen = false),
                litPlate = art(R.drawable.arc_intro_lit_plate, recolor = true, LogoSize, sharpen = false),
                lettering = art(R.drawable.arc_intro_lettering, recolor = false, LetterWidth, sharpen = true),
                letterGlow = lightArt(R.drawable.arc_intro_letter_glow, sample),
                ring = lightArt(R.drawable.arc_intro_ring, sample),
                bolts = resources.openRawResource(R.raw.arc_intro_bolts).use { ArcIgnitionTimeline.readBolts(it.readBytes()) },
                palette = palette,
                glassPlate = glass,
                pixelScale = pixelScale,
                light = light,
                stone = stone
            )
        }

        private fun path(data: String): Path = PathParser.createPathFromPathData(data)

        private fun buildGlowSprite(): Bitmap {
            val size = 128
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(size / 2f, size / 2f, size / 2f,
                    intArrayOf(withAlpha(-1, 0xD0), withAlpha(-1, 0x50), withAlpha(-1, 0x18), 0x00FFFFFF),
                    floatArrayOf(0f, 0.16f, 0.48f, 1f), Shader.TileMode.CLAMP)
            }
            Canvas(bitmap).drawRect(0f, 0f, size.toFloat(), size.toFloat(), paint)
            bitmap.prepareToDraw()
            return bitmap
        }

        /** An alpha-only sprite from [level], given x and y from -1 to 1. */
        private inline fun softSprite(w: Int, h: Int, level: (Float, Float) -> Float): Bitmap {
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
            val stride = bitmap.rowBytes
            val bytes = ByteArray(stride * h)
            for (y in 0 until h) {
                val v = y / (h - 1f) * 2f - 1f
                for (x in 0 until w) bytes[y * stride + x] = (clamp(level(x / (w - 1f) * 2f - 1f, v)) * 255f + 0.5f).toInt().toByte()
            }
            return bitmap.also {
                it.copyPixelsFromBuffer(ByteBuffer.wrap(bytes))
                it.prepareToDraw()
            }
        }

        private val GlowEdge = (1f / (1f + (1f / 0.13f).pow(2))).pow(1.3f)

        private fun softGlowAt(x: Float, y: Float): Float {
            val r = hypot(x, y)
            if (r >= 1f) return 0f
            return ((1f / (1f + (r / 0.13f).pow(2))).pow(1.3f) - GlowEdge) / (1f - GlowEdge)
        }

        private fun dotAt(x: Float, y: Float): Float {
            val r = hypot(x, y)
            return exp(-(r / 0.42f).pow(2)) * (1f - smooth((r - 0.8f) / 0.2f))
        }

        private fun streakAt(x: Float, y: Float): Float =
            exp(-abs(y) / 0.06f) / (1f + (x / 0.16f).pow(2)) * (1f - abs(x)) * (1f - abs(y)).pow(2)

        /** A jagged line from (0,0) to (1,0) by midpoint displacement, as x, y pairs. */
        private fun jagged(random: Random, depth: Int, rough: Float): FloatArray {
            val n = (1 shl depth) + 1
            val ys = FloatArray(n)
            var step = n - 1
            var amp = rough
            while (step > 1) {
                val half = step / 2
                var i = half
                while (i < n) {
                    ys[i] = (ys[i - half] + ys[i + half]) / 2f + random.nextGaussian().toFloat() * amp * step / (n - 1)
                    i += step
                }
                amp *= 0.56f
                step = half
            }
            return FloatArray(n * 2) { if (it % 2 == 0) (it / 2) / (n - 1f) else ys[it / 2] }
        }

        private fun withAlpha(color: Int, alpha: Int) = (color and 0xFFFFFF) or (alpha shl 24)

        private fun clamp(v: Float, a: Float = 0f, b: Float = 1f) = max(a, min(b, v))
        private fun mix(a: Float, b: Float, u: Float) = a + (b - a) * u
        internal fun smooth(value: Float): Float = ArcIgnitionTimeline.smooth(value)
        private fun fract(n: Float) = n - floor(n)
        private fun fract(n: Double) = n - floor(n)
        private fun hash(n: Double): Float = fract(sin(n * 127.1 + 311.7) * 43758.5453).toFloat()
        private fun noise(x: Float, seed: Int): Float {
            val a = floor(x.toDouble())
            val u = smooth(fract(x))
            return mix(hash(a + seed * 97), hash(a + 1 + seed * 97), u) * 2f - 1f
        }
        private fun fbm(x: Float, s: Int) = noise(x, s) * 0.62f + noise(x * 2.13f, s + 7) * 0.26f + noise(x * 4.37f, s + 13) * 0.12f

        /** The fixed path of one current; strand 0 is the middle filament. Writes x, y and depth (above 0 = near side). */
        private fun streamPoint(uIn: Float, s: Stream, strand: Int, wide: Float, out: FloatArray, at: Int) {
            val u = clamp(uIn)
            val v = 1f - u
            val bell = sin(PI.toFloat() * u)
            val radius = 660f * v.pow(1.24f) * wide
            val angle = s.phase + u * 5.25f + 0.1f * v + fbm(u * 3f + 0.08f, s.seed + 50) * 0.095f * bell
            val cx = mix(958f, SourceX, u.pow(1.55f))
            val cy = mix(494f, SourceY, u.pow(1.8f))
            val slope = 0.47f + 0.05f * sin(s.phase)
            val co = cos(angle); val si = sin(angle)
            val braid = (strand * 3f + fbm(u * 7f + 0.32f, s.seed + strand * 3) * 13f + fbm(u * 19f, s.seed + strand * 5 + 1) * 4f) * v.pow(0.45f)
            val off = (braid + fbm(u * 14f - 0.2f, s.seed) * 9f * bell) * v.pow(0.22f)
            out[at] = cx + co * radius - si * off
            out[at + 1] = cy + si * radius * slope + co * off
            out[at + 2] = sin(angle) * v
        }
    }
}
