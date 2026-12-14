package com.nuvio.tv.core.atmosphere.motion

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Fog, bats, a cobweb and candlelight. Two fog layers slide past each other and breathe on their own clocks,
 * bats beat, jink and bank as they cross between the layers, and their passing stirs the web.
 */
class SpookyMotion(
    tier: AtmosTier,
    sprites: AtmosSprites,
    seed: Int,
    val strong: Boolean = false,
    mood: String? = null
) : AtmosMotion {
    override val env = AtmosEnv()
    override val homeReach = 360f
    private val rand = AtmosRandom(seed)
    private val moods = AtmosMood(MOOD_NAMES, MOODS, mood ?: if (strong) "strong" else "thinMist")
    private val p = moods.p
    override val moodNames: List<String> get() = moods.names
    override val moodName: String get() = moods.name

    /** Counts flights of bats setting off, so a listener can answer each one. */
    var flights = 0
        private set

    private val enhanced = tier == AtmosTier.ENHANCED
    private val bankCount = if (enhanced) 4 else 3
    private val batCount = if (enhanced) 6 else 3

    private val sprFog = sprites.run("fog", 3)
    private val sprBat = sprites.run("bat", 6)
    private val sprGlide = sprites["batGlide"]
    private val sprVignette = sprites["vignette"]
    private val sprVignetteTop = AtmosSprite(sprVignette.x, sprVignette.y, sprVignette.w, sprVignette.h / 2, 0f, 0f)
    private val sprCandle = sprites["candle"]
    private val sprWeb = sprites["web"]
    private val sprThread = sprites["thread"]
    private val sprSpider = arrayOf(sprites["spider0"], sprites["spider1"])

    private var time = 0f

    private val fogCount = bankCount * 2
    private val fx = FloatArray(fogCount)
    private val fph = FloatArray(fogCount)
    private val frate = FloatArray(fogCount)
    private val fk = IntArray(fogCount)
    private val fdy = FloatArray(fogCount)
    private val fflip = FloatArray(fogCount)

    private var webSwing = 0f
    private var webVel = 0f
    private var spLen = 0f
    private var spGoal = 0f
    private var spState = HOME
    private var spTimer = SPIDER_WAIT_MIN

    private val bx = FloatArray(batCount)
    private val by = FloatArray(batCount)
    private val bv = FloatArray(batCount)
    private val bsz = FloatArray(batCount)
    private val bbeat = FloatArray(batCount)
    private val brate = FloatArray(batCount)
    private val bj1 = FloatArray(batCount)
    private val bj2 = FloatArray(batCount)
    private val bglide = FloatArray(batCount)
    private val bdir = FloatArray(batCount)
    private val bon = BooleanArray(batCount)
    private val bdelay = FloatArray(batCount)
    private val bbase = FloatArray(batCount)
    private val bvy = FloatArray(batCount)
    private var nextFlight = FLIGHT_MIN * 0.5f

    init {
        for (i in 0 until fogCount) {
            val k = if (i < bankCount) i else i - bankCount
            fx[i] = (k.toFloat() / bankCount) * (STAGE_W + BANK_W) - BANK_W * 0.5f + (rand.next() - 0.5f) * 80f
            fph[i] = rand.next() * TWO_PI
            frate[i] = 0.10f + 0.12f * rand.next()
            fk[i] = (rand.next() * 3).toInt()
            fdy[i] = (rand.next() - 0.5f) * 26f
            fflip[i] = if (rand.next() < 0.5f) -1f else 1f
        }
    }

    override fun setMood(name: String, seconds: Float) = moods.set(name, seconds)

    private fun fogBottom(): Float = if (env.home) AtmosMath.HERO_FADE_END - 8f else STAGE_H

    private fun startFlight() {
        flights++
        val dir = if (rand.next() < 0.5f) 1f else -1f
        val y0 = if (env.home) 40f + rand.next() * 70f else 60f + rand.next() * 120f
        for (j in 0 until batCount) {
            bon[j] = true
            bdir[j] = dir
            bdelay[j] = j * (0.12f + 0.25f * rand.next())
            bsz[j] = 32f + 26f * rand.next() * rand.next()
            bv[j] = (BAT_SPEED + rand.next() * BAT_SPEED_VAR) * (0.7f + bsz[j] / 80f)
            bx[j] = if (dir > 0f) -40f - rand.next() * 60f else STAGE_W + 40f + rand.next() * 60f
            bbase[j] = y0 + (rand.next() - 0.5f) * 80f
            by[j] = bbase[j]
            bbeat[j] = rand.next()
            brate[j] = BEAT_RATE * (0.85f + 0.3f * rand.next()) * (34f / bsz[j] * 0.5f + 0.5f)
            bj1[j] = rand.next() * TWO_PI
            bj2[j] = rand.next() * TWO_PI
            bglide[j] = 0f
            bvy[j] = 0f
        }
    }

    override fun step(dt: Float) {
        time += dt
        moods.step(dt)

        val fogSpeed = p[FOG_SPEED]
        for (j in 0 until fogCount) {
            val near = j >= bankCount
            fx[j] += (if (near) NEAR_SPEED else -FAR_SPEED) * fogSpeed * dt
            fph[j] += frate[j] * dt
            if (fx[j] > STAGE_W + BANK_W * 0.5f) fx[j] -= STAGE_W + BANK_W
            if (fx[j] < -BANK_W * 0.5f) fx[j] += STAGE_W + BANK_W
        }

        webVel += (-38f * webSwing - 2.6f * webVel) * dt
        webSwing += webVel * dt
        spTimer -= dt
        if (spState == HOME && spTimer <= 0f) {
            spState = DOWN
            spGoal = 38f + rand.next() * 46f
        } else if (spState == DOWN) {
            spLen += SPIDER_DOWN * dt
            if (spLen >= spGoal) {
                spState = HANGING
                spTimer = 2f + rand.next() * 4f
            }
        } else if (spState == HANGING && (spTimer <= 0f || abs(webVel) > 0.6f)) {
            spState = UP
        } else if (spState == UP) {
            spLen -= SPIDER_UP * dt
            if (spLen <= 0f) {
                spLen = 0f
                spState = HOME
                spTimer = SPIDER_WAIT_MIN + rand.next() * (SPIDER_WAIT_MAX - SPIDER_WAIT_MIN)
            }
        }

        nextFlight -= dt * p[FLIGHT_RATE]
        var any = false
        for (j in 0 until batCount) {
            if (!bon[j]) continue
            any = true
            if (bdelay[j] > 0f) {
                bdelay[j] -= dt
                continue
            }
            bx[j] += bv[j] * bdir[j] * dt
            bj1[j] += 2.9f * dt
            bj2[j] += 6.3f * dt
            val target = bbase[j] + JINK * (0.7f * sin(bj1[j]) + 0.45f * sin(bj2[j])) +
                0.04f * (if (bdir[j] > 0f) bx[j] else STAGE_W - bx[j])
            bvy[j] = (target - by[j]) * 6f
            by[j] += bvy[j] * dt
            if (bglide[j] > 0f) {
                bglide[j] -= dt
            } else {
                bbeat[j] += brate[j] * dt
                if (GLIDE_CHANCE * dt > rand.next()) bglide[j] = GLIDE_TIME
            }
            if (abs(bx[j] - 900f) < 40f && by[j] < 110f) webVel += 0.9f * dt * 30f * (bsz[j] / 40f)
            if (bx[j] < -120f || bx[j] > STAGE_W + 120f) bon[j] = false
        }
        if (!any && nextFlight <= 0f) {
            startFlight()
            nextFlight = FLIGHT_MIN + rand.next() * (FLIGHT_MAX - FLIGHT_MIN)
        }
    }

    override fun draw(sink: AtmosSink) {
        val master = env.master
        if (master <= 0f) return
        drawBack(sink, master)
        drawFog(sink, master, 0, bankCount)
        drawBats(sink, master)
        drawFog(sink, master, bankCount, fogCount)
        drawWeb(sink, master)
    }

    private fun drawBack(sink: AtmosSink, master: Float) {
        sink.additive(false)
        if (env.home) {
            sink.quad(sprVignetteTop, -460f, -16f, 1440f, AtmosMath.HERO_FADE_END + 16f, 0f, 1f, 0.9f * master)
        } else {
            sink.quad(sprVignette, 480f, 270f, 1060f, 600f, 0f, 1f, 0.85f * master)
        }
        val f = CANDLE_BASE + CANDLE_SWAY * sin(time * 1.3f) +
            CANDLE_DIP * max(0f, sin(time * 7.1f) * sin(time * 3.3f)) - 0.012f
        val a = max(0f, f) * p[CANDLE] * master
        if (a > 0f) {
            sink.additive(true)
            sink.quad(sprCandle, if (env.home) 250f else 120f, if (env.home) 205f else 470f, 420f, 300f, 0f, 1f, min(1f, a))
            sink.additive(false)
        }
    }

    private fun drawFog(sink: AtmosSink, master: Float, from: Int, to: Int) {
        val home = env.home
        val fogAlpha = p[FOG_ALPHA]
        val bottom = fogBottom()
        for (j in from until to) {
            val near = j >= bankCount
            val out = AtmosMath.share(env.amount, if (near) j - bankCount else j, bankCount)
            val y = if (home) (if (near) NEAR_Y else FAR_Y) + fdy[j] + 6f * sin(fph[j] * 0.7f)
                else (if (near) 492f else 425f) + fdy[j]
            var a = (if (near) NEAR_ALPHA else FAR_ALPHA) * (1f - BREATHE + BREATHE * sin(fph[j])) * fogAlpha * master * out
            if (home) a *= AtmosMath.heroMaskX(fx[j] - BANK_W * 0.15f, 0.10f)
            if (a < 0.01f) continue
            var h = BANK_H * (if (near) 1.15f else 0.9f)
            if (home && y + h * 0.5f > bottom) h = max(20f, (bottom - y) * 2f)
            sink.quad(sprFog[fk[j]], fx[j], y, BANK_W, h * (0.88f + 0.22f * sin(fph[j] * 0.6f + j)),
                0.035f * sin(fph[j] * 0.45f + 2 * j), fflip[j], min(1f, a))
        }
    }

    private fun drawBats(sink: AtmosSink, master: Float) {
        for (j in 0 until batCount) {
            if (!bon[j] || bdelay[j] > 0f) continue
            val m = (if (env.home) AtmosMath.heroMaskX(bx[j], 0.6f) * AtmosMath.heroMaskY(by[j] + bsz[j] * 0.4f)
                else AtmosMath.profilesMask(bx[j], by[j])) * master * AtmosMath.share(env.amount, j, batCount)
            if (m < 0.02f) continue
            val spr = if (bglide[j] > 0f) sprGlide else sprBat[min(5, ((bbeat[j] % 1f) * 6f).toInt())]
            val bank = max(-0.5f, min(0.5f, bvy[j] / 260f)) * bdir[j]
            sink.quad(spr, bx[j], by[j], bsz[j], bsz[j] * 0.9f, bank, 1f, m)
        }
    }

    private fun drawWeb(sink: AtmosSink, master: Float) {
        sink.quad(sprWeb, 960f, 0f, 112f, 112f, webSwing * WEB_STIR, 1f, 0.55f * master)
        if (spLen <= 0.5f) return
        val sway = webSwing * 0.5f + 0.05f * sin(time * 1.3f) * (spLen / 80f)
        val spiderX = SPIDER_X + sin(sway) * spLen
        val spiderY = SPIDER_Y + cos(sway) * spLen
        sink.quad(sprThread, SPIDER_X, SPIDER_Y, 1f, spLen, -sway, 1f, 0.8f * master)
        val moving = spState == DOWN || spState == UP
        val frame = if (moving && (time * 7f).toInt() % 2 == 1) 1 else 0
        sink.quad(sprSpider[frame], spiderX, spiderY, 10f, 10f, -sway, 1f, master)
    }

    companion object {
        private const val TWO_PI = 6.2831855f

        private const val BANK_W = 560f
        private const val BANK_H = 150f
        private const val FAR_SPEED = 7f
        private const val NEAR_SPEED = 17f
        private const val FAR_Y = 150f
        private const val NEAR_Y = 196f
        private const val FAR_ALPHA = 0.62f
        private const val NEAR_ALPHA = 0.88f
        private const val BREATHE = 0.30f

        private const val CANDLE_BASE = 0.085f
        private const val CANDLE_SWAY = 0.03f
        private const val CANDLE_DIP = 0.035f

        const val FLIGHT_MIN = 14f
        const val FLIGHT_MAX = 30f
        private const val BAT_SPEED = 185f
        private const val BAT_SPEED_VAR = 60f
        private const val BEAT_RATE = 8.5f
        private const val JINK = 26f
        private const val GLIDE_CHANCE = 0.35f
        private const val GLIDE_TIME = 0.22f
        private const val WEB_STIR = 0.05f

        private const val SPIDER_X = 912f
        private const val SPIDER_Y = 38f
        private const val SPIDER_DOWN = 16f
        private const val SPIDER_UP = 30f
        private const val SPIDER_WAIT_MIN = 18f
        private const val SPIDER_WAIT_MAX = 40f
        private const val HOME = 0
        private const val DOWN = 1
        private const val HANGING = 2
        private const val UP = 3

        private const val FOG_ALPHA = 0
        private const val FOG_SPEED = 1
        private const val FLIGHT_RATE = 2
        private const val CANDLE = 3

        val MOOD_NAMES = listOf("thinMist", "thickFog", "strong")

        // fog strength, fog speed, how often bats come (multiple of the base rate), candlelight
        private val MOODS = arrayOf(
            floatArrayOf(0.65f, 0.7f, 0.6f, 1.2f),
            floatArrayOf(1.15f, 0.5f, 1.0f, 0.8f),
            floatArrayOf(1.30f, 1.0f, 1.8f, 1.0f)
        )
    }
}
