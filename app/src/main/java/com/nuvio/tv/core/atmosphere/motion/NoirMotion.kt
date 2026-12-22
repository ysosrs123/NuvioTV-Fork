package com.nuvio.tv.core.atmosphere.motion

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * A rainy night behind venetian blinds. Light from a window off to the right falls through the slats in soft slanted
 * bars; now and then a passing car's headlights shine through the same still blinds, and as the beam turns a brighter
 * band travels across the bars. Drops gather on the glass and run down.
 */
class NoirMotion(tier: AtmosTier, sprites: AtmosSprites, seed: Int, mood: String? = null) : AtmosMotion {
    override val env = AtmosEnv()
    private val rand = AtmosRandom(seed)
    private val moods = AtmosMood(MOOD_NAMES, MOODS, mood ?: DEFAULT_MOOD)
    private val p = moods.p
    override val moodNames: List<String> get() = moods.names
    override val moodName: String get() = moods.name

    private val segments = if (tier == AtmosTier.ENHANCED) 4 else 2
    private val dropCount = if (tier == AtmosTier.ENHANCED) 26 else 12
    private val sprSlat = sprites["slat"]
    private val sprShade = sprites["shade"]
    private val sprDrop = sprites.run("drop", 4)
    private val sprTrail = sprites["trail"]

    /** Counts the cars that pass, so a listener can answer each one. */
    var carPasses = 0
        private set

    private var time = 0f
    private var carT = -1f
    private var carWait = 0f

    private val gx = FloatArray(dropCount)
    private val gy = FloatArray(dropCount)
    private val gs = FloatArray(dropCount)
    private val gvy = FloatArray(dropCount)
    private val gage = FloatArray(dropCount)
    private val gtrail = FloatArray(dropCount)
    private val gfade = FloatArray(dropCount)
    private val gwait = FloatArray(dropCount)
    private val gspr = IntArray(dropCount)
    private val gstate = IntArray(dropCount)

    init {
        carWait = CAR_FIRST + rand.next() * CAR_FIRST
        for (j in 0 until dropCount) {
            gstate[j] = WAIT
            gwait[j] = rand.next() * 6f
        }
    }

    override fun setMood(name: String, seconds: Float) = moods.set(name, seconds)

    /** True while a car's headlights are crossing the blinds. */
    val carPassing: Boolean get() = carT >= 0f

    private fun bottom(): Float = if (env.home) AtmosMath.HERO_FADE_END else STAGE_H

    private fun mask(x: Float, y: Float): Float =
        if (env.home) AtmosMath.heroMaskY(y) * AtmosMath.heroMaskX(x, TEXT_SIDE_FLOOR) else AtmosMath.profilesMask(x, y)

    private fun spawn(j: Int) {
        val left = if (env.home) GLASS_LEFT_HOME else 0f
        gx[j] = left + rand.next() * (STAGE_W - left)
        gy[j] = 6f + rand.next() * (bottom() - 40f)
        gs[j] = DROP_MIN + rand.next() * rand.next() * (DROP_MAX - DROP_MIN)
        gspr[j] = (rand.next() * 4).toInt().coerceIn(0, 3)
        gvy[j] = 0f
        gage[j] = 0f
        gtrail[j] = 0f
        gfade[j] = 1f
        gstate[j] = SIT
    }

    override fun step(dt: Float) {
        time += dt
        moods.step(dt)
        stepCar(dt)
        val bot = bottom()
        for (j in 0 until dropCount) {
            when (gstate[j]) {
                WAIT -> {
                    gwait[j] -= dt * (0.4f + p[RAIN])
                    if (gwait[j] <= 0f) spawn(j)
                }
                SIT -> {
                    gage[j] += dt
                    if (gage[j] > SIT_MIN + (j % 5) * 1.3f) {
                        if (gs[j] > RUN_SIZE || rand.next() < 0.35f) {
                            gstate[j] = RUN
                            gvy[j] = RUN_SPEED * (0.6f + 0.6f * rand.next())
                        } else gstate[j] = DRY
                    }
                }
                RUN -> {
                    gage[j] += dt
                    val slip = 0.55f + 0.45f * sin(gage[j] * (3f + j % 3))
                    val d = gvy[j] * slip * dt
                    gy[j] += d
                    gtrail[j] = min(TRAIL_MAX, gtrail[j] + d)
                    if (gy[j] > bot + 10f || gtrail[j] >= TRAIL_MAX && rand.next() < dt * 0.6f) gstate[j] = DRY
                }
                DRY -> {
                    gfade[j] -= dt / DRY_SECONDS
                    if (gfade[j] <= 0f) {
                        gstate[j] = WAIT
                        gwait[j] = 1f + rand.next() * 5f
                    }
                }
            }
        }
    }

    private fun stepCar(dt: Float) {
        if (carT >= 0f) {
            carT += dt
            if (carT >= CAR_SECONDS) carT = -1f
            return
        }
        val rate = p[CARS] * env.pace
        if (rate <= 0f) return
        carWait -= dt * rate
        if (carWait <= 0f) {
            carT = 0f
            carPasses++
            carWait = CAR_MIN + rand.next() * (CAR_MAX - CAR_MIN)
        }
    }

    /** Starts a pass now; for the tests and the settings preview. */
    fun passCar() {
        carT = 0f
        carPasses++
    }

    override fun draw(sink: AtmosSink) {
        val master = env.master
        if (master <= 0f) return
        drawShade(sink, master)
        drawBlinds(sink, master)
        drawGlass(sink, master)
    }

    private fun drawShade(sink: AtmosSink, master: Float) {
        sink.additive(false)
        val bot = bottom()
        val strips = if (env.home) 4 else 1
        val from = if (env.home) SHADE_FROM_HOME else 0f
        val w = (STAGE_W - from) / strips
        for (s in 0 until strips) {
            val ramp = if (env.home) AtmosMath.smooth((s + 0.5f) / strips * 1.6f) else 1f
            val a = SHADE_ALPHA * p[LIGHT] * ramp * master
            if (a < 0.005f) continue
            sink.quad(sprShade, 1f, 0f, 0f, 1f, from + s * w, -8f, w + 0.5f, bot + 8f, a)
        }
    }

    private fun corner(u: Float, v: Float, out: FloatArray) {
        out[0] = (TLX + (TRX - TLX) * u) + ((BLX + (BRX - BLX) * u) - (TLX + (TRX - TLX) * u)) * v
        out[1] = (TLY + (TRY - TLY) * u) + ((BLY + (BRY - BLY) * u) - (TLY + (TRY - TLY) * u)) * v
    }

    private val c0 = FloatArray(2)
    private val c1 = FloatArray(2)
    private val c2 = FloatArray(2)

    /** How brightly the headlights light a point at this moment, 0 between cars. */
    fun beamAt(x: Float, y: Float): Float {
        if (carT < 0f) return 0f
        val t = AtmosMath.clamp01(carT / CAR_SECONDS)
        val bright = sin(PI.toFloat() * t).pow(1.2f)
        val angle = BEAM_FROM + (BEAM_TO - BEAM_FROM) * AtmosMath.smooth(t)
        val a = atan2(y - CAR_Y, x - CAR_X)
        val off = (a - angle) / BEAM_HALF
        return bright * exp(-0.5f * off * off)
    }

    private fun drawBlinds(sink: AtmosSink, master: Float) {
        sink.additive(true)
        val bot = bottom()
        for (k in 0 until SLATS) {
            val v0 = k / SLATS.toFloat() * 1.012f
            val v1 = (k + SLAT_OPEN) / SLATS.toFloat()
            for (half in 0..1) {
                val uFrom = if (half == 0) 0f else 0.53f
                val uTo = if (half == 0) 0.47f else 1f
                for (s in 0 until segments) {
                    val ua = uFrom + (uTo - uFrom) * s / segments
                    val ub = uFrom + (uTo - uFrom) * (s + 1) / segments
                    corner(ua, v0, c0)
                    corner(ub, v0, c1)
                    corner(ua, v1, c2)
                    val cx = (c1[0] + c2[0]) * 0.5f
                    val cy = (c1[1] + c2[1]) * 0.5f
                    if (cy > bot + 30f || cx < -20f || cx > STAGE_W + 60f) continue
                    val light = (LIGHT_BASE * p[LIGHT] + LIGHT_BEAM * beamAt(cx, cy)) * mask(cx, cy) * master
                    if (light < 0.006f) continue
                    sink.quad(sprSlat, c1[0] - c0[0], c1[1] - c0[1], c2[0] - c0[0], c2[1] - c0[1], c0[0], c0[1], 1f, 1f, min(1f, light))
                }
            }
        }
        sink.additive(false)
    }

    private fun drawGlass(sink: AtmosSink, master: Float) {
        val share = p[RAIN] * env.amount
        for (j in 0 until dropCount) {
            val st = gstate[j]
            if (st == WAIT) continue
            val out = AtmosMath.share(share, j, dropCount)
            if (out <= 0f) continue
            val m = (if (env.home) AtmosMath.heroMaskY(gy[j] + 8f) else AtmosMath.profilesMask(gx[j], gy[j])) * master * out
            val live = if (st == DRY) gfade[j] else 1f
            if (m * live < 0.01f) continue
            if (gtrail[j] > 2f) sink.quad(sprTrail, gx[j], gy[j], gs[j] * 0.55f, gtrail[j], 0f, 1f, 0.7f * live * m)
            val grow = if (st == SIT) 0.7f + 0.3f * AtmosMath.smooth(gage[j] / 0.15f) else 1f
            sink.quad(sprDrop[gspr[j]], gx[j], gy[j], gs[j] * grow, gs[j] * 1.17f * grow, 0f, 1f, min(1f, live * m))
        }
    }

    companion object {
        private const val SLATS = 13
        private const val SLAT_OPEN = 0.56f
        private const val TLX = 312f
        private const val TLY = -42f
        private const val TRX = 984f
        private const val TRY = -102f
        private const val BLX = 456f
        private const val BLY = 384f
        private const val BRX = 1092f
        private const val BRY = 282f
        private const val LIGHT_BASE = 0.10f
        private const val LIGHT_BEAM = 0.42f
        private const val SHADE_ALPHA = 0.22f
        private const val SHADE_FROM_HOME = 380f
        private const val TEXT_SIDE_FLOOR = 0.25f

        private const val CAR_X = 1176f
        private const val CAR_Y = -144f
        private const val BEAM_FROM = 1.95f
        private const val BEAM_TO = 2.75f
        private const val BEAM_HALF = 0.2f
        const val CAR_SECONDS = 2.6f
        const val CAR_MIN = 14f
        const val CAR_MAX = 32f
        private const val CAR_FIRST = 6f

        private const val GLASS_LEFT_HOME = 300f
        private const val DROP_MIN = 6f
        private const val DROP_MAX = 13f
        private const val RUN_SIZE = 10f
        private const val RUN_SPEED = 55f
        private const val TRAIL_MAX = 70f
        private const val SIT_MIN = 2.2f
        private const val DRY_SECONDS = 1.6f

        private const val WAIT = 0
        private const val SIT = 1
        private const val RUN = 2
        private const val DRY = 3

        private const val RAIN = 0
        private const val CARS = 1
        private const val LIGHT = 2

        private const val DEFAULT_MOOD = "rain"
        val MOOD_NAMES = listOf("rain", "lightRain", "lateNight")

        // share of drops on the glass, how often a car passes, strength of the window light
        private val MOODS = arrayOf(
            floatArrayOf(1.00f, 1.0f, 1.00f),
            floatArrayOf(0.55f, 0.8f, 1.10f),
            floatArrayOf(0.75f, 0.45f, 0.80f)
        )
    }
}
