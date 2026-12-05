package com.nuvio.tv.core.atmosphere.motion

import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * Light flat things falling through air: petals, rose petals, leaves. Each piece either flutters (rocks like a
 * pendulum, stalls when flat, slides away when tilted) or tumbles (spins end over end and drifts to one side).
 * A gust front crossing the screen carries the pieces it reaches and shakes them into a faster rhythm.
 *
 * [p] is the theme's mood numbers; its first six are steady wind, gust crest, gust front speed, fall speed,
 * rhythm and share of pieces out, in that order.
 */
class AtmosFlutter(
    val count: Int,
    private val sprites: Array<AtmosSprite>,
    private val backs: Array<AtmosSprite>?,
    private val sizeMin: Float,
    private val sizeMax: Float,
    private val fallMin: Float,
    private val fallMax: Float,
    private val glide: Float,
    private val tumbleShare: Float,
    private val gustLength: Float,
    private val textFloor: Float,
    val spawnLeft: Float,
    private val aspect: Float,
    private val p: FloatArray,
    private val env: AtmosEnv,
    private val rand: AtmosRandom
) {
    val x = FloatArray(count)
    val y = FloatArray(count)
    private val vx = FloatArray(count)
    val size = FloatArray(count)
    private val fall = FloatArray(count)
    private val phase = FloatArray(count)
    private val rate = FloatArray(count)
    private val swing = FloatArray(count)
    private val spin = FloatArray(count)
    private val turn = FloatArray(count)
    private val lag = FloatArray(count)
    private val alpha = FloatArray(count)
    private val tumbles = BooleanArray(count)
    private val spr = IntArray(count)
    private val dir = FloatArray(count)
    private var time = 0f
    private var gustPos = 0f

    /** Pieces that went out of the picture and started again from the top. */
    var respawns = 0
        private set

    /** Gust crests that have crossed the middle of the screen. */
    val gusts: Int get() = crestIndex() - firstCrest

    private val firstCrest = crestIndex()

    private fun crestIndex(): Int = floor((gustPos + gustLength * 0.5f - STAGE_W * 0.5f) / gustLength).toInt()

    init {
        for (j in 0 until count) spawn(j, true)
    }

    fun bottom(): Float = if (env.home) AtmosMath.HERO_FADE_END else STAGE_H

    fun gust(at: Float): Float {
        var s = sin((at - gustPos) * (PI / gustLength))
        s *= s
        return s * s * (0.55f + 0.45f * sin(time * 0.09f + 0.4f))
    }

    private fun spawn(j: Int, anywhere: Boolean) {
        val u = rand.next()
        size[j] = sizeMin + (sizeMax - sizeMin) * u
        fall[j] = fallMin + (fallMax - fallMin) * rand.next()
        x[j] = -spawnLeft + rand.next() * (STAGE_W + spawnLeft + 40f)
        y[j] = if (anywhere) -20f + rand.next() * (bottom() + 20f) else -14f - rand.next() * 40f
        vx[j] = 0f
        lag[j] = 0.5f + 0.9f * u
        tumbles[j] = rand.next() < tumbleShare
        phase[j] = rand.next() * TWO_PI
        rate[j] = if (tumbles[j]) 3.2f + 3.0f * rand.next() else 1.7f + 1.5f * rand.next()
        swing[j] = glide * (0.7f + 0.6f * rand.next())
        dir[j] = if (rand.next() < 0.5f) -1f else 1f
        turn[j] = rand.next() * TWO_PI
        spin[j] = (rand.next() - 0.5f) * (if (tumbles[j]) 0.6f else 1.4f)
        alpha[j] = 0.86f + 0.14f * rand.next()
        spr[j] = (rand.next() * sprites.size).toInt()
    }

    private fun pitchOf(j: Int): Float = if (tumbles[j]) phase[j] else FLUTTER_TILT * sin(phase[j])

    fun step(dt: Float) {
        time += dt
        gustPos += p[GUST_SPEED] * dt
        val bot = bottom()
        val windBase = p[WIND_BASE]
        val gustPeak = p[GUST_PEAK]
        val fallScale = p[FALL_SCALE]
        val rhythm = p[RHYTHM]
        for (j in 0 until count) {
            val g = gust(x[j])
            vx[j] += ((windBase + gustPeak * g) - vx[j]) * dt / lag[j]
            phase[j] += rate[j] * rhythm * (1f + SHAKE * g) * dt
            val pitch = pitchOf(j)
            val c = cos(pitch)
            val slide = if (tumbles[j]) swing[j] * (0.55f * dir[j] + 0.45f * sin(2f * pitch)) else swing[j] * sin(2f * pitch)
            x[j] += (vx[j] + slide) * dt
            y[j] += fall[j] * fallScale * (1f - STALL * c * c) * (1f - 0.35f * g) * dt
            turn[j] += spin[j] * dt
            if (y[j] > bot + size[j] || x[j] > STAGE_W + 60f || x[j] < -spawnLeft - 40f) {
                spawn(j, false)
                respawns++
            }
        }
    }

    fun draw(sink: AtmosSink) {
        val master = env.master
        if (master <= 0f) return
        sink.additive(false)
        val density = p[DENSITY] * env.amount
        val home = env.home
        for (j in 0 until count) {
            val m = (if (home) AtmosMath.heroMaskX(x[j], textFloor) * AtmosMath.heroMaskY(y[j]) else AtmosMath.profilesMask(x[j], y[j])) *
                master * AtmosMath.share(density, j, count)
            if (m < 0.02f) continue
            val c = cos(pitchOf(j))
            val face = if (c < 0f) -c else c
            val back = c < 0f && backs != null
            val s = if (back) backs!![spr[j]] else sprites[spr[j]]
            val w = size[j]
            val h = size[j] * aspect
            val cs = cos(turn[j])
            val sn = sin(turn[j])
            val sq = if (face < 0.14f) 0.14f else face
            sink.quad(s, cs, sn, -sn * sq, cs * sq, x[j], y[j], w, h, alpha[j] * (if (back) 0.92f else 1f) * (0.80f + 0.20f * face) * m)
        }
    }

    companion object {
        const val WIND_BASE = 0
        const val GUST_PEAK = 1
        const val GUST_SPEED = 2
        const val FALL_SCALE = 3
        const val RHYTHM = 4
        const val DENSITY = 5

        private const val PI = 3.1415927f
        private const val TWO_PI = 6.2831855f
        private const val FLUTTER_TILT = 1.15f
        private const val STALL = 0.62f
        private const val SHAKE = 0.9f
    }
}

/**
 * The falling-petal themes: soft far lights out of focus behind, [AtmosFlutter] pieces in front. Mood numbers are
 * the six flutter numbers followed by the strength of the far lights.
 */
abstract class AtmosPetalMotion(
    moodNames: List<String>,
    moodTable: Array<FloatArray>,
    mood: String?,
    seed: Int,
    petalCount: Int,
    private val lightCount: Int,
    fronts: Array<AtmosSprite>,
    backs: Array<AtmosSprite>?,
    private val sprLight: Array<AtmosSprite>,
    sizeMin: Float,
    sizeMax: Float,
    fallMin: Float,
    fallMax: Float,
    glide: Float,
    tumbleShare: Float,
    gustLength: Float,
    spawnLeft: Float
) : AtmosMotion {
    final override val env = AtmosEnv()
    private val rand = AtmosRandom(seed)
    private val moods = AtmosMood(moodNames, moodTable, mood)
    private val p = moods.p
    final override val moodNames: List<String> get() = moods.names
    final override val moodName: String get() = moods.name

    val petals = AtmosFlutter(
        petalCount, fronts, backs, sizeMin, sizeMax, fallMin, fallMax, glide, tumbleShare, gustLength,
        TEXT_FLOOR, spawnLeft, 1f, p, env, rand
    )

    val gusts: Int get() = petals.gusts

    /** Crests strong enough to be seen moving the petals as they cross the middle; only these get a sound. */
    var strongGusts = 0
        private set
    private var crestsSeen = 0

    private val lx = FloatArray(lightCount)
    private val ly = FloatArray(lightCount)
    private val ls = FloatArray(lightCount)
    private val lp = FloatArray(lightCount)
    private val lk = IntArray(lightCount)

    init {
        for (i in 0 until lightCount) {
            lx[i] = 380f + rand.next() * 560f
            ly[i] = 20f + rand.next() * 170f
            ls[i] = 40f + rand.next() * 44f
            lp[i] = rand.next() * 6.3f
            lk[i] = (rand.next() * 3).toInt()
        }
    }

    final override fun setMood(name: String, seconds: Float) = moods.set(name, seconds)

    final override fun step(dt: Float) {
        moods.step(dt)
        for (j in 0 until lightCount) {
            lx[j] += LIGHT_DRIFT * dt * (0.5f + ls[j] / 80f)
            lp[j] += dt * 0.4f
            if (lx[j] > STAGE_W + 60f) lx[j] = 300f
        }
        petals.step(dt)
        val crests = petals.gusts
        if (crests != crestsSeen) {
            crestsSeen = crests
            if (p[AtmosFlutter.GUST_PEAK] * petals.gust(STAGE_W * 0.5f) >= GUST_SEEN) strongGusts++
        }
    }

    final override fun draw(sink: AtmosSink) {
        val master = env.master
        if (master <= 0f) return
        if (lightCount > 0) {
            sink.additive(true)
            val strength = LIGHT_ALPHA * p[LIGHTS]
            for (j in 0 until lightCount) {
                val y = if (env.home) ly[j] else ly[j] * 2.6f
                val m = (if (env.home) AtmosMath.heroMaskX(lx[j], 0.1f) * AtmosMath.heroMaskY(y + ls[j] * 0.5f)
                    else AtmosMath.profilesMask(lx[j], y)) * master * AtmosMath.share(env.amount, j, lightCount)
                val a = strength * (0.75f + 0.25f * sin(lp[j] * 1.7f)) * m
                if (a < 0.005f) continue
                sink.quad(sprLight[lk[j]], lx[j], y + 4f * sin(lp[j]), ls[j], ls[j], 0f, 1f, a)
            }
            sink.additive(false)
        }
        petals.draw(sink)
    }

    private companion object {
        const val LIGHTS = 6
        const val LIGHT_ALPHA = 0.16f
        const val LIGHT_DRIFT = 5f
        const val GUST_SEEN = 30f
        const val TEXT_FLOOR = 0.40f
    }
}
