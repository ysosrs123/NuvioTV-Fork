package com.nuvio.tv.core.atmosphere.motion

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A fire below the picture: the room darkens away from it, two patches of firelight breathe along the hearth, and
 * embers ride the hot air up a widening spiral, burning down from yellow to red as they cool. Now and then the wood
 * pops: the light jumps and a few embers are thrown up fast.
 */
class CosyMotion(tier: AtmosTier, sprites: AtmosSprites, seed: Int, mood: String? = null) : AtmosMotion {
    override val env = AtmosEnv()
    override val homeReach = 440f
    private val rand = AtmosRandom(seed)
    private val moods = AtmosMood(MOOD_NAMES, MOODS, mood ?: DEFAULT_MOOD)
    private val p = moods.p
    override val moodNames: List<String> get() = moods.names
    override val moodName: String get() = moods.name

    /** Counts pops of the wood, so a listener can answer each one with a crackle. */
    var pops = 0
        private set

    private val emberCount = if (tier == AtmosTier.ENHANCED) 60 else 25
    private val sprEmber = Array(3) { k -> sprites.run("ember$k", 3) }
    private val sprFire0 = sprites["fire0"]
    private val sprFire1 = sprites["fire1"]
    private val vignette = sprites["vignette"]
    private val vignetteTop = AtmosSprite(vignette.x, vignette.y, vignette.w, vignette.h / 2, 0f, 0f)
    private val vignetteFull = AtmosSprite(vignette.x, vignette.y, vignette.w, vignette.h, 0f, 0f)

    private var time = 0f
    private var pop = 0f
    private var nextPop = 4f

    private val x0 = FloatArray(emberCount)
    private val y = FloatArray(emberCount)
    private val vy = FloatArray(emberCount)
    private val age = FloatArray(emberCount)
    private val life = FloatArray(emberCount)
    private val ph = FloatArray(emberCount)
    private val size = FloatArray(emberCount)
    private val drift = FloatArray(emberCount)
    private val kind = IntArray(emberCount)
    private val rot = FloatArray(emberCount)

    init {
        for (j in 0 until emberCount) spawn(j, anywhere = true, thrown = false)
    }

    override fun setMood(name: String, seconds: Float) = moods.set(name, seconds)

    private fun floorY(): Float = if (env.home) AtmosMath.HERO_FADE_END else STAGE_H

    private fun spawn(j: Int, anywhere: Boolean, thrown: Boolean) {
        x0[j] = SOURCE_X + (rand.next() - 0.5f) * SOURCE_SPREAD * (if (thrown) 0.4f else 1f)
        y[j] = floorY() + 4f + rand.next() * 20f
        vy[j] = (RISE + rand.next() * RISE_VAR) * (if (thrown) 2.1f else 1f)
        life[j] = (LIFE + rand.next() * LIFE_VAR) * (if (thrown) 0.55f else 1f)
        age[j] = if (anywhere) rand.next() * life[j] else 0f
        if (anywhere) {
            val t = age[j]
            y[j] -= RISE_FLOOR * t + (vy[j] - RISE_FLOOR) * (1f - exp(-COOLING * t)) / COOLING
            vy[j] = RISE_FLOOR + (vy[j] - RISE_FLOOR) * exp(-COOLING * t)
        }
        ph[j] = rand.next() * TWO_PI
        size[j] = 5.5f + 6.5f * rand.next() * rand.next()
        drift[j] = 0.6f + 0.8f * rand.next()
        kind[j] = (rand.next() * 3).toInt()
        rot[j] = rand.next() * TWO_PI
    }

    override fun step(dt: Float) {
        time += dt
        moods.step(dt)
        pop = max(0f, pop - dt * 3.2f)
        nextPop -= dt * p[POP_RATE]
        var throwN = 0
        if (nextPop <= 0f) {
            pop = 1f
            pops++
            throwN = p[THROW_N].roundToInt()
            nextPop = POP_MIN + rand.next() * (POP_MAX - POP_MIN)
        }
        val k = exp(-COOLING * dt)
        val riseScale = p[RISE_SCALE]
        for (j in 0 until emberCount) {
            age[j] += dt
            if (age[j] >= life[j] || y[j] < -12f) {
                spawn(j, anywhere = false, thrown = false)
                continue
            }
            if (throwN > 0 && age[j] > life[j] * 0.6f) {
                spawn(j, anywhere = false, thrown = true)
                throwN--
                continue
            }
            vy[j] = RISE_FLOOR + (vy[j] - RISE_FLOOR) * k
            y[j] -= vy[j] * riseScale * dt
            ph[j] += TWIST_RATE * drift[j] * dt
            rot[j] += 1.2f * dt
        }
    }

    override fun draw(sink: AtmosSink) {
        val master = env.master
        if (master <= 0f) return
        drawRoom(sink, master)
        drawEmbers(sink, master)
    }

    private fun drawRoom(sink: AtmosSink, master: Float) {
        val home = env.home
        sink.additive(false)
        if (home) sink.quad(vignetteTop, 1f, 0f, 0f, 1f, -460f, -16f, 1440f, AtmosMath.HERO_FADE_END + 16f, 0.62f * master)
        else sink.quad(vignetteFull, 1f, 0f, 0f, 1f, -60f, -40f, 1080f, 620f, 0.62f * master)

        val a = FIRE_ALPHA + FIRE_SWAY * sin(time * 2.1f) * sin(time * 0.83f) + FIRE_POP * pop
        val b = FIRE_ALPHA * 0.7f + FIRE_SWAY * sin(time * 3.4f + 1.2f) * sin(time * 1.31f) + FIRE_POP * 0.6f * pop
        val fy = if (home) AtmosMath.HERO_FADE_END - 40f else STAGE_H - 30f
        val fire = p[FIRE]
        sink.additive(true)
        sink.quad(sprFire0, SOURCE_X - 150f, fy + 20f, 720f, 380f, 0f, 1f, min(1f, max(0f, a) * 0.8f * fire * master))
        sink.quad(sprFire1, SOURCE_X + 160f, fy + 26f, 660f, 340f, 0.6f, 1f, min(1f, max(0f, b) * fire * master))
    }

    private fun drawEmbers(sink: AtmosSink, master: Float) {
        val top = floorY()
        val density = p[DENSITY] * env.amount
        sink.additive(true)
        for (j in 0 until emberCount) {
            val f = age[j] / life[j]
            val h = (top - y[j]) / top
            if (h < 0f) continue
            val x = x0[j] + DRAUGHT * drift[j] * age[j] + TWIST * (0.25f + h) * sin(ph[j])
            val m = (if (env.home) AtmosMath.heroMaskY(y[j]) else AtmosMath.profilesMask(x, y[j])) * master
            if (m < 0.02f) continue
            val heat = if (f < 0.30f) 0 else if (f < 0.68f) 1 else 2
            val waver = 0.72f + 0.28f * sin(age[j] * 9f + ph[j] * 3f)
            val a = (if (f > 0.82f) (1f - f) / 0.18f else 1f) * waver * m * AtmosMath.share(density, j, emberCount)
            if (a < 0.01f) continue
            val s = size[j] * (1f - 0.45f * f)
            sink.quad(sprEmber[kind[j]][heat], x, y[j], s, s, rot[j], 1f, min(1f, a))
        }
        sink.additive(false)
    }

    companion object {
        private const val TWO_PI = 6.2831855f
        private const val SOURCE_X = 650f
        private const val SOURCE_SPREAD = 520f
        private const val RISE = 70f
        private const val RISE_VAR = 45f
        private const val COOLING = 0.42f
        private const val RISE_FLOOR = 14f
        private const val TWIST = 26f
        private const val TWIST_RATE = 1.5f
        private const val DRAUGHT = 22f
        private const val LIFE = 5.5f
        private const val LIFE_VAR = 3.5f
        const val POP_MIN = 3.5f
        const val POP_MAX = 9f
        private const val FIRE_ALPHA = 0.20f
        private const val FIRE_SWAY = 0.07f
        private const val FIRE_POP = 0.12f

        private const val DENSITY = 0
        private const val RISE_SCALE = 1
        private const val POP_RATE = 2
        private const val THROW_N = 3
        private const val FIRE = 4

        private const val DEFAULT_MOOD = "steady"
        val MOOD_NAMES = listOf("lowEmbers", "steady", "lively")

        // share of embers out, rise speed, how often the wood pops, embers thrown by a pop, firelight strength
        private val MOODS = arrayOf(
            floatArrayOf(0.45f, 0.65f, 0.35f, 2f, 0.80f),
            floatArrayOf(0.80f, 1.00f, 1.00f, 4f, 1.00f),
            floatArrayOf(1.00f, 1.25f, 2.40f, 6f, 1.20f)
        )
    }
}
