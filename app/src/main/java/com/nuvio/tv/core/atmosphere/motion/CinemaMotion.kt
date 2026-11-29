package com.nuvio.tv.core.atmosphere.motion

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/**
 * A projector in a dark room: the beam from the top left breathes a little, dust hangs and wanders and lights up
 * only inside the beam, and grain jumps to a new place 24 times a second with the odd hairline scratch.
 */
class CinemaMotion(tier: AtmosTier, sprites: AtmosSprites, seed: Int, mood: String? = null) : AtmosMotion {
    override val env = AtmosEnv()
    private val rand = AtmosRandom(seed)
    private val moods = AtmosMood(MOOD_NAMES, MOODS, mood ?: DEFAULT_MOOD)
    private val p = moods.p
    override val moodNames: List<String> get() = moods.names
    override val moodName: String get() = moods.name

    private val moteCount = if (tier == AtmosTier.ENHANCED) 60 else 25
    private val sprMote = sprites.run("mote", 4)
    private val sprBeam = sprites["beam"]
    private val sprScratch = sprites["scratch"]
    private val vignette = sprites["vignette"]
    private val vignetteTop = AtmosSprite(vignette.x, vignette.y, vignette.w, vignette.h / 2, 0f, 0f)
    private val vignetteFull = AtmosSprite(vignette.x, vignette.y, vignette.w, vignette.h, 0f, 0f)

    /** Each grain tile cut to every height in whole pixels, so the last row stops at the first row of cards. */
    private val grainCut = Array(2) { k ->
        val g = sprites["grain$k"]
        Array(g.h) { AtmosSprite(g.x, g.y, g.w, it + 1, 0f, 0f) }
    }

    private var time = 0f

    private val x = FloatArray(moteCount)
    private val y = FloatArray(moteCount)
    private val p1 = FloatArray(moteCount)
    private val p2 = FloatArray(moteCount)
    private val size = FloatArray(moteCount)
    private val kind = IntArray(moteCount)
    private val rot = FloatArray(moteCount)

    private var scratchAt = SCRATCH_MIN
    private var scratchX = 600f
    private var scratchLeft = 0
    private var gx = 0f
    private var gy = 0f
    private var gk = 0
    private var lastFilmFrame = -1

    init {
        for (i in 0 until moteCount) {
            val r = 80f + rand.next() * 820f
            val a = BEAM_ANGLE + (rand.next() - 0.5f) * 2f * BEAM_SPREAD * (if (i % 3 != 0) 0.95f else 2.4f)
            x[i] = LENS_X + cos(a) * r
            y[i] = LENS_Y + sin(a) * r
            p1[i] = rand.next() * TWO_PI
            p2[i] = rand.next() * TWO_PI
            size[i] = 2.2f + 3.0f * rand.next() * rand.next()
            kind[i] = if (rand.next() < 0.15f) 3 else (rand.next() * 3).toInt()
            rot[i] = rand.next() * TWO_PI
        }
    }

    override fun setMood(name: String, seconds: Float) = moods.set(name, seconds)

    private fun bottom(): Float = if (env.home) AtmosMath.HERO_FADE_END else STAGE_H

    /** 0..1: how far inside the beam a point is, 1 on the axis, 0 at the cone's edge and beyond. */
    private fun inBeam(px: Float, py: Float): Float {
        val a = atan2(py - LENS_Y, px - LENS_X) - BEAM_ANGLE
        val k = AtmosMath.clamp01(1f - abs(a) / BEAM_SPREAD)
        return k * k * (3f - 2f * k)
    }

    override fun step(dt: Float) {
        time += dt
        moods.step(dt)
        val bot = bottom()
        for (j in 0 until moteCount) {
            p1[j] += dt * 0.55f
            p2[j] += dt * 0.23f
            x[j] += MOTE_DRIFT * (sin(p1[j]) + 0.6f * sin(p2[j] * 2.1f)) * dt
            y[j] += (MOTE_DRIFT * 0.7f * cos(p1[j] * 0.8f + 1f) - MOTE_RISE) * dt
            rot[j] += 0.3f * dt
            if (y[j] < -8f) y[j] = bot - 4f
            if (x[j] < -8f) x[j] = STAGE_W + 6f else if (x[j] > STAGE_W + 8f) x[j] = -6f
        }

        val f = floor(time * GRAIN_FPS).toInt()
        if (f != lastFilmFrame) {
            lastFilmFrame = f
            gx = rand.next() * GRAIN_TILE
            gy = rand.next() * GRAIN_TILE
            gk = if (rand.next() < 0.5f) 0 else 1
            if (scratchLeft > 0) scratchLeft--
        }
        scratchAt -= dt * p[SCRATCH_RATE]
        if (scratchAt <= 0f) {
            scratchLeft = SCRATCH_FRAMES
            scratchX = 360f + rand.next() * 560f
            scratchAt = SCRATCH_MIN + rand.next() * (SCRATCH_MAX - SCRATCH_MIN)
        }
    }

    override fun draw(sink: AtmosSink) {
        val master = env.master
        if (master <= 0f) return
        drawRoom(sink, master)
        drawMotes(sink, master)
        drawFilm(sink, master)
    }

    private fun drawRoom(sink: AtmosSink, master: Float) {
        sink.additive(false)
        if (env.home) sink.quad(vignetteTop, 1f, 0f, 0f, 1f, -460f, -16f, 1440f, AtmosMath.HERO_FADE_END + 16f, 0.75f * master)
        else sink.quad(vignetteFull, 1f, 0f, 0f, 1f, -60f, -40f, 1080f, 620f, 0.75f * master)
        sink.additive(true)
        val breath = 1f - LAMP_BREATH * p[BREATH] * (0.5f + 0.5f * sin(time * 11.3f) * sin(time * 2.9f))
        sink.quad(sprBeam, LENS_X, LENS_Y, BEAM_LENGTH, BEAM_WIDTH, BEAM_ANGLE, 1f, min(1f, BEAM_ALPHA * p[BEAM] * breath * master))
    }

    private fun drawMotes(sink: AtmosSink, master: Float) {
        sink.additive(true)
        val density = p[MOTES] * env.amount
        for (j in 0 until moteCount) {
            val lit = inBeam(x[j], y[j])
            val m = (if (env.home) AtmosMath.heroMaskY(y[j]) else AtmosMath.profilesMask(x[j], y[j])) * master
            val a = (MOTE_DARK + (MOTE_LIT - MOTE_DARK) * lit) * (0.75f + 0.25f * sin(p1[j] * 5f)) * m *
                AtmosMath.share(density, j, moteCount)
            if (a < 0.02f) continue
            val s = size[j] * (1f + 0.6f * lit)
            sink.quad(sprMote[kind[j]], x[j], y[j], s, s, rot[j], 1f, min(1f, a))
        }
    }

    private fun drawFilm(sink: AtmosSink, master: Float) {
        val bot = bottom()
        val cuts = grainCut[gk]
        sink.additive(false)
        val a = min(1f, GRAIN_ALPHA * p[GRAIN]) * master
        if (a >= 0.005f) {
            val left = if (env.home) 300f else 0f
            var ty = -gy
            while (ty < bot) {
                val cut = min(GRAIN_TILE, bot - ty)
                val rows = (cuts.size * cut / GRAIN_TILE + 0.999f).toInt().coerceIn(1, cuts.size)
                var tx = left - gx
                while (tx < STAGE_W) {
                    sink.quad(cuts[rows - 1], 1f, 0f, 0f, 1f, tx, ty, GRAIN_TILE, cut, a)
                    tx += GRAIN_TILE
                }
                ty += GRAIN_TILE
            }
        }
        if (scratchLeft > 0) {
            sink.additive(true)
            sink.quad(sprScratch, scratchX, bot * 0.5f, 2f, bot, 0f, 1f, 0.28f * master)
            sink.additive(false)
        }
    }

    companion object {
        private const val TWO_PI = 6.2831855f
        private const val LENS_X = -30f
        private const val LENS_Y = -24f
        private const val BEAM_ANGLE = 0.25f
        private const val BEAM_SPREAD = 0.17f
        private const val BEAM_LENGTH = 1080f
        private val BEAM_WIDTH = 2f * tan(BEAM_SPREAD) * BEAM_LENGTH
        private const val BEAM_ALPHA = 0.30f
        private const val LAMP_BREATH = 0.035f
        private const val MOTE_DARK = 0.10f
        private const val MOTE_LIT = 0.95f
        private const val MOTE_DRIFT = 5f
        private const val MOTE_RISE = 2.5f
        private const val GRAIN_ALPHA = 0.07f
        private const val GRAIN_FPS = 24f
        private const val GRAIN_TILE = 128f
        const val SCRATCH_MIN = 7f
        const val SCRATCH_MAX = 18f
        private const val SCRATCH_FRAMES = 3

        private const val MOTES = 0
        private const val GRAIN = 1
        private const val SCRATCH_RATE = 2
        private const val BREATH = 3
        private const val BEAM = 4

        private const val DEFAULT_MOOD = "classic"
        val MOOD_NAMES = listOf("classic", "cleanPrint", "oldPrint")

        // share of dust out, grain strength, how often a scratch comes, lamp unsteadiness, beam strength
        private val MOODS = arrayOf(
            floatArrayOf(0.80f, 1.00f, 1.0f, 1.0f, 1.00f),
            floatArrayOf(0.50f, 0.55f, 0.0f, 0.6f, 0.85f),
            floatArrayOf(1.00f, 1.50f, 3.0f, 2.2f, 1.10f)
        )
    }
}
