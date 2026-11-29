package com.nuvio.tv.core.atmosphere.motion

import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * Paper lanterns rising and gold dust. A lantern hangs under its own hot air, so it swings about its crown and
 * leans into the breeze; near ones are larger and faster, far ones drawn first. Dust lights up near a lantern.
 */
class LunarNewYearMotion(
    tier: AtmosTier,
    sprites: AtmosSprites,
    seed: Int,
    val strong: Boolean = false,
    mood: String? = null
) : AtmosMotion {
    override val env = AtmosEnv()
    private val rand = AtmosRandom(seed)
    private val moods = AtmosMood(MOOD_NAMES, MOODS, mood ?: if (strong) "strong" else "festival")
    private val p = moods.p
    override val moodNames: List<String> get() = moods.names
    override val moodName: String get() = moods.name

    private val enhanced = tier == AtmosTier.ENHANCED
    private val lanternCount = if (enhanced) 16 else 8
    private val dustCount = if (enhanced) 30 else 12

    private val sprLantern = arrayOf(sprites["lanternSky0"], sprites["lanternSky1"], sprites["lanternRound"])
    private val sprGlow = sprites["glow"]
    private val sprDust = arrayOf(sprites["dust0"], sprites["dust1"], sprites["dust2"], sprites["dustField0"], sprites["dustField1"])

    private var time = 0f

    private val x = FloatArray(lanternCount)
    private val y = FloatArray(lanternCount)
    private val size = FloatArray(lanternCount)
    private val ph = FloatArray(lanternCount)
    private val f1 = FloatArray(lanternCount)
    private val f2 = FloatArray(lanternCount)
    private val vx = FloatArray(lanternCount)
    private val kind = IntArray(lanternCount)

    private val dx = FloatArray(dustCount)
    private val dy = FloatArray(dustCount)
    private val dp = FloatArray(dustCount)
    private val ds = FloatArray(dustCount)
    private val dk = IntArray(dustCount)

    init {
        for (j in 0 until lanternCount) place(j, true)
        for (j in 0 until dustCount) placeDust(j, true)
    }

    override fun setMood(name: String, seconds: Float) = moods.set(name, seconds)

    private fun bottom(): Float = if (env.home) AtmosMath.HERO_FADE_END else STAGE_H

    private fun place(j: Int, anywhere: Boolean) {
        val depth = if (lanternCount > 1) j.toFloat() / (lanternCount - 1) else 1f
        size[j] = SIZE_MIN + (SIZE_MAX - SIZE_MIN) * depth * depth
        x[j] = (if (env.home) 250f else 40f) + rand.next() * (if (env.home) 680f else 880f)
        val h = size[j] * 1.4f
        y[j] = if (anywhere) rand.next() * (bottom() + h) - h * 0.2f else bottom() + h * (0.6f + rand.next())
        ph[j] = rand.next() * TWO_PI
        f1[j] = 5f + 4f * rand.next()
        f2[j] = 11f + 7f * rand.next()
        vx[j] = 0f
        kind[j] = (rand.next() * 3).toInt()
    }

    private fun placeDust(j: Int, anywhere: Boolean) {
        dx[j] = rand.next() * STAGE_W
        dy[j] = if (anywhere) rand.next() * bottom() else bottom() + rand.next() * 20f
        dp[j] = rand.next() * TWO_PI
        if (j % 2 == 0) {
            dk[j] = 3 + ((j / 2) and 1)
            ds[j] = 130f + 60f * rand.next()
        } else {
            dk[j] = if (rand.next() < 0.3f) 2 else (rand.next() * 2).toInt()
            ds[j] = if (dk[j] == 2) 8f + 4f * rand.next() else 4f + 3f * rand.next()
        }
    }

    private fun flicker(j: Int): Float {
        val a = sin(time * f1[j] + ph[j])
        val b = sin(time * f2[j] + ph[j] * 2.3f)
        return 1f - FLICKER * (0.5f + 0.3f * a + 0.2f * b * a)
    }

    override fun step(dt: Float) {
        time += dt
        moods.step(dt)
        val breeze = (BREEZE * sin(time * BREEZE_RATE) + 3f * sin(time * 0.37f)) * p[BREEZE_SCALE]
        val riseScale = p[RISE_SCALE]
        for (j in 0 until lanternCount) {
            val depth = (size[j] - SIZE_MIN) / (SIZE_MAX - SIZE_MIN)
            vx[j] += (breeze * (0.4f + 0.6f * depth) - vx[j]) * dt * 0.5f
            x[j] += vx[j] * dt
            y[j] -= (RISE_FAR + (RISE_NEAR - RISE_FAR) * depth) * riseScale * dt
            ph[j] += SWING_RATE * (1.25f - 0.5f * depth) * dt
            if (y[j] < -size[j] * 1.6f || x[j] < -80f || x[j] > STAGE_W + 80f) place(j, false)
        }
        for (j in 0 until dustCount) {
            dp[j] += dt * 0.8f
            dx[j] += (DUST_WANDER * sin(dp[j]) + 3f * sin(time * BREEZE_RATE)) * dt
            dy[j] -= DUST_RISE * (0.6f + 0.5f * sin(dp[j] * 0.7f + j)) * dt + DUST_RISE * 0.4f * dt
            if (dy[j] < -10f) placeDust(j, false)
        }
    }

    override fun draw(sink: AtmosSink) {
        val master = env.master
        if (master <= 0f) return
        drawLanterns(sink, master)
        drawDust(sink, master)
        sink.additive(false)
    }

    private fun drawLanterns(sink: AtmosSink, master: Float) {
        val density = p[DENSITY] * env.amount
        val swing = p[SWING_SCALE]
        for (j in 0 until lanternCount) {
            val depth = (size[j] - SIZE_MIN) / (SIZE_MAX - SIZE_MIN)
            val w = size[j]
            val h = w * ASPECT[kind[j]]
            val m = (if (env.home) AtmosMath.heroMaskX(x[j], TEXT_SIDE_FLOOR) * AtmosMath.heroMaskY(y[j] + h * 0.45f)
                else AtmosMath.profilesMask(x[j], y[j])) * master * AtmosMath.share(density, (j * 5) % lanternCount, lanternCount)
            if (m < 0.02f) continue
            val lean = SWING * swing * sin(ph[j]) + LEAN * vx[j]
            val c = cos(lean)
            val n = sin(lean)
            val s = sprLantern[kind[j]]
            val crownY = y[j] - h * 0.5f
            val ox = w * (s.ax - 0.5f)
            val oy = h * s.ay
            sink.additive(false)
            sink.quad(s, x[j] + c * ox - n * oy, crownY + n * ox + c * oy, w, h, lean, 1f, (0.90f + 0.10f * depth) * m)
            val k = flicker(j)
            val gx = x[j] - n * h * 0.62f
            val gy = crownY + c * h * 0.62f
            sink.additive(true)
            sink.quad(sprGlow, gx, gy, w * 2.1f, w * 2.1f, 0f, 1f, LIGHT_ALPHA * (0.45f + 0.55f * depth) * k * m)
        }
    }

    private fun drawDust(sink: AtmosSink, master: Float) {
        sink.additive(true)
        val r2 = DUST_REACH * DUST_REACH
        val strength = p[DUST]
        val patches = 0.45f + 0.55f * AtmosMath.clamp01((strength - 0.75f) / 0.75f)
        for (j in 0 until dustCount) {
            val out = AtmosMath.share(env.amount, j, dustCount)
            if (out <= 0f) continue
            var lit = 0f
            for (q in 0 until lanternCount) {
                val ex = dx[j] - x[q]
                val ey = dy[j] - y[q]
                val d2 = ex * ex + ey * ey
                if (d2 < r2 * 4f) {
                    val e = exp(-d2 / r2) * (size[q] / SIZE_MAX)
                    if (e > lit) lit = e
                }
            }
            val m = (if (env.home) AtmosMath.heroMaskX(dx[j], TEXT_SIDE_FLOOR) * AtmosMath.heroMaskY(dy[j])
                else AtmosMath.profilesMask(dx[j], dy[j])) * master * out
            val patch = dk[j] >= 3
            var a = if (patch) patches * (0.75f + 0.25f * sin(dp[j] * 1.3f)) * (0.7f + 0.5f * lit) * m
                else (DUST_DULL + (DUST_LIT - DUST_DULL) * lit) * (0.7f + 0.3f * sin(dp[j] * 3.1f)) * m * strength
            if (a > 1f) a = 1f
            if (a < 0.02f) continue
            val grow = if (patch) 1f else 1f + 0.5f * lit
            sink.quad(sprDust[dk[j]], dx[j], dy[j], ds[j] * grow, ds[j] * grow, if (patch) 0f else dp[j] * 0.3f, 1f, a)
        }
    }

    companion object {
        private const val TWO_PI = 6.2831855f

        private const val SIZE_MIN = 24f
        private const val SIZE_MAX = 62f
        private const val RISE_FAR = 7f
        private const val RISE_NEAR = 21f
        private const val SWING = 0.085f
        private const val SWING_RATE = 0.9f
        private const val BREEZE = 9f
        private const val BREEZE_RATE = 0.11f
        private const val LEAN = 0.012f
        private const val FLICKER = 0.22f
        private const val LIGHT_ALPHA = 0.50f
        private const val DUST_RISE = 9f
        private const val DUST_WANDER = 7f
        private const val DUST_DULL = 0.30f
        private const val DUST_LIT = 0.95f
        private const val DUST_REACH = 70f
        private const val TEXT_SIDE_FLOOR = 0.22f
        private val ASPECT = floatArrayOf(124f / 88f, 116f / 100f, 128f / 96f)

        private const val DENSITY = 0
        private const val RISE_SCALE = 1
        private const val BREEZE_SCALE = 2
        private const val SWING_SCALE = 3
        private const val DUST = 4

        val MOOD_NAMES = listOf("fewLanterns", "festival", "strong")

        // share of lanterns out, rise speed, breeze, swing, gold dust strength
        private val MOODS = arrayOf(
            floatArrayOf(0.50f, 0.75f, 0.5f, 0.8f, 0.8f),
            floatArrayOf(1.00f, 1.15f, 1.4f, 1.2f, 1.0f),
            floatArrayOf(1.00f, 1.00f, 1.0f, 1.0f, 1.5f)
        )
    }
}
