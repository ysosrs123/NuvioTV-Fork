package com.nuvio.tv.core.atmosphere.motion

import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * A city at night through a wet window: street and sign lights far out of focus at different distances, fine
 * rain, and a neon tube bent round the focused card that strikes with two short stutters when focus lands.
 * The tube's glow wants the user's accent colour: see [wantsAccent].
 */
class NeonMotion(
    tier: AtmosTier,
    sprites: AtmosSprites,
    seed: Int,
    mood: String? = null,
    private val lessFlashing: Boolean = false
) : AtmosMotion {
    override val env = AtmosEnv()
    private val rand = AtmosRandom(seed)
    private val moods = AtmosMood(MOOD_NAMES, MOODS, mood ?: DEFAULT_MOOD)
    private val p = moods.p
    override val moodNames: List<String> get() = moods.names
    override val moodName: String get() = moods.name

    /** Counts tube strikes, one each time focus lands on a card. */
    var tubeStrikes = 0
        private set

    private val enhanced = tier == AtmosTier.ENHANCED
    private val lightCount = if (enhanced) 20 else 10
    private val rainCount = if (enhanced) 70 else 30

    private val sprLight = arrayOf(
        sprites["lightPink0"], sprites["lightPink1"], sprites["lightCyan0"],
        sprites["lightCyan1"], sprites["lightViolet0"], sprites["lightViolet1"]
    )
    private val sprRain = sprites.run("rain", 3)
    private val glowCorner = sprites["tubeGlowCorner"]
    private val glowEdge = sprites["tubeGlowEdge"]
    private val coreCorner = sprites["tubeCoreCorner"]
    private val coreEdge = sprites["tubeCoreEdge"]

    /** The sprites to tint with the user's accent colour (`tint: "accent"` in the manifest); the rest stay as drawn. */
    val accentSprites: List<AtmosSprite> = listOf(glowCorner, glowEdge)

    fun wantsAccent(sprite: AtmosSprite): Boolean = sprite === glowCorner || sprite === glowEdge

    private var time = 0f

    private val lx = FloatArray(lightCount)
    private val ly = FloatArray(lightCount)
    private val ls = FloatArray(lightCount)
    private val lv = FloatArray(lightCount)
    private val lp = FloatArray(lightCount)
    private val lr = FloatArray(lightCount)
    private val lk = IntArray(lightCount)

    private val rx = FloatArray(rainCount)
    private val ry = FloatArray(rainCount)
    private val rv = FloatArray(rainCount)
    private val ra = FloatArray(rainCount)
    private val rk = IntArray(rainCount)

    private var lit = 0f
    private var serial = env.focusSerial
    private var tx = env.focusX
    private var ty = env.focusY
    private var tw = env.focusW
    private var th = env.focusH

    init {
        for (i in 0 until lightCount) {
            val depth = i.toFloat() / (lightCount - 1)
            ls[i] = LIGHT_MIN + (LIGHT_MAX - LIGHT_MIN) * depth * depth
            lx[i] = 260f + rand.next() * 700f
            ly[i] = 30f + rand.next() * 180f
            lv[i] = (LIGHT_SPEED + (LIGHT_SPEED_NEAR - LIGHT_SPEED) * depth) * (if (rand.next() < 0.5f) -1f else 1f)
            lp[i] = rand.next() * TWO_PI
            lr[i] = 0.25f + 0.5f * rand.next()
            lk[i] = (rand.next() * 6).toInt()
        }
        for (i in 0 until rainCount) drop(i, true)
    }

    override fun setMood(name: String, seconds: Float) = moods.set(name, seconds)

    /** Strikes the tube again; for a focus move the rectangle alone does not show, such as a row that scrolled under it. */
    fun focusLanded() {
        lit = 0f
        tubeStrikes++
    }

    private fun bottom(): Float = if (env.home) AtmosMath.HERO_FADE_END else STAGE_H

    private fun drop(j: Int, anywhere: Boolean) {
        rx[j] = -60f + rand.next() * (STAGE_W + 70f)
        ry[j] = if (anywhere) rand.next() * bottom() else -rand.next() * 50f
        rv[j] = RAIN_SPEED * (0.75f + 0.5f * rand.next())
        ra[j] = RAIN_ALPHA * (0.5f + 0.5f * rand.next())
        rk[j] = (rand.next() * 3).toInt()
    }

    override fun step(dt: Float) {
        time += dt
        moods.step(dt)
        val lightSpeed = p[LIGHT_SPEED_SCALE]
        val pulse = p[PULSE]
        for (j in 0 until lightCount) {
            lx[j] += lv[j] * lightSpeed * dt
            lp[j] += lr[j] * pulse * dt
            if (lx[j] > STAGE_W + ls[j]) lx[j] = 200f - ls[j] else if (lx[j] < 200f - ls[j]) lx[j] = STAGE_W + ls[j]
        }
        val bot = bottom()
        for (j in 0 until rainCount) {
            rx[j] += RAIN_SIN * rv[j] * dt
            ry[j] += RAIN_COS * rv[j] * dt
            if (ry[j] - rv[j] * RAIN_EXPOSURE > bot) drop(j, false)
        }
        if (env.focusSerial != serial || env.focusX != tx || env.focusY != ty || env.focusW != tw || env.focusH != th) {
            serial = env.focusSerial
            tx = env.focusX
            ty = env.focusY
            tw = env.focusW
            th = env.focusH
            focusLanded()
        }
        lit += dt
    }

    override fun draw(sink: AtmosSink) {
        val master = env.master
        if (master <= 0f) return
        sink.additive(true)
        val home = env.home

        val glow = p[GLOW]
        val lightShare = p[LIGHTS] * env.amount
        for (j in 0 until lightCount) {
            val depth = (ls[j] - LIGHT_MIN) / (LIGHT_MAX - LIGHT_MIN)
            val y = if (home) ly[j] else ly[j] * 2.5f
            val m = (if (home) AtmosMath.heroMaskX(lx[j], 0.05f) * AtmosMath.heroMaskY(y + ls[j] * 0.45f)
                else AtmosMath.profilesMask(lx[j], y)) * master
            val a = min(1f, (LIGHT_ALPHA_FAR + (LIGHT_ALPHA_NEAR - LIGHT_ALPHA_FAR) * depth) * (0.70f + 0.30f * sin(lp[j])) * m * glow *
                AtmosMath.share(lightShare, (j * 3) % lightCount, lightCount))
            if (a < 0.01f) continue
            sink.quad(sprLight[lk[j]], lx[j], y, ls[j], ls[j], 0f, 1f, a)
        }

        val rainShare = p[RAIN] * env.amount
        for (j in 0 until rainCount) {
            val m = (if (home) AtmosMath.heroMaskX(rx[j], 0.25f) * AtmosMath.heroMaskY(ry[j]) else AtmosMath.profilesMask(rx[j], ry[j])) * master
            if (m < 0.02f) continue
            val a = ra[j] * m * AtmosMath.share(rainShare, j, rainCount)
            if (a < 0.01f) continue
            val len = rv[j] * RAIN_EXPOSURE
            sink.quad(sprRain[rk[j]], rx[j], ry[j] - len * 0.5f, RAIN_WIDTH, len, -RAIN_SLANT, 1f, a)
        }

        sink.additive(false)
    }

    override val hasFocusDetail: Boolean get() = true

    override fun drawFocus(sink: AtmosSink) {
        val master = env.master
        if (master <= 0f || !env.home || !env.hasFocus || env.amount <= 0f || env.focusSerial != serial) return
        sink.additive(true)
        run {
            val u = lit / STRIKE
            var k = if (lessFlashing) AtmosMath.smooth(u)
                else if (u < 0.18f) 0.7f else if (u < 0.36f) 0.1f else if (u < 0.52f) 0.85f else if (u < 0.68f) 0.3f else 1f
            k *= 1f - HUM * (0.5f + 0.5f * sin(time * 37f) * sin(time * 5.3f))
            ring(sink, glowCorner, glowEdge, k * master)
            ring(sink, coreCorner, coreEdge, 0.9f * k * master)
        }
        sink.additive(false)
    }

    private fun ring(sink: AtmosSink, corner: AtmosSprite, edge: AtmosSprite, a: Float) {
        val x0 = tx - TUBE_OUT
        val y0 = ty - TUBE_OUT
        val x1 = tx + tw + TUBE_OUT
        val y1 = ty + th + TUBE_OUT
        val b = TUBE_BEND
        val q = HALF_PI
        sink.quad(corner, x0 + b, y0 + b, TUBE_SIZE, TUBE_SIZE, 0f, 1f, a)
        sink.quad(corner, x1 - b, y0 + b, TUBE_SIZE, TUBE_SIZE, q, 1f, a)
        sink.quad(corner, x1 - b, y1 - b, TUBE_SIZE, TUBE_SIZE, 2f * q, 1f, a)
        sink.quad(corner, x0 + b, y1 - b, TUBE_SIZE, TUBE_SIZE, 3f * q, 1f, a)
        sink.quad(edge, (x0 + x1) / 2f, y0, x1 - x0 - 2f * b, TUBE_SIZE, 0f, 1f, a)
        sink.quad(edge, (x0 + x1) / 2f, y1, x1 - x0 - 2f * b, TUBE_SIZE, 0f, 1f, a)
        sink.quad(edge, x0, (y0 + y1) / 2f, y1 - y0 - 2f * b, TUBE_SIZE, q, 1f, a)
        sink.quad(edge, x1, (y0 + y1) / 2f, y1 - y0 - 2f * b, TUBE_SIZE, q, 1f, a)
    }

    companion object {
        private const val TWO_PI = 6.2831855f
        private const val HALF_PI = 1.5707964f
        private const val LIGHT_MIN = 32f
        private const val LIGHT_MAX = 104f
        private const val LIGHT_SPEED = 4f
        private const val LIGHT_SPEED_NEAR = 20f
        private const val LIGHT_ALPHA_FAR = 0.46f
        private const val LIGHT_ALPHA_NEAR = 0.20f
        private const val RAIN_SPEED = 520f
        private const val RAIN_SLANT = 0.12f
        private val RAIN_SIN = sin(RAIN_SLANT)
        private val RAIN_COS = cos(RAIN_SLANT)
        private const val RAIN_EXPOSURE = 0.036f
        private const val RAIN_WIDTH = 2.0f
        private const val RAIN_ALPHA = 0.60f
        private const val TUBE_OUT = 3f
        private const val TUBE_BEND = 8f
        private const val TUBE_SIZE = 16f
        const val STRIKE = 0.34f
        private const val HUM = 0.05f

        private const val LIGHTS = 0
        private const val LIGHT_SPEED_SCALE = 1
        private const val GLOW = 2
        private const val RAIN = 3
        private const val PULSE = 4

        private const val DEFAULT_MOOD = "rainyRush"
        val MOOD_NAMES = listOf("rainyRush", "lateNight", "afterRain")

        // share of lights out, how fast the lights slide, light strength, share of rain out, how fast the lights swell and sink
        private val MOODS = arrayOf(
            floatArrayOf(1.00f, 1.6f, 1.00f, 1.00f, 1.3f),
            floatArrayOf(0.60f, 0.5f, 0.85f, 0.00f, 0.6f),
            floatArrayOf(1.00f, 0.9f, 1.25f, 0.25f, 1.0f)
        )
    }
}
